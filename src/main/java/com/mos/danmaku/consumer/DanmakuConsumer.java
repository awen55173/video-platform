package com.mos.danmaku.consumer;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mos.common.BusinessException;
import com.mos.common.ErrorCode;
import com.mos.common.ThrowUtils;
import com.mos.config.RocketMqDanmakuConfig;
import com.mos.danmaku.model.event.DanmakuEvent;
import com.mos.danmaku.service.BulletIngestionService;
import com.mos.danmaku.service.BulletIngestionService.BatchPersistResult;
import lombok.extern.slf4j.Slf4j;
import org.apache.rocketmq.client.consumer.DefaultMQPushConsumer;
import org.apache.rocketmq.client.consumer.listener.ConsumeConcurrentlyContext;
import org.apache.rocketmq.client.consumer.listener.ConsumeConcurrentlyStatus;
import org.apache.rocketmq.client.consumer.listener.MessageListenerConcurrently;
import org.apache.rocketmq.common.message.MessageExt;
import org.apache.rocketmq.spring.annotation.RocketMQMessageListener;
import org.apache.rocketmq.spring.core.RocketMQListener;
import org.apache.rocketmq.spring.core.RocketMQPushConsumerLifecycleListener;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * 弹幕 RocketMQ 并发批量消费者：通过 prepareStart 定制批大小、固定消费线程数与拉取间隔
 */
@Slf4j
@Component
@ConditionalOnProperty(prefix = "mos.danmaku.mq", name = "enabled", havingValue = "true", matchIfMissing = true)
@RocketMQMessageListener(
        topic = "${mos.danmaku.mq.topic}",
        consumerGroup = "${mos.danmaku.mq.consumer-group}"
)
public class DanmakuConsumer implements RocketMQListener<String>, RocketMQPushConsumerLifecycleListener {

    private final ObjectMapper objectMapper;
    private final BulletIngestionService bulletIngestionService;
    private final RocketMqDanmakuConfig config;

    @SuppressWarnings("unused")
    private volatile DefaultMQPushConsumer pushConsumer;

    public DanmakuConsumer(
            ObjectMapper objectMapper,
            BulletIngestionService bulletIngestionService,
            RocketMqDanmakuConfig config) {
        this.objectMapper = objectMapper;
        this.bulletIngestionService = bulletIngestionService;
        this.config = config;
    }

    @Override
    public void prepareStart(DefaultMQPushConsumer consumer) {
        config.validateProperties();
        this.pushConsumer = consumer;

        int batchSize = config.getConsumeBatchSize();
        int threads = config.getConsumeThreads();
        long pullIntervalMs = config.getPullIntervalMs();

        consumer.setConsumeMessageBatchMaxSize(batchSize);
        consumer.setPullBatchSize(batchSize);
        consumer.setConsumeThreadMin(threads);
        consumer.setConsumeThreadMax(threads);
        consumer.setPullInterval(pullIntervalMs);
        consumer.registerMessageListener((MessageListenerConcurrently) this::consumeBatch);

        log.info("Configured RocketMQ batch DanmakuConsumer: topic={}, group={}, batchSize={}, threads={}, pullIntervalMs={}",
                config.getTopic(), config.getConsumerGroup(), batchSize, threads, pullIntervalMs);
    }

    @Override
    public void onMessage(String message) {
        DanmakuEvent event = parseEvent(message);
        BatchPersistResult result = bulletIngestionService.persistBatch(List.of(event));
        log.debug("Consumed single danmaku message: bulletId={}, videoId={}, inserted={}, skippedExisting={}, skippedTombstone={}",
                event.bulletId(),
                event.videoId(),
                result.insertedCount(),
                result.skippedExistingInDb(),
                result.skippedTombstone());
    }

    ConsumeConcurrentlyStatus consumeBatch(List<MessageExt> msgs, ConsumeConcurrentlyContext context) {
        if (msgs == null || msgs.isEmpty()) {
            return ConsumeConcurrentlyStatus.CONSUME_SUCCESS;
        }

        int total = msgs.size();
        for (int start = 0; start < total; start += BulletIngestionService.MAX_BATCH_SIZE) {
            int end = Math.min(start + BulletIngestionService.MAX_BATCH_SIZE, total);
            List<MessageExt> slice = msgs.subList(start, end);
            try {
                List<DanmakuEvent> events = decodeSlice(slice);
                BatchPersistResult result = bulletIngestionService.persistBatch(events);
                log.debug("Consumed danmaku batch: size={}, inserted={}, dupInBatch={}, existing={}, tombstone={}",
                        slice.size(),
                        result.insertedCount(),
                        result.skippedDuplicateInBatch(),
                        result.skippedExistingInDb(),
                        result.skippedTombstone());
            } catch (RuntimeException ex) {
                log.error("Failed to persist danmaku batch slice (size={}), requesting RECONSUME_LATER",
                        slice.size(), ex);
                return ConsumeConcurrentlyStatus.RECONSUME_LATER;
            }
        }
        return ConsumeConcurrentlyStatus.CONSUME_SUCCESS;
    }

    private List<DanmakuEvent> decodeSlice(List<MessageExt> slice) {
        List<DanmakuEvent> events = new ArrayList<>(slice.size());
        for (MessageExt msg : slice) {
            if (msg == null || msg.getBody() == null) {
                throw new BusinessException(ErrorCode.PARAMS_ERROR, "弹幕消息体为空");
            }
            String body = new String(msg.getBody(), StandardCharsets.UTF_8);
            events.add(parseEvent(body));
        }
        return events;
    }

    private DanmakuEvent parseEvent(String message) {
        ThrowUtils.throwIf(message == null || message.isBlank(),
                ErrorCode.PARAMS_ERROR, "弹幕消息体不能为空");

        final DanmakuEvent event;
        try {
            event = objectMapper.readValue(message, DanmakuEvent.class);
        } catch (JsonProcessingException ex) {
            log.error("Failed to deserialize danmaku message payload", ex);
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "弹幕消息反序列化失败");
        }
        ThrowUtils.throwIf(event == null, ErrorCode.PARAMS_ERROR, "弹幕事件不能为空");
        return event;
    }
}
