package com.mos.danmaku.model.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * WebSocket 客户端发送弹幕请求帧
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record DanmakuSendFrame(
        String authorization,
        String userId,
        String videoId,
        String content,
        Double playbackTime,
        String color
) {
}
