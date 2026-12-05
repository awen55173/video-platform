package com.mos.search.sync;

import com.mos.testsupport.UnitTest;
import com.alibaba.otter.canal.client.CanalConnector;
import com.alibaba.otter.canal.protocol.CanalEntry;
import com.alibaba.otter.canal.protocol.Message;
import com.mos.config.CanalConfig;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@UnitTest
class CanalSyncRunnerTest {

    @Test
    @SuppressWarnings("unchecked")
    void parsesInsertUpdateDeleteWithNullColumnsAndAcksBatch() {
        CanalConfig cfg = validConfig(100L, 500L);
        CanalConnector connector = mock(CanalConnector.class);
        CanalBatchHandler handler = mock(CanalBatchHandler.class);
        List<Long> sleeps = new ArrayList<>();

        CanalEntry.Entry txBegin = CanalEntry.Entry.newBuilder()
                .setEntryType(CanalEntry.EntryType.TRANSACTIONBEGIN)
                .build();
        CanalEntry.Entry ddlEntry = rowEntry("mos", "video", CanalEntry.EventType.ALTER, true, List.of());
        CanalEntry.Entry insertUser = rowEntry(
                "mos",
                "user",
                CanalEntry.EventType.INSERT,
                false,
                List.of(rowData(
                        List.of(),
                        List.of(
                                col("user_id", "1001", false),
                                col("nickname", "Alice", false),
                                col("avatar", null, true)
                        )))
        );
        CanalEntry.Entry updateVideo = rowEntry(
                "mos",
                "video",
                CanalEntry.EventType.UPDATE,
                false,
                List.of(rowData(
                        List.of(
                                col("video_id", "2001", false),
                                col("title", "旧标题", false),
                                col("status", "1", false)),
                        List.of(
                                col("video_id", "2001", false),
                                col("title", "新标题", false),
                                col("status", "2", false))))
        );
        CanalEntry.Entry deleteUser = rowEntry(
                "mos",
                "user",
                CanalEntry.EventType.DELETE,
                false,
                List.of(rowData(
                        List.of(
                                col("user_id", "1002", false),
                                col("nickname", "Bob", false)),
                        List.of()))
        );
        CanalEntry.Entry txEnd = CanalEntry.Entry.newBuilder()
                .setEntryType(CanalEntry.EntryType.TRANSACTIONEND)
                .build();

        Message msg = new Message(42L);
        msg.setEntries(List.of(txBegin, ddlEntry, insertUser, updateVideo, deleteUser, txEnd));
        when(connector.getWithoutAck(1000)).thenReturn(msg);

        CanalSyncRunner runner = new CanalSyncRunner(cfg, connector, handler, sleeps::add);
        runner.pollOnce();

        verify(connector).connect();
        verify(connector).subscribe("mos\\..*");
        verify(connector).rollback();
        verify(connector).ack(42L);
        assertTrue(sleeps.isEmpty());

        ArgumentCaptor<List<CanalRowChange>> changesCaptor = ArgumentCaptor.forClass(List.class);
        verify(handler).handleBatch(org.mockito.ArgumentMatchers.eq(42L), changesCaptor.capture());
        List<CanalRowChange> changes = changesCaptor.getValue();
        assertEquals(3, changes.size());

        CanalRowChange c0 = changes.get(0);
        assertEquals("mos", c0.schema());
        assertEquals("user", c0.table());
        assertEquals(CanalEntry.EventType.INSERT, c0.eventType());
        assertEquals(1001L, c0.getLong("user_id"));
        assertEquals("Alice", c0.getString("nickname"));
        assertTrue(c0.activeColumns().containsKey("avatar"));
        assertNull(c0.getString("avatar"));

        CanalRowChange c1 = changes.get(1);
        assertEquals(CanalEntry.EventType.UPDATE, c1.eventType());
        assertEquals("旧标题", c1.beforeColumns().get("title"));
        assertEquals("新标题", c1.getString("title"));
        assertEquals(2, c1.getInt("status"));

        CanalRowChange c2 = changes.get(2);
        assertEquals(CanalEntry.EventType.DELETE, c2.eventType());
        assertEquals(1002L, c2.getLong("user_id"));
        assertEquals("Bob", c2.getString("nickname"));
    }

