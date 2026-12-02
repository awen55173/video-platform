package com.mos.danmaku.gateway;

import io.netty.util.AttributeKey;

import java.util.Optional;
import java.util.regex.Pattern;

/**
 * WebSocket 弹幕网关协议常量与路径解析工具
 */
public final class DanmakuProtocol {

    public static final int TYPE_ONLINE_COUNT = 1;
    public static final int TYPE_DANMAKU_BATCH = 2;
    public static final int TYPE_ERROR = 400;
    public static final int TYPE_AUTH_EXPIRED = 401;

    public static final AttributeKey<Long> VIDEO_ID_ATTR = AttributeKey.valueOf("mos.danmaku.videoId");

    private static final Pattern ROOM_ID_PATTERN = Pattern.compile("^[1-9][0-9]{0,18}$");

    private DanmakuProtocol() {
    }

    /**
     * 严格解析 WebSocket 握手路径中的正整数 videoId（禁止查询参数、前导零、多余路径段及 Long 溢出）
     */
    public static Optional<Long> parseRoomVideoId(String basePath, String requestUri) {
        if (basePath == null || basePath.isBlank() || requestUri == null || requestUri.isBlank()) {
            return Optional.empty();
        }
        String normalizedBase = basePath.trim();
        while (normalizedBase.length() > 1 && normalizedBase.endsWith("/")) {
            normalizedBase = normalizedBase.substring(0, normalizedBase.length() - 1);
        }
        String prefix = "/".equals(normalizedBase) ? "/" : normalizedBase + "/";
        if (!requestUri.startsWith(prefix)) {
            return Optional.empty();
        }
        String rawId = requestUri.substring(prefix.length());
        if (!ROOM_ID_PATTERN.matcher(rawId).matches()) {
            return Optional.empty();
        }
        try {
            long videoId = Long.parseLong(rawId);
            return videoId > 0 ? Optional.of(videoId) : Optional.empty();
        } catch (NumberFormatException ex) {
            return Optional.empty();
        }
    }
}
