package com.mos.danmaku.model.vo;

import java.time.LocalDateTime;

/**
 * 历史弹幕窗口中的单条弹幕视图对象
 */
public record BulletItemVO(
        Long bulletId,
        Long userId,
        String content,
        String color,
        double playbackTime,
        long likeCount,
        LocalDateTime createTime
) {
}
