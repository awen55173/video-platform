package com.mos.danmaku.service;

import com.mos.danmaku.model.event.DanmakuEvent;

import java.util.List;

/**
 * 弹幕异步入库服务：提供原子批量幂等持久化与单条独立事务兜底
 */
public interface BulletIngestionService {

    int MAX_BATCH_SIZE = 50;

    /**
     * 在单个事务中批量幂等落库一批弹幕（1..50 条）
     */
    BatchPersistResult persistBatch(List<DanmakuEvent> events);

    /**
     * 开启独立新事务落库单条弹幕（用于整批失败后的毒丸隔离重试）
     */
    BatchPersistResult persistSingleInNewTransaction(DanmakuEvent event);

    /**
     * 批量入库执行结果统计
     */
    record BatchPersistResult(
            int receivedCount,
            int insertedCount,
            int skippedDuplicateInBatch,
            int skippedExistingInDb,
            int skippedTombstone
    ) {
    }
}
