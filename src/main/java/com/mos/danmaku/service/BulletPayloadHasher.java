package com.mos.danmaku.service;

import com.mos.common.ErrorCode;
import com.mos.common.ThrowUtils;
import com.mos.danmaku.gateway.DanmakuProtocol;
import com.mos.danmaku.model.event.DanmakuEvent;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;

/**
 * 弹幕内容规范化指纹计算工具（SHA-256 64 位小写十六进制，用于幂等冲突校验与墓碑防复活）
 */
public final class BulletPayloadHasher {

    private BulletPayloadHasher() {
    }

    public static String sha256Hex(DanmakuEvent event) {
        ThrowUtils.throwIf(event == null, ErrorCode.PARAMS_ERROR, "弹幕事件不能为空");
        return sha256Hex(
                event.videoId(),
                event.userId(),
                event.content(),
                event.color(),
                event.playbackTime()
        );
    }

    public static String sha256Hex(long videoId, long userId, String content, String color, double playbackTime) {
        String normalizedContent = content == null ? "" : content.trim();
        String normalizedColor = (color == null || color.isBlank())
                ? DanmakuProtocol.DEFAULT_COLOR
                : color.trim().toUpperCase(Locale.ROOT);
        double normalizedTime = playbackTime == 0.0 ? 0.0 : playbackTime;
        long timeBits = Double.doubleToLongBits(normalizedTime);
        String canonical = videoId + "|" + userId + "|" + normalizedColor + "|" + timeBits
                + "|" + normalizedContent.length() + ":" + normalizedContent;

        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(canonical.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 algorithm unavailable", ex);
        }
    }
}
