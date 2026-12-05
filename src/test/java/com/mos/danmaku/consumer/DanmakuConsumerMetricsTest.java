package com.mos.danmaku.consumer;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import com.mos.common.BusinessException;
import com.mos.common.ErrorCode;
import com.mos.config.RocketMqDanmakuConfig;
import com.mos.danmaku.model.event.DanmakuEvent;
import com.mos.danmaku.service.BulletIngestionService;
import com.mos.danmaku.service.BulletIngestionService.BatchPersistResult;
import com.mos.testsupport.UnitTest;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.apache.rocketmq.client.consumer.DefaultMQPushConsumer;
import org.apache.rocketmq.client.consumer.listener.ConsumeConcurrentlyContext;
import org.apache.rocketmq.client.consumer.listener.ConsumeConcurrentlyStatus;
import org.apache.rocketmq.common.message.MessageExt;
import org.apache.rocketmq.common.message.MessageQueue;
import org.junit.jupiter.api.Test;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@UnitTest
class DanmakuConsumerMetricsTest {

    private final ObjectMapper objectMapper = new Jackson2ObjectMapperBuilder()
            .serializerByType(Long.class, ToStringSerializer.instance)
            .serializerByType(Long.TYPE, ToStringSerializer.instance)
            .findModulesViaServiceLoader(true)
            .build()
            .findAndRegisterModules();

    @Test
    void recordsBatchDurationInsertedSkippedAndPoisonPillIsolationMetrics() throws Exception {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        DanmakuConsumerMetrics consumerMetrics = new DanmakuConsumerMetrics(registry);
        BulletIngestionService ingestionService = mock(BulletIngestionService.class);

        when(ingestionService.persistBatch(anyList()))
                .thenReturn(new BatchPersistResult(4, 2, 1, 1, 0))
                .thenThrow(new BusinessException(ErrorCode.CONFLICT_ERROR, "batch conflict"));
        when(ingestionService.persistSingleInNewTransaction(any(DanmakuEvent.class)))
                .thenReturn(new BatchPersistResult(1, 1, 0, 0, 0))
                .thenThrow(new BusinessException(ErrorCode.CONFLICT_ERROR, "poison pill"));

        RocketMqDanmakuConfig cfg = new RocketMqDanmakuConfig();
        cfg.setTopic("mos-danmaku");
        cfg.setConsumerGroup("mos-danmaku-consumer");
        cfg.setSendTimeoutMs(3000L);
        cfg.setConsumeBatchSize(50);
        cfg.setConsumeThreads(4);
        cfg.setPullIntervalMs(200L);

        DanmakuConsumer consumer = new DanmakuConsumer(objectMapper, ingestionService, cfg, consumerMetrics);
        DefaultMQPushConsumer pushConsumer = mock(DefaultMQPushConsumer.class);
        consumer.prepareStart(pushConsumer);

        ConsumeConcurrentlyContext context = mock(ConsumeConcurrentlyContext.class);
        when(context.getDelayLevelWhenNextConsume()).thenReturn(2);
        when(context.getMessageQueue()).thenReturn(new MessageQueue("mos-danmaku", "broker-a", 0));

        Instant now = Instant.parse("2026-12-05T08:00:00Z");
        MessageExt ok1 = jsonMessage("m-1", new DanmakuEvent(1L, 100L, 10L, "hi", "#FFFFFF", 1.0, now));
        MessageExt ok2 = jsonMessage("m-2", new DanmakuEvent(2L, 100L, 11L, "yo", "#FFFFFF", 2.0, now));

        assertEquals(ConsumeConcurrentlyStatus.CONSUME_SUCCESS, consumer.consumeBatch(List.of(ok1, ok2), context));

        MessageExt goodInMixed = jsonMessage("m-3", new DanmakuEvent(3L, 100L, 10L, "good", "#FFFFFF", 3.0, now));
        MessageExt poison = jsonMessage("m-4", new DanmakuEvent(4L, 100L, 12L, "bad", "#FFFFFF", 4.0, now));
        assertEquals(ConsumeConcurrentlyStatus.CONSUME_SUCCESS, consumer.consumeBatch(List.of(goodInMixed, poison), context));

        assertEquals(2L, registry.get("mos.danmaku.consumer.batch.duration").timer().count());
        assertEquals(1.0, registry.get("mos.danmaku.consumer.batches.success").functionCounter().count(), 0.001);
        assertEquals(1.0, registry.get("mos.danmaku.consumer.batches.failed").functionCounter().count(), 0.001);
        assertEquals(2.0, registry.get("mos.danmaku.consumer.messages.inserted").functionCounter().count(), 0.001);
        assertEquals(2.0, registry.get("mos.danmaku.consumer.messages.skipped").functionCounter().count(), 0.001);
        assertEquals(1.0, registry.get("mos.danmaku.consumer.poison_pills.isolated").functionCounter().count(), 0.001);
        assertEquals(1.0, registry.get("mos.danmaku.consumer.messages.redelivered").functionCounter().count(), 0.001);
    }

    private MessageExt jsonMessage(String msgId, DanmakuEvent event) throws Exception {
        MessageExt ext = new MessageExt();
        ext.setMsgId(msgId);
        ext.setBody(objectMapper.writeValueAsString(event).getBytes(StandardCharsets.UTF_8));
        return ext;
    }
}
