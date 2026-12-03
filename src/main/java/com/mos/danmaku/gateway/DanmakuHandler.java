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
import io.netty.handler.codec.http.websocketx.PingWebSocketFrame;
import io.netty.handler.codec.http.websocketx.PongWebSocketFrame;
import io.netty.handler.codec.http.websocketx.TextWebSocketFrame;
import io.netty.handler.codec.http.websocketx.WebSocketCloseStatus;
import io.netty.handler.codec.http.websocketx.WebSocketFrame;
import io.netty.handler.codec.http.websocketx.WebSocketServerProtocolHandler;
import io.netty.handler.timeout.IdleState;
import io.netty.handler.timeout.IdleStateEvent;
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
 * WebSocket 弹幕业务处理器：负责握手房间绑定、空闲心跳检测、有界并发背压、逐帧认证校验与指标采集
 */
@Slf4j
@Component
@ChannelHandler.Sharable
public class DanmakuHandler extends SimpleChannelInboundHandler<WebSocketFrame> {

    private final NettyDanmakuConfig config;
    private final DanmakuRoomManager roomManager;
    private final RoomBroadcaster roomBroadcaster;
    private final ObjectMapper objectMapper;
    private final ObjectMapper strictObjectMapper;
    private final SessionAuthentication sessionAuthentication;
    private final VideoLookup videoLookup;
    private final IdGenerator idGenerator;
    private final DanmakuPublisher danmakuPublisher;
    private final DanmakuMetrics metrics;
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
            DanmakuMetrics metrics,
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
        this.metrics = metrics;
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

    public int getBusinessQueueSize() {
        ThreadPoolExecutor executor = this.businessExecutor;
        return executor == null ? 0 : executor.getQueue().size();
    }

