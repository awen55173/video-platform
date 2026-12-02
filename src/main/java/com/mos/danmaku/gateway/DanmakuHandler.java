package com.mos.danmaku.gateway;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mos.common.BusinessException;
import com.mos.config.NettyDanmakuConfig;
import com.mos.danmaku.model.dto.DanmakuSendFrame;
import com.mos.danmaku.model.event.DanmakuEvent;
import com.mos.danmaku.model.vo.DanmakuBroadcastItem;
import com.mos.danmaku.model.vo.DanmakuServerMessage;
import com.mos.danmaku.service.DanmakuPublisher;
import com.mos.infra.IdGenerator;
import com.mos.security.SessionAuthentication;
import com.mos.video.service.VideoLookup;
import io.netty.channel.ChannelFutureListener;
import io.netty.channel.ChannelHandler;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.SimpleChannelInboundHandler;
import io.netty.handler.codec.http.websocketx.CloseWebSocketFrame;
import io.netty.handler.codec.http.websocketx.TextWebSocketFrame;
import io.netty.handler.codec.http.websocketx.WebSocketCloseStatus;
import io.netty.handler.codec.http.websocketx.WebSocketServerProtocolHandler;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * WebSocket 弹幕业务处理器：负责握手房间绑定、有界并发背压、逐帧认证校验与实时广播
 */
@Slf4j
@Component
@ChannelHandler.Sharable
public class DanmakuHandler extends SimpleChannelInboundHandler<TextWebSocketFrame> {

    private final NettyDanmakuConfig config;
    private final DanmakuRoomManager roomManager;
    private final RoomBroadcaster roomBroadcaster;
    private final ObjectMapper objectMapper;
    private final ObjectMapper strictObjectMapper;
    private final SessionAuthentication sessionAuthentication;
    private final VideoLookup videoLookup;
    private final IdGenerator idGenerator;
    private final DanmakuPublisher danmakuPublisher;
    private final Clock clock;

    private final Object executorLock = new Object();
    private final AtomicInteger threadSequence = new AtomicInteger(1);
    private volatile ThreadPoolExecutor businessExecutor;
    private volatile boolean shuttingDown;

