package com.mos.search.sync;

import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 默认日志型 Canal 变更处理器（第 09 步第 2 小步验证通道连通与列解析；后续 ES/Redis 同步实现就位后自动退避让位）
 */
@Slf4j
@Component
@ConditionalOnMissingBean(CanalBatchHandler.class)
public class LoggingCanalBatchHandler implements CanalBatchHandler {

    @Override
    public void handleBatch(long batchId, List<CanalRowChange> changes) {
        for (CanalRowChange change : changes) {
            log.info("Canal row change: batchId={}, table={}.{}, event={}, columns={}",
                    batchId,
                    change.schema(),
                    change.table(),
                    change.eventType(),
                    sanitizeColumns(change.activeColumns()));
        }
    }

    Map<String, String> sanitizeColumns(Map<String, String> columns) {
        Map<String, String> sanitized = new LinkedHashMap<>(columns.size());
        for (Map.Entry<String, String> entry : columns.entrySet()) {
            String key = entry.getKey();
            String value = key != null && "password".equals(key.toLowerCase(Locale.ROOT))
                    ? "***"
                    : entry.getValue();
            sanitized.put(key, value);
        }
        return sanitized;
    }
}
