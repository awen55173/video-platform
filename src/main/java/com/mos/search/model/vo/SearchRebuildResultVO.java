package com.mos.search.model.vo;

/**
 * Elasticsearch 全量索引重建结果视图对象
 */
public record SearchRebuildResultVO(
        String videoTargetIndex,
        long videoIndexedCount,
        String userTargetIndex,
        long userIndexedCount,
        long durationMs
) {
}