    @Test
    void skipsHandlerAndAckWhenBatchEmptyAndSleepsIdleInterval() {
        CanalConfig cfg = validConfig(100L, 500L);
        cfg.setIdleSleepMs(75L);
        CanalConnector connector = mock(CanalConnector.class);
        CanalBatchHandler handler = mock(CanalBatchHandler.class);
        List<Long> sleeps = new ArrayList<>();

        Message emptyId = new Message(-1L);
        Message emptyEntries = new Message(9L);
        emptyEntries.setEntries(List.of());
        when(connector.getWithoutAck(1000)).thenReturn(emptyId, emptyEntries);

        CanalSyncRunner runner = new CanalSyncRunner(cfg, connector, handler, sleeps::add);
        runner.pollOnce();
        runner.pollOnce();

        verify(handler, never()).handleBatch(anyLong(), anyList());
        verify(connector, never()).ack(anyLong());
        assertEquals(List.of(75L, 75L), sleeps);
    }

    @Test
    void rollsBackWithCappedExponentialBackoffAndResetsAfterSuccess() {
        CanalConfig cfg = validConfig(100L, 500L);
        CanalConnector connector = mock(CanalConnector.class);
        CanalBatchHandler handler = mock(CanalBatchHandler.class);
        List<Long> sleeps = new ArrayList<>();

        Message batch = singleUserInsertMessage(10L);
        when(connector.getWithoutAck(1000)).thenReturn(batch);
        doThrow(new RuntimeException("ES unavailable"))
                .doThrow(new RuntimeException("ES unavailable"))
                .doThrow(new RuntimeException("ES unavailable"))
                .doThrow(new RuntimeException("ES unavailable"))
                .doNothing()
                .doThrow(new RuntimeException("ES blip"))
                .when(handler).handleBatch(anyLong(), anyList());

        CanalSyncRunner runner = new CanalSyncRunner(cfg, connector, handler, sleeps::add);
        for (int i = 0; i < 6; i++) {
            runner.pollOnce();
        }

        // 4 次连续失败：100 -> 200 -> 400 -> 500(上限)；第 5 次成功清零退避；第 6 次再次失败回到 100
        assertEquals(List.of(100L, 200L, 400L, 500L, 100L), sleeps);
        verify(connector, times(5)).rollback(10L);
        verify(connector, times(1)).ack(10L);
    }

    @Test
    void disconnectsAndReconnectsWhenPullFails() {
        CanalConfig cfg = validConfig(100L, 500L);
        CanalConnector connector = mock(CanalConnector.class);
        CanalBatchHandler handler = mock(CanalBatchHandler.class);
        List<Long> sleeps = new ArrayList<>();

        Message batch = singleUserInsertMessage(21L);
        when(connector.getWithoutAck(1000))
                .thenThrow(new RuntimeException("socket reset"))
                .thenReturn(batch);

        CanalSyncRunner runner = new CanalSyncRunner(cfg, connector, handler, sleeps::add);
        runner.pollOnce();
        runner.pollOnce();

        assertEquals(List.of(100L), sleeps);
        verify(connector, times(1)).disconnect();
        verify(connector, times(2)).connect();
        verify(connector, times(2)).subscribe("mos\\..*");
        verify(connector, times(2)).rollback();
        verify(connector, times(1)).ack(21L);
    }

    @Test
    void loggingBatchHandlerHandlesNullValuesAndMasksPassword() {
        LoggingCanalBatchHandler loggingHandler = new LoggingCanalBatchHandler();
        Map<String, String> after = new java.util.LinkedHashMap<>();
        after.put("user_id", "1001");
        after.put("password", "raw-secret");
        after.put("avatar", null);

        CanalRowChange change = new CanalRowChange(
                "mos", "user", CanalEntry.EventType.INSERT, Map.of(), after);
        loggingHandler.handleBatch(1L, List.of(change));

        Map<String, String> sanitized = loggingHandler.sanitizeColumns(change.activeColumns());
        assertEquals("***", sanitized.get("password"));
        assertTrue(sanitized.containsKey("avatar"));
        assertNull(sanitized.get("avatar"));
    }