    public int getBusinessActiveCount() {
        ThreadPoolExecutor executor = this.businessExecutor;
        return executor == null ? 0 : executor.getActiveCount();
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
            ctx.channel().attr(DanmakuProtocol.AWAITING_PONG_ATTR).set(Boolean.FALSE);
            int count = roomManager.join(videoId, ctx.channel());
            roomBroadcaster.onClientJoined(videoId, ctx.channel());
            log.debug("Joined danmaku room: videoId={}, channelId={}, online={}",
                    videoId, ctx.channel().id().asShortText(), count);
        } else if (evt instanceof IdleStateEvent idleEvent && idleEvent.state() == IdleState.READER_IDLE) {
            handleReaderIdle(ctx);
            return;
        }
        super.userEventTriggered(ctx, evt);
    }

    @Override
    protected void channelRead0(ChannelHandlerContext ctx, WebSocketFrame frame) {
        ctx.channel().attr(DanmakuProtocol.AWAITING_PONG_ATTR).set(Boolean.FALSE);
        if (frame instanceof PongWebSocketFrame) {
            metrics.recordHeartbeatPongReceived();
            return;
        }
        if (!(frame instanceof TextWebSocketFrame textFrame)) {
            metrics.recordValidationError();
            sendProtocolError(ctx, "仅支持文本弹幕消息");
            return;
        }

        Long videoId = ctx.channel().attr(DanmakuProtocol.VIDEO_ID_ATTR).get();
        if (videoId == null) {
            ctx.writeAndFlush(new CloseWebSocketFrame(WebSocketCloseStatus.POLICY_VIOLATION, "未绑定视频房间"))
                    .addListener(ChannelFutureListener.CLOSE);
            return;
        }

        metrics.recordFrameReceived();
        // SimpleChannelInboundHandler 会在 channelRead0 返回后释放 ByteBuf，切线程前必须复制为纯字符串
        String rawJson = textFrame.text();
        if (rawJson.getBytes(StandardCharsets.UTF_8).length > config.getMaxFramePayloadLength()) {
            metrics.recordValidationError();
            sendProtocolError(ctx, "弹幕消息超出大小限制");
            return;
        }
        if (rawJson.isBlank()) {
            metrics.recordValidationError();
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
            metrics.recordRejectedQueueFull();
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

    private void handleReaderIdle(ChannelHandlerContext ctx) {
        Long videoId = ctx.channel().attr(DanmakuProtocol.VIDEO_ID_ATTR).get();
        if (videoId == null) {
            metrics.recordIdleTimeoutClosed();
            log.debug("Closing unbound idle channel: channelId={}", ctx.channel().id().asShortText());
            ctx.close();
            return;
        }
        if (Boolean.TRUE.equals(ctx.channel().attr(DanmakuProtocol.AWAITING_PONG_ATTR).get())) {
            metrics.recordIdleTimeoutClosed();
            log.debug("Closing channel due to missing Pong after idle Ping: videoId={}, channelId={}",
                    videoId, ctx.channel().id().asShortText());
            ctx.close();
            return;
        }
        ctx.channel().attr(DanmakuProtocol.AWAITING_PONG_ATTR).set(Boolean.TRUE);
        metrics.recordHeartbeatPingSent();
        ctx.writeAndFlush(new PingWebSocketFrame()).addListener(ChannelFutureListener.CLOSE_ON_FAILURE);
    }

    private void processTextFrame(ChannelHandlerContext ctx, long roomVideoId, String rawJson) {
        if (!ctx.channel().isActive()) {
            return;
        }
        DanmakuSendFrame frame;
        try {
            frame = strictObjectMapper.readValue(rawJson, DanmakuSendFrame.class);
        } catch (JsonProcessingException ex) {
            metrics.recordValidationError();
            sendProtocolError(ctx, "弹幕消息格式非法");
            return;
        }
        if (frame == null) {
            metrics.recordValidationError();
            sendProtocolError(ctx, "弹幕消息格式非法");
            return;
        }

        long authStartNanos = System.nanoTime();
        Optional<Long> authUserIdOpt;
        try {
            authUserIdOpt = sessionAuthentication.authenticate(frame.authorization());
        } catch (RuntimeException ex) {
            metrics.recordAuthFailure();
            log.error("Failed to authenticate danmaku frame: videoId={}, channelId={}",
                    roomVideoId, ctx.channel().id().asShortText(), ex);
            sendProtocolError(ctx, "弹幕服务暂不可用，请稍后重试");
            return;
        } finally {
            metrics.recordStageDuration(DanmakuMetrics.Stage.AUTH, System.nanoTime() - authStartNanos);
        }
        if (authUserIdOpt.isEmpty()) {
            metrics.recordAuthFailure();
            sendProtocolMessage(ctx, DanmakuServerMessage.authExpired("登录状态已失效，请重新登录"));
            return;
        }
        long authenticatedUserId = authUserIdOpt.get();

        if (!matchesOptionalId(frame.userId(), authenticatedUserId)) {
            metrics.recordValidationError();
            sendProtocolError(ctx, "用户身份与登录态不一致");
            return;
        }
        if (!matchesOptionalId(frame.videoId(), roomVideoId)) {
            metrics.recordValidationError();
            sendProtocolError(ctx, "视频房间与参数不一致");
            return;
        }

        String content = frame.content() == null ? "" : frame.content().trim();
        if (content.isEmpty()) {
            metrics.recordValidationError();
            sendProtocolError(ctx, "弹幕内容不能为空");
            return;
        }
        if (content.length() > DanmakuProtocol.MAX_CONTENT_LENGTH) {
            metrics.recordValidationError();
            sendProtocolError(ctx, "弹幕内容长度不能超过 " + DanmakuProtocol.MAX_CONTENT_LENGTH + " 个字符");
            return;
        }

        Double rawPlaybackTime = frame.playbackTime();
        if (rawPlaybackTime == null || !Double.isFinite(rawPlaybackTime) || rawPlaybackTime < 0) {
            metrics.recordValidationError();
            sendProtocolError(ctx, "播放时间点不合法");
            return;
        }
        double playbackTime = rawPlaybackTime == 0.0 ? 0.0 : rawPlaybackTime;

        Optional<String> normalizedColorOpt = DanmakuProtocol.normalizeColor(frame.color());
        if (normalizedColorOpt.isEmpty()) {
            metrics.recordValidationError();
            sendProtocolError(ctx, "弹幕颜色格式必须为 #RRGGBB");
            return;
        }
        String color = normalizedColorOpt.get();

        long videoCheckStartNanos = System.nanoTime();
        try {
            videoLookup.requirePublished(roomVideoId);
        } catch (BusinessException ex) {
            metrics.recordValidationError();
            sendProtocolError(ctx, ex.getMessage());
            return;
        } catch (RuntimeException ex) {
            metrics.recordValidationError();
            log.error("Failed to verify video status for danmaku: videoId={}, userId={}",
                    roomVideoId, authenticatedUserId, ex);
            sendProtocolError(ctx, "弹幕校验失败，请稍后重试");
            return;
        } finally {
            metrics.recordStageDuration(DanmakuMetrics.Stage.VIDEO_CHECK, System.nanoTime() - videoCheckStartNanos);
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
        long publishStartNanos = System.nanoTime();
        try {
            danmakuPublisher.publish(event);
            metrics.recordPublishSuccess();
        } catch (RuntimeException ex) {
            metrics.recordPublishFailure();
            log.error("Failed to publish danmaku event: bulletId={}, videoId={}, userId={}",
                    bulletId, roomVideoId, authenticatedUserId, ex);
            sendProtocolError(ctx, "弹幕投递失败，请稍后重试");
            return;
        } finally {
            metrics.recordStageDuration(DanmakuMetrics.Stage.PUBLISH, System.nanoTime() - publishStartNanos);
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
