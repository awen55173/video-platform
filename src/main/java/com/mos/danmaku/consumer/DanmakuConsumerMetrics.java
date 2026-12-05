package com.mos.danmaku.consumer;

import com.mos.danmaku.service.BulletIngestionService.BatchPersistResult;
import io.micrometer.core.instrument.FunctionCounter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.LongAdder;

/**
 * 弹幕 RocketMQ 消费者指标收集器（批处理耗时、成功/失败批次数、入库/幂等跳过/重投/毒丸计数）
 */
@Component
public class DanmakuConsumerMetrics {

    private final LongAdder batchesSuccess = new LongAdder();
    private final LongAdder batchesFailed = new LongAdder();
    private final LongAdder messagesInserted = new LongAdder();
    private final LongAdder messagesSkipped = new LongAdder();
    private final LongAdder messagesRedelivered = new LongAdder();
    private final LongAdder poisonPillsIsolated = new LongAdder();
    private final LongAdder batchCount = new LongAdder();
    private final LongAdder batchTotalNanos = new LongAdder();
    private final AtomicLong batchMaxNanos = new AtomicLong(0);

    private final Timer batchDurationTimer;

    public DanmakuConsumerMetrics() {
        this((MeterRegistry) null);
    }

    @Autowired
    public DanmakuConsumerMetrics(ObjectProvider<MeterRegistry> meterRegistryProvider) {
        this(meterRegistryProvider != null ? meterRegistryProvider.getIfAvailable() : null);
    }

    public DanmakuConsumerMetrics(MeterRegistry meterRegistry) {
        if (meterRegistry != null) {
            this.batchDurationTimer = Timer.builder("mos.danmaku.consumer.batch.duration")
                    .description("Danmaku consumer batch persistence duration")
                    .publishPercentileHistogram()
                    .register(meterRegistry);
            registerCounter(meterRegistry, "mos.danmaku.consumer.batches.success", "Successful danmaku consume batches", batchesSuccess);
            registerCounter(meterRegistry, "mos.danmaku.consumer.batches.failed", "Failed danmaku consume batches", batchesFailed);
            registerCounter(meterRegistry, "mos.danmaku.consumer.messages.inserted", "Danmaku messages inserted into database", messagesInserted);
            registerCounter(meterRegistry, "mos.danmaku.consumer.messages.skipped", "Danmaku messages skipped due to idempotency or tombstone", messagesSkipped);
            registerCounter(meterRegistry, "mos.danmaku.consumer.messages.redelivered", "Danmaku poison-pill messages sent back for delayed redelivery", messagesRedelivered);
            registerCounter(meterRegistry, "mos.danmaku.consumer.poison_pills.isolated", "Poison-pill danmaku messages isolated during batch fallback", poisonPillsIsolated);
        } else {
            this.batchDurationTimer = null;
        }
    }

    private static void registerCounter(MeterRegistry registry, String name, String description, LongAdder adder) {
        FunctionCounter.builder(name, adder, LongAdder::sum)
                .description(description)
                .register(registry);
    }

    public void recordBatchSuccess(long durationNanos, BatchPersistResult result) {
        recordDuration(durationNanos);
        batchesSuccess.increment();
        if (result != null) {
            if (result.insertedCount() > 0) {
                messagesInserted.add(result.insertedCount());
            }
            long skipped = (long) Math.max(0, result.skippedDuplicateInBatch())
                    + Math.max(0, result.skippedExistingInDb())
                    + Math.max(0, result.skippedTombstone());
            if (skipped > 0) {
                messagesSkipped.add(skipped);
            }
        }
    }

    public void recordBatchFailure(long durationNanos) {
        recordDuration(durationNanos);
        batchesFailed.increment();
    }

    public void recordPoisonPillIsolated() {
        poisonPillsIsolated.increment();
    }

    public void recordMessageRedelivered() {
        messagesRedelivered.increment();
    }

    public Snapshot snapshot() {
        return new Snapshot(
                batchesSuccess.sum(),
                batchesFailed.sum(),
                messagesInserted.sum(),
                messagesSkipped.sum(),
                messagesRedelivered.sum(),
                poisonPillsIsolated.sum(),
                batchCount.sum(),
                batchTotalNanos.sum(),
                batchMaxNanos.get()
        );
    }

    private void recordDuration(long durationNanos) {
        long clampedNanos = Math.max(0L, durationNanos);
        batchCount.increment();
        batchTotalNanos.add(clampedNanos);
        batchMaxNanos.accumulateAndGet(clampedNanos, Math::max);
        if (batchDurationTimer != null) {
            batchDurationTimer.record(clampedNanos, TimeUnit.NANOSECONDS);
        }
    }

    public record Snapshot(
            long batchesSuccess,
            long batchesFailed,
            long messagesInserted,
            long messagesSkipped,
            long messagesRedelivered,
            long poisonPillsIsolated,
            long batchCount,
            long batchTotalNanos,
            long batchMaxNanos
    ) {
    }
}
