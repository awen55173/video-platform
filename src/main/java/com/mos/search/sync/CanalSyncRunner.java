package com.mos.search.sync;

import com.alibaba.otter.canal.client.CanalConnector;
import com.alibaba.otter.canal.protocol.CanalEntry;
import com.alibaba.otter.canal.protocol.Message;
import com.google.protobuf.InvalidProtocolBufferException;
import com.mos.config.CanalConfig;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.LongConsumer;

/**
 * Canal Binlog 拉取主循环：独立命名线程拉取 -> 消费 -> 手动 ack/rollback，失败按指数退避重试
 */
@Slf4j
@Component
@ConditionalOnProperty(prefix = "mos.canal", name = "enabled", havingValue = "true", matchIfMissing = true)
public class CanalSyncRunner implements SmartLifecycle {

    private static final String WORKER_THREAD_NAME = "mos-canal-sync";
    private static final long STOP_JOIN_TIMEOUT_MS = 5000L;

    private final CanalConfig config;
    private final CanalConnector connector;
    private final CanalBatchHandler batchHandler;
    private final LongConsumer sleeper;
    private final AtomicBoolean running = new AtomicBoolean(false);

    private volatile Thread workerThread;
    private boolean connected;
    private long currentBackoffMs;

    @Autowired
    public CanalSyncRunner(
            CanalConfig config,
            CanalConnector connector,
            CanalBatchHandler batchHandler) {
        this(config, connector, batchHandler, CanalSyncRunner::sleepMillis);
    }

    CanalSyncRunner(
            CanalConfig config,
            CanalConnector connector,
            CanalBatchHandler batchHandler,
            LongConsumer sleeper) {
        this.config = Objects.requireNonNull(config, "config must not be null");
        this.connector = Objects.requireNonNull(connector, "connector must not be null");
        this.batchHandler = Objects.requireNonNull(batchHandler, "batchHandler must not be null");
        this.sleeper = Objects.requireNonNull(sleeper, "sleeper must not be null");
        this.config.validateProperties();
        this.currentBackoffMs = this.config.getInitialBackoffMs();
    }

    @Override
    public void start() {
        config.validateProperties();
        if (!running.compareAndSet(false, true)) {
            return;
        }
        // 重置指数退避计数器
        currentBackoffMs = config.getInitialBackoffMs();
        Thread thread = new Thread(this::runLoop, WORKER_THREAD_NAME);
        thread.setDaemon(false);
        this.workerThread = thread;
        thread.start();
        log.info("Started CanalSyncRunner thread={}, destination={}, subscribe={}",
                WORKER_THREAD_NAME, config.getDestination(), config.getSubscribe());
    }

    @Override
    public void stop() {
        if (!running.compareAndSet(true, false)) {
            return;
        }
        Thread thread = this.workerThread;
        if (thread != null) {
            thread.interrupt();
            try {
                thread.join(STOP_JOIN_TIMEOUT_MS);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            } finally {
                this.workerThread = null;
            }
        }
        safeDisconnect();
        log.info("Stopped CanalSyncRunner destination={}", config.getDestination());
    }

    @Override
    public void stop(Runnable callback) {
        try {
            stop();
        } finally {
            callback.run();
        }
    }

    @Override
    public boolean isRunning() {
        return running.get();
    }

    @Override
    public int getPhase() {
        return Integer.MAX_VALUE - 100;
    }

    private void runLoop() {
        while (running.get() && !Thread.currentThread().isInterrupted()) {
            pollOnce();
        }
    }

    /**
     * 执行单轮“检查连接 -> getWithoutAck -> 处理 -> ack / rollback+指数退避”
     */
    void pollOnce() {
        long batchId = -1L;
        try {
            ensureConnected();
            Message message = connector.getWithoutAck(config.getBatchSize());
            if (message == null || message.getId() == -1L
                    || message.getEntries() == null || message.getEntries().isEmpty()) {
                currentBackoffMs = config.getInitialBackoffMs();
                sleeper.accept(config.getIdleSleepMs());
                return;
            }

            batchId = message.getId();
            List<CanalRowChange> changes = parseEntries(message.getEntries());
            if (!changes.isEmpty()) {
                batchHandler.handleBatch(batchId, changes);
            }
            connector.ack(batchId);
            currentBackoffMs = config.getInitialBackoffMs();
        } catch (Exception ex) {
            handlePollFailure(batchId, ex);
        }
    }

