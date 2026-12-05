package com.mos.search.sync;

import com.alibaba.otter.canal.protocol.CanalEntry;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 标准化后的单行 Binlog 变更记录（允许列值为 null，对应数据库 SQL NULL）
 */
public record CanalRowChange(
        String schema,
        String table,
        CanalEntry.EventType eventType,
        Map<String, String> beforeColumns,
        Map<String, String> afterColumns
) {

    public CanalRowChange {
        beforeColumns = freezeNullableMap(beforeColumns);
        afterColumns = freezeNullableMap(afterColumns);
    }

    /**
     * 获取当前事件生效的列集合（DELETE 取变更前镜像，INSERT/UPDATE 取变更后镜像）
     */
    public Map<String, String> activeColumns() {
        return eventType == CanalEntry.EventType.DELETE ? beforeColumns : afterColumns;
    }

    /**
     * 获取当前事件生效的列值
     */
    public String getString(String column) {
        return activeColumns().get(column);
    }

    /**
     * 获取当前事件生效的列值（Long 类型，允许 null）
     */
    public Long getLong(String column) {
        String raw = activeColumns().get(column);
        if (raw == null || raw.isBlank()) {
            return null;
        }
        return Long.valueOf(raw.trim());
    }

    /**
     * 获取当前事件生效的列值（Integer 类型，允许 null）
     */
    public Integer getInt(String column) {
        String raw = activeColumns().get(column);
        if (raw == null || raw.isBlank()) {
            return null;
        }
        return Integer.valueOf(raw.trim());
    }

    private static Map<String, String> freezeNullableMap(Map<String, String> source) {
        if (source == null || source.isEmpty()) {
            return Collections.emptyMap();
        }
        // Map.copyOf 禁止 null 值，必须使用 Collections.unmodifiableMap 保留 SQL NULL
        return Collections.unmodifiableMap(new LinkedHashMap<>(source));
    }
}
