package com.mos.danmaku.gateway;

import com.mos.testsupport.UnitTest;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mos.config.NettyDanmakuConfig;
import com.mos.danmaku.model.vo.DanmakuBroadcastItem;
import io.netty.channel.Channel;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.Delayed;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@UnitTest
class RoomBroadcasterTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void flushesBatchWhenTimeWindowExpires() throws Exception {
        DanmakuRoomManager roomManager = mock(DanmakuRoomManager.class);
        when(roomManager.onlineCount(200001L)).thenReturn(1);
        DeterministicScheduler scheduler = new DeterministicScheduler();
        AtomicLong nowNanos = new AtomicLong(1_000_000_000L);
        NettyDanmakuConfig cfg = config(100, 50, 16384, 1000);
        DanmakuMetrics metrics = new DanmakuMetrics();
        RoomBroadcaster broadcaster = new RoomBroadcaster(cfg, roomManager, objectMapper, metrics, scheduler, nowNanos::get);

        broadcaster.enqueue(200001L, item(1L, "first"));
        broadcaster.enqueue(200001L, item(2L, "second"));

        verify(roomManager, never()).broadcastText(anyLong(), anyString());
        assertEquals(1, scheduler.tasks.size());
        assertEquals(100L, scheduler.tasks.get(0).delayMs);

        scheduler.runAllPending();

