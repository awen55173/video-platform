package com.mos.danmaku.gateway;

import io.micrometer.core.instrument.FunctionCounter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.Collections;
import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.LongAdder;

/**
 * 实时弹幕网关核心指标收集器（无锁累加计数、分阶段耗时统计与定时队列深度采样）
 */
@Slf4j
@Component
public class DanmakuMetrics {

    public enum Stage {
        AUTH,
        VIDEO_CHECK,
        PUBLISH
    }

    private final LongAdder framesReceived = new LongAdder();
    private final LongAdder rejectedQueueFull = new LongAdder();
    private final LongAdder authFailures = new LongAdder();
    private final LongAdder validationErrors = new LongAdder();
    private final LongAdder publishSuccess = new LongAdder();
    private final LongAdder publishFailures = new LongAdder();
    private final LongAdder broadcastBatches = new LongAdder();
    private final LongAdder broadcastItems = new LongAdder();
    private final LongAdder broadcastRecipients = new LongAdder();
    private final LongAdder writeFailures = new LongAdder();
    private final LongAdder unwritableChannels = new LongAdder();
    private final LongAdder heartbeatPingSent = new LongAdder();
    private final LongAdder heartbeatPongReceived = new LongAdder();
    private final LongAdder idleTimeoutClosed = new LongAdder();

    private final Map<Stage, StageAccumulator> stageAccumulators;
    private final Map<Stage, Timer> stageTimers;

    private final AtomicInteger sampledBusinessQueueSize = new AtomicInteger(0);
    private final AtomicInteger maxSampledBusinessQueueSize = new AtomicInteger(0);
    private final AtomicInteger sampledActiveBusinessThreads = new AtomicInteger(0);
    private final AtomicInteger sampledActiveRooms = new AtomicInteger(0);
    private final AtomicInteger sampledOnlineConnections = new AtomicInteger(0);
    private final AtomicLong lastSampledEpochMillis = new AtomicLong(0);

    public DanmakuMetrics() {
        this((MeterRegistry) null);
    }

    @Autowired
    public DanmakuMetrics(ObjectProvider<MeterRegistry> meterRegistryProvider) {
        this(meterRegistryProvider != null ? meterRegistryProvider.getIfAvailable() : null);
    }

    public DanmakuMetrics(MeterRegistry meterRegistry) {
        EnumMap<Stage, StageAccumulator> map = new EnumMap<>(Stage.class);
        EnumMap<Stage, Timer> timers = new EnumMap<>(Stage.class);
        for (Stage stage : Stage.values()) {
            map.put(stage, new StageAccumulator());
            if (meterRegistry != null) {
                timers.put(stage, Timer.builder("mos.danmaku.gateway.stage.duration")
                        .description("Danmaku gateway processing stage duration")
                        .tag("stage", stage.name().toLowerCase(Locale.ROOT))
                        .publishPercentileHistogram()
                        .register(meterRegistry));
            }
        }
        this.stageAccumulators = Collections.unmodifiableMap(map);
        this.stageTimers = Collections.unmodifiableMap(timers);
        if (meterRegistry != null) {
            registerMeters(meterRegistry);
        }
    }

