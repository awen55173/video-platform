package com.mos.danmaku.model.vo;

/**
 * WebSocket 服务端广播给房间内客户端的单条弹幕白名单视图（严禁包含任何认证凭据）
 */
public record DanmakuBroadcastItem(
        String bulletId,
        String userId,
        String text,
        String color,
        double playbackTime
) {
}
