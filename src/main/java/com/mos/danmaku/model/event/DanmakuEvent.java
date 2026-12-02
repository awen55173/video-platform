package com.mos.danmaku.model.event;

import com.mos.common.ErrorCode;
import com.mos.common.ThrowUtils;

import java.time.Instant;

/**
 * 弹幕发布事件（仅包含白名单投影字段，不包含任何认证凭证）
 */
public record DanmakuEvent(
        long bulletId,
        long videoId,
        long userId,
        String content,
        String color,
        double playbackTime,
        Instant createdAt
) {

    public DanmakuEvent {
        ThrowUtils.throwIf(bulletId <= 0, ErrorCode.PARAMS_ERROR, "弹幕ID必须大于 0");
        ThrowUtils.throwIf(videoId <= 0, ErrorCode.PARAMS_ERROR, "视频ID必须大于 0");
        ThrowUtils.throwIf(userId <= 0, ErrorCode.PARAMS_ERROR, "用户ID必须大于 0");
        ThrowUtils.throwIf(content == null || content.isBlank(), ErrorCode.PARAMS_ERROR, "弹幕内容不能为空");
        ThrowUtils.throwIf(color == null || color.isBlank(), ErrorCode.PARAMS_ERROR, "弹幕颜色不能为空");
        ThrowUtils.throwIf(!Double.isFinite(playbackTime) || playbackTime < 0,
                ErrorCode.PARAMS_ERROR, "弹幕播放时间必须为非负有限数值");
        ThrowUtils.throwIf(createdAt == null, ErrorCode.PARAMS_ERROR, "弹幕创建时间不能为空");
    }
}