    public DanmakuHandler(
            NettyDanmakuConfig config,
            DanmakuRoomManager roomManager,
            RoomBroadcaster roomBroadcaster,
            ObjectMapper objectMapper,
            SessionAuthentication sessionAuthentication,
            VideoLookup videoLookup,
            IdGenerator idGenerator,
            DanmakuPublisher danmakuPublisher,
            Clock clock) {
        this.config = config;
        this.roomManager = roomManager;
        this.roomBroadcaster = roomBroadcaster;
        this.objectMapper = objectMapper;
        this.strictObjectMapper = objectMapper.copy()
                .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION);
        this.sessionAuthentication = sessionAuthentication;
        this.videoLookup = videoLookup;
        this.idGenerator = idGenerator;
        this.danmakuPublisher = danmakuPublisher;
        this.clock = clock;
    }

    /**
     * 初始化有界业务线程池（由网关启动时调用，支持优雅关闭后重建）
     */
    public void initBusinessExecutor() {
        synchronized (executorLock) {
            shuttingDown = false;
            if (businessExecutor == null || businessExecutor.isShutdown()) {
                businessExecutor = createBusinessExecutor();
            }
        }
    }

    /**
     * 优雅关闭有界业务线程池
     */
    public void shutdownBusinessExecutor() {
        ThreadPoolExecutor executorToStop;
        synchronized (executorLock) {
            shuttingDown = true;
            executorToStop = businessExecutor;
            businessExecutor = null;
        }
        if (executorToStop == null) {
            return;
        }
        executorToStop.shutdown();
        try {
            if (!executorToStop.awaitTermination(config.getShutdownTimeoutSeconds(), TimeUnit.SECONDS)) {
                executorToStop.shutdownNow();
                executorToStop.awaitTermination(1, TimeUnit.SECONDS);
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            executorToStop.shutdownNow();
        }
    }

    @Override
    public void userEventTriggered(ChannelHandlerContext ctx, Object evt) throws Exception {
        if (evt instanceof WebSocketServerProtocolHandler.HandshakeComplete complete) {
            Optional<Long> videoIdOpt = DanmakuProtocol.parseRoomVideoId(
                    config.getWebsocketPath(), complete.requestUri());
            if (videoIdOpt.isEmpty()) {
                log.debug("Rejected invalid WebSocket room uri: channelId={}, uri={}",
                        ctx.channel().id().asShortText(), complete.requestUri());
                ctx.writeAndFlush(new CloseWebSocketFrame(WebSocketCloseStatus.POLICY_VIOLATION, "非法房间路径"))
                        .addListener(ChannelFutureListener.CLOSE);
                return;
            }
            long videoId = videoIdOpt.get();
            ctx.channel().attr(DanmakuProtocol.VIDEO_ID_ATTR).set(videoId);
            int count = roomManager.join(videoId, ctx.channel());
            roomBroadcaster.onOnlineCountChanged(videoId);
            log.debug("Joined danmaku room: videoId={}, channelId={}, online={}",
                    videoId, ctx.channel().id().asShortText(), count);
        }
        super.userEventTriggered(ctx, evt);
    }

    @Override
    protected void channelRead0(ChannelHandlerContext ctx, TextWebSocketFrame msg) {
        Long videoId = ctx.channel().attr(DanmakuProtocol.VIDEO_ID_ATTR).get();
        if (videoId == null) {
            ctx.writeAndFlush(new CloseWebSocketFrame(WebSocketCloseStatus.POLICY_VIOLATION, "未绑定视频房间"))
                    .addListener(ChannelFutureListener.CLOSE);
            return;
        }
        // SimpleChannelInboundHandler 会在 channelRead0 返回后释放 ByteBuf，切线程前必须复制为纯字符串
        String rawJson = msg.text();
        if (rawJson.getBytes(StandardCharsets.UTF_8).length > config.getMaxFramePayloadLength()) {
            sendProtocolError(ctx, "弹幕消息超出大小限制");
            return;
        }
        if (rawJson.isBlank()) {
            sendProtocolError(ctx, "弹幕消息不能为空");
            return;
        }
        try {
            ThreadPoolExecutor executor = ensureBusinessExecutor();
            if (executor == null) {
                sendProtocolError(ctx, "服务正在关闭，请稍后再试");
                return;
            }
            executor.execute(() -> processTextFrame(ctx, videoId, rawJson));
        } catch (RejectedExecutionException ex) {
            log.warn("Danmaku business queue is full, rejected frame for videoId={}, channelId={}",
                    videoId, ctx.channel().id().asShortText());
            sendProtocolError(ctx, "服务繁忙，请稍后再试");
        }
    }

    @Override
    public void channelInactive(ChannelHandlerContext ctx) throws Exception {
        leaveRoomIfBound(ctx);
        super.channelInactive(ctx);
    }

    @Override
    public void handlerRemoved(ChannelHandlerContext ctx) throws Exception {
        leaveRoomIfBound(ctx);
        super.handlerRemoved(ctx);
    }

    @Override
    public void exceptionCaught(ChannelHandlerContext ctx, Throwable cause) {
        log.warn("Danmaku channel error: channelId={}, message={}",
                ctx.channel().id().asShortText(), cause.getMessage());
        ctx.close();
    }

    private void processTextFrame(ChannelHandlerContext ctx, long roomVideoId, String rawJson) {
        if (!ctx.channel().isActive()) {
            return;
        }
        DanmakuSendFrame frame;
        try {
            frame = strictObjectMapper.readValue(rawJson, DanmakuSendFrame.class);
        } catch (JsonProcessingException ex) {
            sendProtocolError(ctx, "弹幕消息格式非法");
            return;
        }
        if (frame == null) {
            sendProtocolError(ctx, "弹幕消息格式非法");
            return;
        }

        Optional<Long> authUserIdOpt = sessionAuthentication.authenticate(frame.authorization());
        if (authUserIdOpt.isEmpty()) {
            sendProtocolMessage(ctx, DanmakuServerMessage.authExpired("登录状态已失效，请重新登录"));
            return;
        }
        long authenticatedUserId = authUserIdOpt.get();

        if (!matchesOptionalId(frame.userId(), authenticatedUserId)) {
            sendProtocolError(ctx, "用户身份与登录态不一致");
            return;
        }
        if (!matchesOptionalId(frame.videoId(), roomVideoId)) {
            sendProtocolError(ctx, "视频房间与参数不一致");
            return;
        }

        String content = frame.content() == null ? "" : frame.content().trim();
        if (content.isEmpty()) {
            sendProtocolError(ctx, "弹幕内容不能为空");
            return;
        }
        if (content.length() > DanmakuProtocol.MAX_CONTENT_LENGTH) {
            sendProtocolError(ctx, "弹幕内容长度不能超过 " + DanmakuProtocol.MAX_CONTENT_LENGTH + " 个字符");
            return;
        }

        Double rawPlaybackTime = frame.playbackTime();
        if (rawPlaybackTime == null || !Double.isFinite(rawPlaybackTime) || rawPlaybackTime < 0) {
            sendProtocolError(ctx, "播放时间点不合法");
            return;
        }
        double playbackTime = rawPlaybackTime == 0.0 ? 0.0 : rawPlaybackTime;

        Optional<String> normalizedColorOpt = DanmakuProtocol.normalizeColor(frame.color());
        if (normalizedColorOpt.isEmpty()) {
            sendProtocolError(ctx, "弹幕颜色格式必须为 #RRGGBB");
            return;
        }
        String color = normalizedColorOpt.get();

        try {
            videoLookup.requirePublished(roomVideoId);
        } catch (BusinessException ex) {
            sendProtocolError(ctx, ex.getMessage());
            return;
        } catch (RuntimeException ex) {
            log.error("Failed to verify video status for danmaku: videoId={}, userId={}",
                    roomVideoId, authenticatedUserId, ex);
            sendProtocolError(ctx, "弹幕校验失败，请稍后重试");
            return;
        }

        long bulletId = idGenerator.nextId();
        Instant createdAt = clock.instant();
        DanmakuEvent event = new DanmakuEvent(
                bulletId,
                roomVideoId,
                authenticatedUserId,
                content,
                color,
                playbackTime,
                createdAt
        );
        try {
            danmakuPublisher.publish(event);
        } catch (RuntimeException ex) {
            log.error("Failed to publish danmaku event: bulletId={}, videoId={}, userId={}",
                    bulletId, roomVideoId, authenticatedUserId, ex);
            sendProtocolError(ctx, "弹幕投递失败，请稍后重试");
            return;
        }

        DanmakuBroadcastItem broadcastItem = new DanmakuBroadcastItem(
                String.valueOf(bulletId),
                String.valueOf(authenticatedUserId),
                content,
                color,
                playbackTime
        );
        roomBroadcaster.enqueue(roomVideoId, broadcastItem);
    }

    private boolean matchesOptionalId(String rawId, long expectedId) {
        if (rawId == null || rawId.isBlank()) {
            return true;
        }
        try {
            long parsed = Long.parseLong(rawId.trim());
            return parsed > 0 && parsed == expectedId;
        } catch (NumberFormatException ex) {
            return false;
        }
    }

    private ThreadPoolExecutor ensureBusinessExecutor() {
        if (shuttingDown) {
            return null;
        }
        ThreadPoolExecutor current = businessExecutor;
        if (current != null && !current.isShutdown()) {
            return current;
        }
        synchronized (executorLock) {
            if (shuttingDown) {
                return null;
            }
            if (businessExecutor == null || businessExecutor.isShutdown()) {
                businessExecutor = createBusinessExecutor();
            }
            return businessExecutor;
        }
    }

    private ThreadPoolExecutor createBusinessExecutor() {
        int threads = config.getBusinessThreads();
        int capacity = config.getBusinessQueueCapacity();
        ThreadFactory threadFactory = runnable -> {
            Thread thread = new Thread(runnable, "mos-danmaku-biz-" + threadSequence.getAndIncrement());
            thread.setDaemon(false);
            return thread;
        };
        return new ThreadPoolExecutor(
                threads,
                threads,
                0L,
                TimeUnit.MILLISECONDS,
                new LinkedBlockingQueue<>(capacity),
                threadFactory,
                new ThreadPoolExecutor.AbortPolicy()
        );
    }

    private void leaveRoomIfBound(ChannelHandlerContext ctx) {
        Long videoId = ctx.channel().attr(DanmakuProtocol.VIDEO_ID_ATTR).getAndSet(null);
        if (videoId != null) {
            int remaining = roomManager.leave(videoId, ctx.channel());
            if (remaining == 0) {
                roomBroadcaster.destroyRoom(videoId);
            } else {
                roomBroadcaster.onOnlineCountChanged(videoId);
            }
            log.debug("Left danmaku room: videoId={}, channelId={}, remaining={}",
                    videoId, ctx.channel().id().asShortText(), remaining);
        }
    }

    private void sendProtocolError(ChannelHandlerContext ctx, String message) {
        sendProtocolMessage(ctx, DanmakuServerMessage.error(message));
    }

    private void sendProtocolMessage(ChannelHandlerContext ctx, DanmakuServerMessage<?> message) {
        if (!ctx.channel().isActive()) {
            return;
        }
        try {
            String payload = objectMapper.writeValueAsString(message);
            ctx.writeAndFlush(new TextWebSocketFrame(payload));
        } catch (JsonProcessingException ex) {
            log.warn("Failed to serialize protocol message", ex);
        }
    }
}