    private void registerMeters(MeterRegistry registry) {
        registerAdderCounter(registry, "mos.danmaku.gateway.frames.received", "Total WebSocket danmaku frames received", framesReceived);
        registerAdderCounter(registry, "mos.danmaku.gateway.rejected.queue_full", "Total frames rejected due to full business queue", rejectedQueueFull);
        registerAdderCounter(registry, "mos.danmaku.gateway.auth.failures", "Total danmaku auth failures", authFailures);
        registerAdderCounter(registry, "mos.danmaku.gateway.validation.errors", "Total danmaku frame validation errors", validationErrors);
        registerAdderCounter(registry, "mos.danmaku.gateway.publish.success", "Total danmaku events published to MQ", publishSuccess);
        registerAdderCounter(registry, "mos.danmaku.gateway.publish.failures", "Total danmaku MQ publish failures", publishFailures);
        registerAdderCounter(registry, "mos.danmaku.gateway.broadcast.batches", "Total danmaku broadcast batches flushed", broadcastBatches);
        registerAdderCounter(registry, "mos.danmaku.gateway.broadcast.items", "Total danmaku items broadcast", broadcastItems);
        registerAdderCounter(registry, "mos.danmaku.gateway.broadcast.recipients", "Total danmaku broadcast recipients reached", broadcastRecipients);
        registerAdderCounter(registry, "mos.danmaku.gateway.write.failures", "Total WebSocket channel write failures", writeFailures);
        registerAdderCounter(registry, "mos.danmaku.gateway.unwritable.channels", "Total unwritable WebSocket channels encountered", unwritableChannels);
        registerAdderCounter(registry, "mos.danmaku.gateway.heartbeat.ping", "Total WebSocket heartbeat pings sent", heartbeatPingSent);
        registerAdderCounter(registry, "mos.danmaku.gateway.heartbeat.pong", "Total WebSocket heartbeat pongs received", heartbeatPongReceived);
        registerAdderCounter(registry, "mos.danmaku.gateway.idle.closed", "Total WebSocket connections closed due to idle timeout", idleTimeoutClosed);

        Gauge.builder("mos.danmaku.gateway.business.queue.size", sampledBusinessQueueSize, AtomicInteger::get)
                .description("Sampled danmaku business executor queue depth")
                .register(registry);
        Gauge.builder("mos.danmaku.gateway.business.queue.max", maxSampledBusinessQueueSize, AtomicInteger::get)
                .description("Peak sampled danmaku business executor queue depth")
                .register(registry);
        Gauge.builder("mos.danmaku.gateway.business.threads.active", sampledActiveBusinessThreads, AtomicInteger::get)
                .description("Sampled active danmaku business threads")
                .register(registry);
        Gauge.builder("mos.danmaku.gateway.rooms.active", sampledActiveRooms, AtomicInteger::get)
                .description("Sampled active danmaku video rooms")
                .register(registry);
        Gauge.builder("mos.danmaku.gateway.connections.online", sampledOnlineConnections, AtomicInteger::get)
                .description("Sampled online danmaku WebSocket connections")
                .register(registry);
    }

    private static void registerAdderCounter(MeterRegistry registry, String name, String description, LongAdder adder) {
        FunctionCounter.builder(name, adder, LongAdder::sum)
                .description(description)
                .register(registry);
    }

    public void recordFrameReceived() {
        framesReceived.increment();
    }

    public void recordRejectedQueueFull() {
        rejectedQueueFull.increment();
    }

    public void recordAuthFailure() {
        authFailures.increment();
    }

    public void recordValidationError() {
        validationErrors.increment();
    }

    public void recordPublishSuccess() {
        publishSuccess.increment();
    }

    public void recordPublishFailure() {
        publishFailures.increment();
    }

    public void recordBroadcastBatch(int itemCount) {
        broadcastBatches.increment();
        if (itemCount > 0) {
            broadcastItems.add(itemCount);
        }
    }

    public void recordBroadcastRecipients(int recipients) {
        if (recipients > 0) {
            broadcastRecipients.add(recipients);
        }
    }

    public void recordWriteFailures(int failures) {
        if (failures > 0) {
            writeFailures.add(failures);
        }
    }

    public void recordUnwritableChannels(int count) {
        if (count > 0) {
            unwritableChannels.add(count);
        }
    }

    public void recordHeartbeatPingSent() {
        heartbeatPingSent.increment();
    }

    public void recordHeartbeatPongReceived() {
        heartbeatPongReceived.increment();
    }

    public void recordIdleTimeoutClosed() {
        idleTimeoutClosed.increment();
    }

