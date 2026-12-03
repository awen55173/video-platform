package com.mos.danmaku.gateway;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mos.config.NettyDanmakuConfig;
import com.mos.danmaku.model.vo.DanmakuBroadcastItem;
import io.netty.channel.Channel;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

/**
 * 房间合批广播器：按房间加锁保障顺序，以时间窗、条数、字节数任一条件触发合批，并合并高频在线人数推送
 */
@Slf4j
@Component
public class RoomBroadcaster {

    private static final String BATCH_PREFIX = "{\"type\":2,\"data\":[";
    private static final String BATCH_SUFFIX = "]}";
    private static final int ENVELOPE_OVERHEAD_BYTES = (BATCH_PREFIX + BATCH_SUFFIX).getBytes(StandardCharsets.UTF_8).length;

    private final NettyDanmakuConfig config;
    private final DanmakuRoomManager roomManager;
    private final ObjectMapper objectMapper;
    private final DanmakuMetrics metrics;
    private final ScheduledExecutorService externalScheduler;
    private final LongSupplier nanoTimeSource;

    private final ConcurrentHashMap<Long, RoomState> roomStates = new ConcurrentHashMap<>();
    private final Object schedulerLock = new Object();
    private volatile ScheduledExecutorService ownedScheduler;
    private volatile boolean shuttingDown;

    @Autowired
    public RoomBroadcaster(
            NettyDanmakuConfig config,
            DanmakuRoomManager roomManager,
            ObjectMapper objectMapper,
            DanmakuMetrics metrics) {
        this(config, roomManager, objectMapper, metrics, null, System::nanoTime);
    }

    RoomBroadcaster(
            NettyDanmakuConfig config,
            DanmakuRoomManager roomManager,
            ObjectMapper objectMapper,
            DanmakuMetrics metrics,
            ScheduledExecutorService externalScheduler,
            LongSupplier nanoTimeSource) {
        this.config = config;
        this.roomManager = roomManager;
        this.objectMapper = objectMapper;
        this.metrics = metrics;
        this.externalScheduler = externalScheduler;
        this.nanoTimeSource = nanoTimeSource;
    }

    /**
     * 初始化调度线程（由网关启动时调用，支持优雅关闭后重建）
     */
    public void initScheduler() {
        if (externalScheduler != null) {
            shuttingDown = false;
            return;
        }
        synchronized (schedulerLock) {
            shuttingDown = false;
            if (ownedScheduler == null || ownedScheduler.isShutdown()) {
                ownedScheduler = createOwnedScheduler();
            }
        }
    }

    /**
     * 将单条已校验弹幕加入对应房间合批队列；满足条数或字节数上限时立即刷出，否则等待时间窗刷出
     */
    public void enqueue(long videoId, DanmakuBroadcastItem item) {
        if (item == null || shuttingDown || roomManager.onlineCount(videoId) <= 0) {
            return;
        }
        final String itemJson;
        try {
            itemJson = objectMapper.writeValueAsString(item);
        } catch (JsonProcessingException ex) {
            log.error("Failed to serialize danmaku broadcast item: bulletId={}, videoId={}",
                    item.bulletId(), videoId, ex);
            return;
        }
        int itemBytes = itemJson.getBytes(StandardCharsets.UTF_8).length;

        boolean shouldCleanupEmptyRoom = false;
        while (!shuttingDown) {
            RoomState state = roomStates.computeIfAbsent(videoId, id -> new RoomState());
            synchronized (state) {
                if (state.destroyed) {
                    continue;
                }
                if (roomManager.onlineCount(videoId) <= 0) {
                    shouldCleanupEmptyRoom = true;
                    break;
                }
                if (!state.pendingItemJsons.isEmpty()
                        && state.pendingBytes + 1 + itemBytes > config.getBatchMaxBytes()) {
                    flushLocked(videoId, state);
                }

                int addedBytes = state.pendingItemJsons.isEmpty() ? itemBytes : 1 + itemBytes;
                state.pendingItemJsons.add(itemJson);
                state.pendingBytes += addedBytes;

                if (state.pendingItemJsons.size() >= config.getBatchMaxItems()
                        || state.pendingBytes >= config.getBatchMaxBytes()) {
                    flushLocked(videoId, state);
                } else if (state.batchFuture == null) {
                    scheduleBatchFlushLocked(videoId, state);
                }
                break;
            }
        }
        if (shouldCleanupEmptyRoom || roomManager.onlineCount(videoId) <= 0) {
            destroyRoom(videoId);
        }
    }

