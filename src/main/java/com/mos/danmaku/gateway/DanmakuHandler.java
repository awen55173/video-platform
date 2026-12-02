package com.mos.danmaku.gateway;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mos.config.NettyDanmakuConfig;
import com.mos.danmaku.model.vo.DanmakuServerMessage;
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

import java.util.Optional;

/**
 * WebSocket 弹幕业务处理器：负责握手房间绑定、断开清理与协议响应
 */
@Slf4j
@Component
@ChannelHandler.Sharable
public class DanmakuHandler extends SimpleChannelInboundHandler<TextWebSocketFrame> {

    private final NettyDanmakuConfig config;
    private final DanmakuRoomManager roomManager;
    private final ObjectMapper objectMapper;

    public DanmakuHandler(
            NettyDanmakuConfig config,
            DanmakuRoomManager roomManager,
            ObjectMapper objectMapper) {
        this.config = config;
        this.roomManager = roomManager;
        this.objectMapper = objectMapper;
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
        sendProtocolError(ctx, "弹幕发送功能将在下一步开放");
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

    private void leaveRoomIfBound(ChannelHandlerContext ctx) {
        Long videoId = ctx.channel().attr(DanmakuProtocol.VIDEO_ID_ATTR).getAndSet(null);
        if (videoId != null) {
            int remaining = roomManager.leave(videoId, ctx.channel());
            log.debug("Left danmaku room: videoId={}, channelId={}, remaining={}",
                    videoId, ctx.channel().id().asShortText(), remaining);
        }
    }

    private void sendProtocolError(ChannelHandlerContext ctx, String message) {
        try {
            String payload = objectMapper.writeValueAsString(DanmakuServerMessage.error(message));
            ctx.writeAndFlush(new TextWebSocketFrame(payload));
        } catch (JsonProcessingException ex) {
            log.warn("Failed to serialize protocol error message", ex);
        }
    }
}
