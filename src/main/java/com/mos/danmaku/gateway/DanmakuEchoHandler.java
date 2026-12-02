package com.mos.danmaku.gateway;

import io.netty.channel.ChannelHandler;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.SimpleChannelInboundHandler;
import io.netty.handler.codec.http.websocketx.TextWebSocketFrame;
import io.netty.handler.codec.http.websocketx.WebSocketServerProtocolHandler;
import lombok.extern.slf4j.Slf4j;

/**
 * 步骤 3 临时回显处理器：用于验证 Netty WebSocket 握手与文本帧双向连通性
 */
@Slf4j
@ChannelHandler.Sharable
public class DanmakuEchoHandler extends SimpleChannelInboundHandler<TextWebSocketFrame> {

    @Override
    public void userEventTriggered(ChannelHandlerContext ctx, Object evt) throws Exception {
        if (evt instanceof WebSocketServerProtocolHandler.HandshakeComplete complete) {
            log.info("WebSocket handshake completed: channelId={}, uri={}",
                    ctx.channel().id().asShortText(), complete.requestUri());
        }
        super.userEventTriggered(ctx, evt);
    }

    @Override
    protected void channelRead0(ChannelHandlerContext ctx, TextWebSocketFrame msg) {
        String text = msg.text();
        ctx.writeAndFlush(new TextWebSocketFrame("echo: " + text));
    }

    @Override
    public void exceptionCaught(ChannelHandlerContext ctx, Throwable cause) {
        log.warn("WebSocket echo channel error: channelId={}, message={}",
                ctx.channel().id().asShortText(), cause.getMessage());
        ctx.close();
    }
}
