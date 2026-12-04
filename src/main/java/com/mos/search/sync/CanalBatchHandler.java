package com.mos.search.sync;

import java.util.List;

/**
 * Canal Binlog 批次变更处理器（失败时应向上抛出异常以触发批次回滚重试）
 */
@FunctionalInterface
public interface CanalBatchHandler {

    /**
     * 处理单个 Canal 批次的行变更；若抛出异常则由 CanalSyncRunner 回滚该批次并在退避后重拉
     */
    void handleBatch(long batchId, List<CanalRowChange> changes);
}
