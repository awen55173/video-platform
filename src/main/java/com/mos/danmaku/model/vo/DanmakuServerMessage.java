package com.mos.danmaku.model.vo;

import java.util.List;

/**
 * WebSocket 服务端推送统一协议帧
 */
public record DanmakuServerMessage<T>(int type, T data) {

    public static DanmakuServerMessage<Integer> onlineCount(int count) {
        return new DanmakuServerMessage<>(1, count);
    }

    public static DanmakuServerMessage<List<DanmakuBroadcastItem>> danmakuBatch(List<DanmakuBroadcastItem> items) {
        return new DanmakuServerMessage<>(2, items);
    }

    public static DanmakuServerMessage<String> authExpired(String message) {
        return new DanmakuServerMessage<>(401, message);
    }

    public static DanmakuServerMessage<String> error(String message) {
        return new DanmakuServerMessage<>(400, message);
    }
}
