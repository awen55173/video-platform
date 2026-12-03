package com.mos.danmaku.model.vo;

import java.util.List;

/**
 * 60 秒分段历史弹幕窗口视图对象（含版本与游标分页信息）
 */
public record BulletWindowVO(
        Long videoId,
        int bucket,
        double startTime,
        double endTime,
        long version,
        List<BulletItemVO> items,
        boolean hasMore,
        Double nextAfterTime,
        Long nextAfterId
) {
}