    /**
     * 新观众进房时触发：窗口外全房广播，窗口内先单独给新连接立即回推在线人数快照再走尾部合并
     */
    public void onClientJoined(long videoId, Channel newChannel) {
        onOnlineCountChanged(videoId, newChannel);
    }

    /**
     * 处理房间在线人数变更：首个事件立即推送，合批窗口内高频进出仅触发一次尾部最新人数推送
     */
    public void onOnlineCountChanged(long videoId) {
        onOnlineCountChanged(videoId, null);
    }

    private void onOnlineCountChanged(long videoId, Channel newChannel) {
        if (shuttingDown) {
            return;
        }
        if (roomManager.onlineCount(videoId) <= 0) {
            destroyRoom(videoId);
            return;
        }
        boolean shouldDestroyEmptyRoom = false;
        while (!shuttingDown) {
            RoomState state = roomStates.computeIfAbsent(videoId, id -> new RoomState());
            synchronized (state) {
                if (state.destroyed) {
                    continue;
                }
                int liveCount = roomManager.onlineCount(videoId);
                if (liveCount <= 0) {
                    shouldDestroyEmptyRoom = true;
                    break;
                }
                long now = nanoTimeSource.getAsLong();
                long coalesceNanos = TimeUnit.MILLISECONDS.toNanos(config.getOnlineCountCoalesceMs());
                if (coalesceNanos == 0
                        || !state.hasPushedOnlineCount
                        || (now - state.lastOnlinePushNanos) >= coalesceNanos) {
                    if (state.onlineCountFuture != null) {
                        state.onlineCountFuture.cancel(false);
                        state.onlineCountFuture = null;
                    }
                    state.onlineCountDirty = false;
                    state.hasPushedOnlineCount = true;
                    state.lastOnlinePushNanos = now;
                    roomManager.broadcastOnlineCount(videoId, liveCount);
                } else {
                    state.onlineCountDirty = true;
                    if (state.onlineCountFuture == null) {
                        long remainingNanos = coalesceNanos - (now - state.lastOnlinePushNanos);
                        long delayMs = Math.max(1L, (remainingNanos + 999_999L) / 1_000_000L);
                        scheduleOnlineCountFlushLocked(videoId, state, delayMs);
                    }
                    if (newChannel != null) {
                        roomManager.sendOnlineCount(newChannel, liveCount);
                    }
                }
                break;
            }
        }
        if (shouldDestroyEmptyRoom) {
            destroyRoom(videoId);
        }
    }

    /**
     * 销毁空房间的合批状态与定时器，防止长运行下的房间状态泄漏
     */
    public void destroyRoom(long videoId) {
        roomStates.computeIfPresent(videoId, (id, state) -> {
            if (roomManager.onlineCount(id) > 0) {
                return state;
            }
            synchronized (state) {
                state.destroy();
            }
            return null;
        });
    }

    /**
     * 停机前刷出所有房间剩余弹幕，随后销毁状态并关闭调度线程
     */
    public void flushAllAndShutdown() {
        shuttingDown = true;
        for (Map.Entry<Long, RoomState> entry : roomStates.entrySet()) {
            long videoId = entry.getKey();
            RoomState state = entry.getValue();
            synchronized (state) {
                if (!state.destroyed) {
                    flushLocked(videoId, state);
                    state.destroy();
                }
            }
        }
        roomStates.clear();

        ScheduledExecutorService toStop;
        synchronized (schedulerLock) {
            toStop = ownedScheduler;
            ownedScheduler = null;
        }
        if (toStop != null) {
            toStop.shutdown();
            try {
                if (!toStop.awaitTermination(config.getShutdownTimeoutSeconds(), TimeUnit.SECONDS)) {
                    toStop.shutdownNow();
                    toStop.awaitTermination(1, TimeUnit.SECONDS);
                }
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                toStop.shutdownNow();
            }
        }
    }

    public int trackedRoomCount() {
        return roomStates.size();
    }