    public void recordStageDuration(Stage stage, long durationNanos) {
        if (stage == null) {
            return;
        }
        long clampedNanos = Math.max(0L, durationNanos);
        StageAccumulator accumulator = stageAccumulators.get(stage);
        if (accumulator != null) {
            accumulator.record(clampedNanos);
        }
        Timer timer = stageTimers.get(stage);
        if (timer != null) {
            timer.record(clampedNanos, TimeUnit.NANOSECONDS);
        }
    }

    /**
     * 定时采样网关业务线程池队列深度与在线房间/连接水位
     */
    public void sample(int queueSize, int activeThreads, int activeRooms, int onlineConnections, long nowEpochMillis) {
        int normalizedQueue = Math.max(0, queueSize);
        sampledBusinessQueueSize.set(normalizedQueue);
        maxSampledBusinessQueueSize.accumulateAndGet(normalizedQueue, Math::max);
        sampledActiveBusinessThreads.set(Math.max(0, activeThreads));
        sampledActiveRooms.set(Math.max(0, activeRooms));
        sampledOnlineConnections.set(Math.max(0, onlineConnections));
        lastSampledEpochMillis.set(nowEpochMillis);
        if (normalizedQueue > 0 || onlineConnections > 0) {
            log.debug("Danmaku gateway sample: queueSize={}, activeThreads={}, activeRooms={}, onlineConnections={}",
                    normalizedQueue, activeThreads, activeRooms, onlineConnections);
        }
    }

    public MetricsSnapshot snapshot() {
        EnumMap<Stage, StageSnapshot> stageSnapshots = new EnumMap<>(Stage.class);
        for (Map.Entry<Stage, StageAccumulator> entry : stageAccumulators.entrySet()) {
            stageSnapshots.put(entry.getKey(), entry.getValue().snapshot());
        }
        return new MetricsSnapshot(
                framesReceived.sum(),
                rejectedQueueFull.sum(),
                authFailures.sum(),
                validationErrors.sum(),
                publishSuccess.sum(),
                publishFailures.sum(),
                broadcastBatches.sum(),
                broadcastItems.sum(),
                broadcastRecipients.sum(),
                writeFailures.sum(),
                unwritableChannels.sum(),
                heartbeatPingSent.sum(),
                heartbeatPongReceived.sum(),
                idleTimeoutClosed.sum(),
                Collections.unmodifiableMap(stageSnapshots),
                sampledBusinessQueueSize.get(),
                maxSampledBusinessQueueSize.get(),
                sampledActiveBusinessThreads.get(),
                sampledActiveRooms.get(),
                sampledOnlineConnections.get(),
                lastSampledEpochMillis.get()
        );
    }

    private static final class StageAccumulator {
        private final LongAdder count = new LongAdder();
        private final LongAdder totalNanos = new LongAdder();
        private final AtomicLong maxNanos = new AtomicLong(0);

        void record(long durationNanos) {
            count.increment();
            totalNanos.add(durationNanos);
            maxNanos.accumulateAndGet(durationNanos, Math::max);
        }

        StageSnapshot snapshot() {
            return new StageSnapshot(count.sum(), totalNanos.sum(), maxNanos.get());
        }
    }

    public record StageSnapshot(long count, long totalNanos, long maxNanos) {

        public double averageMillis() {
            return count == 0 ? 0.0 : (totalNanos / 1_000_000.0) / count;
        }

        public double maxMillis() {
            return maxNanos / 1_000_000.0;
        }
    }

    public record MetricsSnapshot(
            long framesReceived,
            long rejectedQueueFull,
            long authFailures,
            long validationErrors,
            long publishSuccess,
            long publishFailures,
            long broadcastBatches,
            long broadcastItems,
            long broadcastRecipients,
            long writeFailures,
            long unwritableChannels,
            long heartbeatPingSent,
            long heartbeatPongReceived,
            long idleTimeoutClosed,
            Map<Stage, StageSnapshot> stageLatencies,
            int sampledBusinessQueueSize,
            int maxSampledBusinessQueueSize,
            int sampledActiveBusinessThreads,
            int sampledActiveRooms,
            int sampledOnlineConnections,
            long lastSampledEpochMillis
    ) {
    }
}