    private void ensureConnected() {
        if (connected) {
            return;
        }
        connector.connect();
        connector.subscribe(config.getSubscribe());
        connector.rollback();
        connected = true;
        currentBackoffMs = config.getInitialBackoffMs();
        log.info("Connected and subscribed Canal connector destination={}, filter={}",
                config.getDestination(), config.getSubscribe());
    }

    private void handlePollFailure(long batchId, Exception ex) {
        if (batchId > 0) {
            log.error("Failed to process Canal batchId={}, rolling back", batchId, ex);
            try {
                connector.rollback(batchId);
            } catch (Exception rollbackEx) {
                log.warn("Failed to rollback Canal batchId={}, resetting connection", batchId, rollbackEx);
                connected = false;
                safeDisconnect();
            }
        } else {
            log.warn("Failed to pull Canal batch, resetting connection", ex);
            connected = false;
            safeDisconnect();
        }

        if (!Thread.currentThread().isInterrupted()) {
            sleeper.accept(currentBackoffMs);
            long doubled = currentBackoffMs > config.getMaxBackoffMs() / 2L
                    ? config.getMaxBackoffMs()
                    : currentBackoffMs * 2L;
            currentBackoffMs = Math.min(doubled, config.getMaxBackoffMs());
        }
    }

    private void safeDisconnect() {
        connected = false;
        try {
            connector.disconnect();
        } catch (Exception ex) {
            log.warn("Ignoring exception while disconnecting CanalConnector", ex);
        }
    }

    List<CanalRowChange> parseEntries(List<CanalEntry.Entry> entries) {
        List<CanalRowChange> changes = new ArrayList<>();
        for (CanalEntry.Entry entry : entries) {
            CanalEntry.EntryType entryType = entry.getEntryType();
            if (entryType == CanalEntry.EntryType.TRANSACTIONBEGIN
                    || entryType == CanalEntry.EntryType.TRANSACTIONEND
                    || entryType != CanalEntry.EntryType.ROWDATA) {
                continue;
            }

            final CanalEntry.RowChange rowChange;
            try {
                rowChange = CanalEntry.RowChange.parseFrom(entry.getStoreValue());
            } catch (InvalidProtocolBufferException ex) {
                throw new IllegalStateException("Failed to parse Canal RowChange protobuf payload", ex);
            }

            if (rowChange.getIsDdl()) {
                continue;
            }

            CanalEntry.EventType eventType = rowChange.getEventType();
            if (eventType != CanalEntry.EventType.INSERT
                    && eventType != CanalEntry.EventType.UPDATE
                    && eventType != CanalEntry.EventType.DELETE) {
                continue;
            }

            String schema = entry.getHeader().getSchemaName();
            String table = entry.getHeader().getTableName();
            for (CanalEntry.RowData rowData : rowChange.getRowDatasList()) {
                Map<String, String> beforeColumns = toColumnMap(rowData.getBeforeColumnsList());
                Map<String, String> afterColumns = toColumnMap(rowData.getAfterColumnsList());
                changes.add(new CanalRowChange(schema, table, eventType, beforeColumns, afterColumns));
            }
        }
        return changes;
    }

    private static Map<String, String> toColumnMap(List<CanalEntry.Column> columns) {
        if (columns == null || columns.isEmpty()) {
            return Map.of();
        }
        Map<String, String> map = new LinkedHashMap<>(columns.size());
        for (CanalEntry.Column column : columns) {
            map.put(column.getName(), column.getIsNull() ? null : column.getValue());
        }
        return map;
    }

    private static void sleepMillis(long millis) {
        if (millis <= 0) {
            return;
        }
        try {
            Thread.sleep(millis);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }
}