    private void scheduleBatchFlushLocked(long videoId, RoomState state) {
        ScheduledExecutorService scheduler = ensureScheduler();
        if (scheduler == null) {
            flushLocked(videoId, state);
            return;
        }
        long expectedGen = state.generation;
        try {
            state.batchFuture = scheduler.schedule(
                    () -> flushIfGenerationMatches(videoId, state, expectedGen),
                    config.getBatchWindowMs(),
                    TimeUnit.MILLISECONDS);
        } catch (RejectedExecutionException ex) {
            log.debug("Broadcaster scheduler rejected batch timer, flushing synchronously: videoId={}", videoId);
            flushLocked(videoId, state);
        }
    }

    private void flushIfGenerationMatches(long videoId, RoomState state, long expectedGen) {
        synchronized (state) {
            if (state.destroyed || state.generation != expectedGen) {
                return;
            }
            state.batchFuture = null;
            flushLocked(videoId, state);
        }
        if (roomManager.onlineCount(videoId) <= 0) {
            destroyRoom(videoId);
        }
    }

    private void flushLocked(long videoId, RoomState state) {
        if (state.pendingItemJsons.isEmpty()) {
            return;
        }
        int batchSize = state.pendingItemJsons.size();
        state.generation++;
        if (state.batchFuture != null) {
            state.batchFuture.cancel(false);
            state.batchFuture = null;
        }
        String payload = BATCH_PREFIX + String.join(",", state.pendingItemJsons) + BATCH_SUFFIX;
        state.pendingItemJsons.clear();
        state.pendingBytes = ENVELOPE_OVERHEAD_BYTES;
        metrics.recordBroadcastBatch(batchSize);
        roomManager.broadcastText(videoId, payload);
    }

    private void scheduleOnlineCountFlushLocked(long videoId, RoomState state, long delayMs) {
        ScheduledExecutorService scheduler = ensureScheduler();
        if (scheduler == null) {
            return;
        }
        try {
            state.onlineCountFuture = scheduler.schedule(
                    () -> flushOnlineCountIfDirty(videoId, state),
                    delayMs,
                    TimeUnit.MILLISECONDS);
        } catch (RejectedExecutionException ex) {
            log.debug("Broadcaster scheduler rejected online-count timer: videoId={}", videoId);
        }
    }

    private void flushOnlineCountIfDirty(long videoId, RoomState state) {
        boolean shouldDestroyEmptyRoom = false;
        synchronized (state) {
            state.onlineCountFuture = null;
            if (state.destroyed || !state.onlineCountDirty) {
                return;
            }
            state.onlineCountDirty = false;
            int liveCount = roomManager.onlineCount(videoId);
            if (liveCount <= 0) {
                shouldDestroyEmptyRoom = true;
            } else {
                state.hasPushedOnlineCount = true;
                state.lastOnlinePushNanos = nanoTimeSource.getAsLong();
                roomManager.broadcastOnlineCount(videoId, liveCount);
            }
        }
        if (shouldDestroyEmptyRoom) {
            destroyRoom(videoId);
        }
    }

    private ScheduledExecutorService ensureScheduler() {
        if (externalScheduler != null) {
            return externalScheduler;
        }
        if (shuttingDown) {
            return null;
        }
        ScheduledExecutorService current = ownedScheduler;
        if (current != null && !current.isShutdown()) {
            return current;
        }
        synchronized (schedulerLock) {
            if (shuttingDown) {
                return null;
            }
            if (ownedScheduler == null || ownedScheduler.isShutdown()) {
                ownedScheduler = createOwnedScheduler();
            }
            return ownedScheduler;
        }
    }

    private ScheduledExecutorService createOwnedScheduler() {
        return Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "mos-danmaku-broadcaster");
            thread.setDaemon(false);
            return thread;
        });
    }

    private static final class RoomState {
        final List<String> pendingItemJsons = new ArrayList<>();
        int pendingBytes = ENVELOPE_OVERHEAD_BYTES;
        long generation;
        ScheduledFuture<?> batchFuture;
        boolean destroyed;

        long lastOnlinePushNanos;
        boolean hasPushedOnlineCount;
        boolean onlineCountDirty;
        ScheduledFuture<?> onlineCountFuture;

        void destroy() {
            destroyed = true;
            generation++;
            if (batchFuture != null) {
                batchFuture.cancel(false);
                batchFuture = null;
            }
            if (onlineCountFuture != null) {
                onlineCountFuture.cancel(false);
                onlineCountFuture = null;
            }
            pendingItemJsons.clear();
            pendingBytes = ENVELOPE_OVERHEAD_BYTES;
            onlineCountDirty = false;
        }
    }
}