        ArgumentCaptor<String> payloadCaptor = ArgumentCaptor.forClass(String.class);
        verify(roomManager, times(1)).broadcastText(eq(200001L), payloadCaptor.capture());
        JsonNode root = objectMapper.readTree(payloadCaptor.getValue());
        assertEquals(DanmakuProtocol.TYPE_DANMAKU_BATCH, root.get("type").asInt());
        assertEquals(2, root.get("data").size());
        assertEquals("1", root.get("data").get(0).get("bulletId").asText());
        assertEquals("2", root.get("data").get(1).get("bulletId").asText());
        assertEquals(1L, metrics.snapshot().broadcastBatches());
        assertEquals(2L, metrics.snapshot().broadcastItems());
    }

    @Test
    void flushesImmediatelyOnMaxItemsAndIgnoresStaleTimerByGeneration() throws Exception {
        DanmakuRoomManager roomManager = mock(DanmakuRoomManager.class);
        when(roomManager.onlineCount(200001L)).thenReturn(1);
        DeterministicScheduler scheduler = new DeterministicScheduler();
        NettyDanmakuConfig cfg = config(100, 3, 16384, 1000);
        RoomBroadcaster broadcaster = new RoomBroadcaster(
                cfg, roomManager, objectMapper, new DanmakuMetrics(), scheduler, System::nanoTime);

        broadcaster.enqueue(200001L, item(1L, "one"));
        broadcaster.enqueue(200001L, item(2L, "two"));
        ScheduledTask firstTimer = scheduler.tasks.get(0);
        assertFalse(firstTimer.cancelled);

        // 第 3 条达到 batchMaxItems=3，立即触发合批发送并作废旧定时器
        broadcaster.enqueue(200001L, item(3L, "three"));

        assertTrue(firstTimer.cancelled);
        ArgumentCaptor<String> payloadCaptor = ArgumentCaptor.forClass(String.class);
        verify(roomManager, times(1)).broadcastText(eq(200001L), payloadCaptor.capture());
        JsonNode batch1 = objectMapper.readTree(payloadCaptor.getValue());
        assertEquals(3, batch1.get("data").size());

        // 强行执行旧代定时器（模拟竞态过期触发），不能产生任何重复广播
        firstTimer.runIgnoringCancel();
        verify(roomManager, times(1)).broadcastText(anyLong(), anyString());

        // 下一条弹幕应开启新一代定时器并在窗口到期后正确发出
        broadcaster.enqueue(200001L, item(4L, "four"));
        verify(roomManager, times(1)).broadcastText(anyLong(), anyString());
        scheduler.runAllPending();
        verify(roomManager, times(2)).broadcastText(eq(200001L), payloadCaptor.capture());
        JsonNode batch2 = objectMapper.readTree(payloadCaptor.getValue());
        assertEquals(1, batch2.get("data").size());
        assertEquals("4", batch2.get("data").get(0).get("bulletId").asText());
    }

    @Test
    void splitsBatchBeforeExceedingMaxBytesAndFlushesOversizedItemImmediately() throws Exception {
        DanmakuRoomManager roomManager = mock(DanmakuRoomManager.class);
        when(roomManager.onlineCount(300001L)).thenReturn(1);
        DeterministicScheduler scheduler = new DeterministicScheduler();
        NettyDanmakuConfig cfg = config(100, 50, 2048, 1000);
        RoomBroadcaster broadcaster = new RoomBroadcaster(
                cfg, roomManager, objectMapper, new DanmakuMetrics(), scheduler, System::nanoTime);

        DanmakuBroadcastItem mediumA = item(10L, "A".repeat(750));
        DanmakuBroadcastItem mediumB = item(11L, "B".repeat(750));
        DanmakuBroadcastItem mediumC = item(12L, "C".repeat(750));
        int singleBytes = objectMapper.writeValueAsString(mediumA).getBytes(StandardCharsets.UTF_8).length;
        // 确保 2 条 <= 2048，但 3 条会超过 2048
        assertTrue(21 + singleBytes * 2 + 1 <= 2048);
        assertTrue(21 + singleBytes * 3 + 2 > 2048);

        broadcaster.enqueue(300001L, mediumA);
        broadcaster.enqueue(300001L, mediumB);
        verify(roomManager, never()).broadcastText(anyLong(), anyString());

        // 加入第 3 条会溢出 2048B，先立即刷出前 2 条，第 3 条留在新批次里等待定时器
        broadcaster.enqueue(300001L, mediumC);
        ArgumentCaptor<String> captor = ArgumentCaptor.forClass(String.class);
        verify(roomManager, times(1)).broadcastText(eq(300001L), captor.capture());
        assertEquals(2, objectMapper.readTree(captor.getValue()).get("data").size());

        scheduler.runAllPending();
        verify(roomManager, times(2)).broadcastText(eq(300001L), captor.capture());
        JsonNode secondFlush = objectMapper.readTree(captor.getValue());
        assertEquals(1, secondFlush.get("data").size());
        assertEquals("12", secondFlush.get("data").get(0).get("bulletId").asText());

        // 单条本身大于等于 batchMaxBytes 时应立即单独发出
        DanmakuBroadcastItem oversized = item(13L, "X".repeat(2050));
        broadcaster.enqueue(300001L, oversized);
        verify(roomManager, times(3)).broadcastText(eq(300001L), captor.capture());
        assertEquals("13", objectMapper.readTree(captor.getValue()).get("data").get(0).get("bulletId").asText());
    }

    @Test
    void isolatesRoomsAndCleansUpStateOnDestroyRoom() throws Exception {
        DanmakuRoomManager roomManager = mock(DanmakuRoomManager.class);
        when(roomManager.onlineCount(101L)).thenReturn(1);
        when(roomManager.onlineCount(102L)).thenReturn(1);
        DeterministicScheduler scheduler = new DeterministicScheduler();
        NettyDanmakuConfig cfg = config(100, 50, 16384, 1000);
        RoomBroadcaster broadcaster = new RoomBroadcaster(
                cfg, roomManager, objectMapper, new DanmakuMetrics(), scheduler, System::nanoTime);

        broadcaster.enqueue(101L, item(1L, "r1"));
        broadcaster.enqueue(102L, item(2L, "r2"));
        assertEquals(2, broadcaster.trackedRoomCount());

        // 房间 101 仍有在线用户时不销毁；房间 102 变为空房后取消定时器并销毁状态
        when(roomManager.onlineCount(102L)).thenReturn(0);
        broadcaster.destroyRoom(101L);
        broadcaster.destroyRoom(102L);
        assertEquals(1, broadcaster.trackedRoomCount());

        scheduler.runAllPending();
        verify(roomManager, times(1)).broadcastText(eq(101L), anyString());
        verify(roomManager, never()).broadcastText(eq(102L), anyString());
    }

    @Test
    void skipsAndCleansUpRoomStateWhenRoomBecomesEmptyDuringEnqueueRace() {
        DanmakuRoomManager roomManager = mock(DanmakuRoomManager.class);
        DeterministicScheduler scheduler = new DeterministicScheduler();
        NettyDanmakuConfig cfg = config(100, 50, 16384, 1000);
        RoomBroadcaster broadcaster = new RoomBroadcaster(
                cfg, roomManager, objectMapper, new DanmakuMetrics(), scheduler, System::nanoTime);

        // 场景 A：空房直接 enqueue，不创建 RoomState 也不注册定时器
        when(roomManager.onlineCount(701L)).thenReturn(0);
        broadcaster.enqueue(701L, item(1L, "orphan"));
        assertEquals(0, broadcaster.trackedRoomCount());
        assertEquals(0, scheduler.tasks.size());

        // 场景 B：入队时尚有 1 人，定时刷批前房间变空 -> 刷批后自动清理空 RoomState
        when(roomManager.onlineCount(702L)).thenReturn(1);
        broadcaster.enqueue(702L, item(2L, "last msg"));
        assertEquals(1, broadcaster.trackedRoomCount());

        when(roomManager.onlineCount(702L)).thenReturn(0);
        scheduler.runAllPending();
        assertEquals(0, broadcaster.trackedRoomCount());
    }

    @Test
    void sendsImmediateOnlineSnapshotToNewJoinerWithinCoalesceWindow() {
        DanmakuRoomManager roomManager = mock(DanmakuRoomManager.class);
        DeterministicScheduler scheduler = new DeterministicScheduler();
        AtomicLong nowNanos = new AtomicLong(10_000_000_000L);
        NettyDanmakuConfig cfg = config(100, 50, 16384, 1000);
        RoomBroadcaster broadcaster = new RoomBroadcaster(
                cfg, roomManager, objectMapper, new DanmakuMetrics(), scheduler, nowNanos::get);

        Channel ch1 = mock(Channel.class);
        Channel ch2 = mock(Channel.class);

        when(roomManager.onlineCount(800L)).thenReturn(1);
        broadcaster.onClientJoined(800L, ch1);
        verify(roomManager, times(1)).broadcastOnlineCount(800L, 1);
        verify(roomManager, never()).sendOnlineCount(any(), anyInt());

        // 1 秒合并窗口内第 2 人进房：第 2 人立即收到当前在线人数快照，全房广播仍走尾部合并
        nowNanos.addAndGet(TimeUnit.MILLISECONDS.toNanos(100));
        when(roomManager.onlineCount(800L)).thenReturn(2);
        broadcaster.onClientJoined(800L, ch2);
        verify(roomManager, times(1)).sendOnlineCount(ch2, 2);
        verify(roomManager, times(1)).broadcastOnlineCount(anyLong(), anyInt());
        assertEquals(1, scheduler.tasks.size());

        nowNanos.addAndGet(TimeUnit.MILLISECONDS.toNanos(950));
        scheduler.runAllPending();
        verify(roomManager, times(1)).broadcastOnlineCount(800L, 2);
    }

    @Test
    void coalescesOnlineCountBurstWithinWindowAndFlushesRemainingOnShutdown() throws Exception {
        DanmakuRoomManager roomManager = mock(DanmakuRoomManager.class);
        DeterministicScheduler scheduler = new DeterministicScheduler();
        AtomicLong nowNanos = new AtomicLong(10_000_000_000L);
        NettyDanmakuConfig cfg = config(100, 50, 16384, 1000);
        RoomBroadcaster broadcaster = new RoomBroadcaster(
                cfg, roomManager, objectMapper, new DanmakuMetrics(), scheduler, nowNanos::get);

        // 首次进入立即推送
        when(roomManager.onlineCount(500L)).thenReturn(1);
        broadcaster.onOnlineCountChanged(500L);
        verify(roomManager, times(1)).broadcastOnlineCount(500L, 1);

        // 1 秒窗口内多次高频变动，仅调度 1 个尾部定时器且不立即刷写
        nowNanos.addAndGet(TimeUnit.MILLISECONDS.toNanos(100));
        when(roomManager.onlineCount(500L)).thenReturn(2);
        broadcaster.onOnlineCountChanged(500L);

        nowNanos.addAndGet(TimeUnit.MILLISECONDS.toNanos(100));
        when(roomManager.onlineCount(500L)).thenReturn(3);
        broadcaster.onOnlineCountChanged(500L);

        nowNanos.addAndGet(TimeUnit.MILLISECONDS.toNanos(100));
        when(roomManager.onlineCount(500L)).thenReturn(2);
        broadcaster.onOnlineCountChanged(500L);

        verify(roomManager, times(1)).broadcastOnlineCount(anyLong(), anyInt());
        assertEquals(1, scheduler.tasks.size());

        // 窗口到期后仅推送一次最新在线人数 2
        nowNanos.addAndGet(TimeUnit.MILLISECONDS.toNanos(750));
        scheduler.runAllPending();
        verify(roomManager, times(1)).broadcastOnlineCount(500L, 2);

        // 超过窗口后的新变动再次立即推送
        nowNanos.addAndGet(TimeUnit.MILLISECONDS.toNanos(1000));
        when(roomManager.onlineCount(500L)).thenReturn(5);
        broadcaster.onOnlineCountChanged(500L);
        verify(roomManager, times(1)).broadcastOnlineCount(500L, 5);

        // 停机前刷出所有缓冲弹幕并清空房间状态
        broadcaster.enqueue(500L, item(99L, "before stop"));
        verify(roomManager, never()).broadcastText(anyLong(), anyString());
        broadcaster.flushAllAndShutdown();
        verify(roomManager, times(1)).broadcastText(eq(500L), anyString());
        assertEquals(0, broadcaster.trackedRoomCount());
    }

    private DanmakuBroadcastItem item(long bulletId, String text) {
        return new DanmakuBroadcastItem(String.valueOf(bulletId), "1001", text, "#FFFFFF", 12.5);
    }

    private NettyDanmakuConfig config(int batchWindowMs, int batchMaxItems, int batchMaxBytes, int onlineCoalesceMs) {
        NettyDanmakuConfig cfg = new NettyDanmakuConfig();
        cfg.setHost("127.0.0.1");
        cfg.setPort(0);
        cfg.setWebsocketPath("/ws/bulletScreen");
        cfg.setBossThreads(1);
        cfg.setWorkerThreads(1);
        cfg.setMaxHttpContentLength(65536);
        cfg.setMaxFramePayloadLength(16384);
        cfg.setBusinessThreads(2);
        cfg.setBusinessQueueCapacity(64);
        cfg.setBatchWindowMs(batchWindowMs);
        cfg.setBatchMaxItems(batchMaxItems);
        cfg.setBatchMaxBytes(batchMaxBytes);
        cfg.setOnlineCountCoalesceMs(onlineCoalesceMs);
        cfg.setShutdownQuietPeriodSeconds(0);
        cfg.setShutdownTimeoutSeconds(2);
        return cfg;
    }

    private static final class DeterministicScheduler implements ScheduledExecutorService {

        private final List<ScheduledTask> tasks = new ArrayList<>();

        void runAllPending() {
            List<ScheduledTask> snapshot = new ArrayList<>(tasks);
            for (ScheduledTask task : snapshot) {
                if (!task.cancelled && !task.done) {
                    task.run();
                }
            }
        }

        @Override
        public ScheduledFuture<?> schedule(Runnable command, long delay, TimeUnit unit) {
            ScheduledTask task = new ScheduledTask(command, unit.toMillis(delay));
            tasks.add(task);
            return task;
        }

        @Override
        public <V> ScheduledFuture<V> schedule(Callable<V> callable, long delay, TimeUnit unit) {
            throw new UnsupportedOperationException();
        }

        @Override
        public ScheduledFuture<?> scheduleAtFixedRate(Runnable command, long initialDelay, long period, TimeUnit unit) {
            throw new UnsupportedOperationException();
        }

        @Override
        public ScheduledFuture<?> scheduleWithFixedDelay(Runnable command, long initialDelay, long delay, TimeUnit unit) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void shutdown() {
        }

        @Override
        public List<Runnable> shutdownNow() {
            return Collections.emptyList();
        }

        @Override
        public boolean isShutdown() {
            return false;
        }

        @Override
        public boolean isTerminated() {
            return false;
        }

        @Override
        public boolean awaitTermination(long timeout, TimeUnit unit) {
            return true;
        }

        @Override
        public <T> Future<T> submit(Callable<T> task) {
            throw new UnsupportedOperationException();
        }

        @Override
        public <T> Future<T> submit(Runnable task, T result) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Future<?> submit(Runnable task) {
            throw new UnsupportedOperationException();
        }

        @Override
        public <T> List<Future<T>> invokeAll(Collection<? extends Callable<T>> tasks) {
            throw new UnsupportedOperationException();
        }

        @Override
        public <T> List<Future<T>> invokeAll(Collection<? extends Callable<T>> tasks, long timeout, TimeUnit unit) {
            throw new UnsupportedOperationException();
        }

        @Override
        public <T> T invokeAny(Collection<? extends Callable<T>> tasks) {
            throw new UnsupportedOperationException();
        }

        @Override
        public <T> T invokeAny(Collection<? extends Callable<T>> tasks, long timeout, TimeUnit unit) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void execute(Runnable command) {
            command.run();
        }
    }

    private static final class ScheduledTask implements ScheduledFuture<Object> {

        private final Runnable command;
        private final long delayMs;
        private boolean cancelled;
        private boolean done;

        private ScheduledTask(Runnable command, long delayMs) {
            this.command = command;
            this.delayMs = delayMs;
        }

        void run() {
            if (!cancelled) {
                done = true;
                command.run();
            }
        }

        void runIgnoringCancel() {
            command.run();
        }

        @Override
        public long getDelay(TimeUnit unit) {
            return unit.convert(delayMs, TimeUnit.MILLISECONDS);
        }

        @Override
        public int compareTo(Delayed other) {
            return Long.compare(getDelay(TimeUnit.MILLISECONDS), other.getDelay(TimeUnit.MILLISECONDS));
        }

        @Override
        public boolean cancel(boolean mayInterruptIfRunning) {
            if (done) {
                return false;
            }
            cancelled = true;
            return true;
        }

        @Override
        public boolean isCancelled() {
            return cancelled;
        }

        @Override
        public boolean isDone() {
            return done || cancelled;
        }

        @Override
        public Object get() {
            return null;
        }

        @Override
        public Object get(long timeout, TimeUnit unit) {
            return null;
        }
    }
}