    @Test
    void lifecycleStartsNamedThreadProcessesBatchAndStopsCleanly() throws Exception {
        CanalConfig cfg = validConfig(100L, 500L);
        cfg.setIdleSleepMs(20L);
        CanalConnector connector = mock(CanalConnector.class);
        CanalBatchHandler handler = mock(CanalBatchHandler.class);

        Message batch = singleUserInsertMessage(99L);
        Message empty = new Message(-1L);
        when(connector.getWithoutAck(anyInt())).thenReturn(batch, empty);

        CountDownLatch handledLatch = new CountDownLatch(1);
        AtomicReference<String> threadNameRef = new AtomicReference<>();
        doAnswer(inv -> {
            threadNameRef.set(Thread.currentThread().getName());
            handledLatch.countDown();
            return null;
        }).when(handler).handleBatch(anyLong(), anyList());

        CanalSyncRunner runner = new CanalSyncRunner(cfg, connector, handler);
        assertEquals(Integer.MAX_VALUE - 100, runner.getPhase());
        runner.start();
        assertTrue(runner.isRunning());
        assertTrue(handledLatch.await(5, TimeUnit.SECONDS));
        assertEquals("mos-canal-sync", threadNameRef.get());

        runner.stop();
        assertFalse(runner.isRunning());
        verify(connector).disconnect();
    }

    private static CanalConfig validConfig(long initialBackoffMs, long maxBackoffMs) {
        CanalConfig cfg = new CanalConfig();
        cfg.setHost("127.0.0.1");
        cfg.setPort(11111);
        cfg.setDestination("example");
        cfg.setUsername("");
        cfg.setPassword("");
        cfg.setSubscribe("mos\\..*");
        cfg.setBatchSize(1000);
        cfg.setIdleSleepMs(50L);
        cfg.setInitialBackoffMs(initialBackoffMs);
        cfg.setMaxBackoffMs(maxBackoffMs);
        return cfg;
    }

    private static Message singleUserInsertMessage(long batchId) {
        CanalEntry.Entry entry = rowEntry(
                "mos",
                "user",
                CanalEntry.EventType.INSERT,
                false,
                List.of(rowData(List.of(), List.of(col("user_id", "1001", false))))
        );
        Message message = new Message(batchId);
        message.setEntries(List.of(entry));
        return message;
    }

    private static CanalEntry.Entry rowEntry(
            String schema,
            String table,
            CanalEntry.EventType eventType,
            boolean isDdl,
            List<CanalEntry.RowData> rows) {
        CanalEntry.RowChange rowChange = CanalEntry.RowChange.newBuilder()
                .setEventType(eventType)
                .setIsDdl(isDdl)
                .addAllRowDatas(rows)
                .build();
        CanalEntry.Header header = CanalEntry.Header.newBuilder()
                .setSchemaName(schema)
                .setTableName(table)
                .build();
        return CanalEntry.Entry.newBuilder()
                .setHeader(header)
                .setEntryType(CanalEntry.EntryType.ROWDATA)
                .setStoreValue(rowChange.toByteString())
                .build();
    }

    private static CanalEntry.RowData rowData(
            List<CanalEntry.Column> beforeColumns,
            List<CanalEntry.Column> afterColumns) {
        return CanalEntry.RowData.newBuilder()
                .addAllBeforeColumns(beforeColumns)
                .addAllAfterColumns(afterColumns)
                .build();
    }

    private static CanalEntry.Column col(String name, String value, boolean isNull) {
        CanalEntry.Column.Builder builder = CanalEntry.Column.newBuilder()
                .setName(name)
                .setIsNull(isNull);
        if (value != null) {
            builder.setValue(value);
        }
        return builder.build();
    }
}
