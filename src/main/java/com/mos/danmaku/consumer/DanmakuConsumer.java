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
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * 弹幕 RocketMQ 并发批量消费者：批量落库失败时逐条独立事务重试，仍失败的毒丸通过 sendMessageBack 延迟重试隔离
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
    private final DanmakuConsumerMetrics metrics;

    private volatile DefaultMQPushConsumer pushConsumer;

    public DanmakuConsumer(
            ObjectMapper objectMapper,
            BulletIngestionService bulletIngestionService,
            RocketMqDanmakuConfig config) {
        this(objectMapper, bulletIngestionService, config, new DanmakuConsumerMetrics());
    }

    @Autowired
    public DanmakuConsumer(
            ObjectMapper objectMapper,
            BulletIngestionService bulletIngestionService,
            RocketMqDanmakuConfig config,
            ObjectProvider<DanmakuConsumerMetrics> metricsProvider) {
        this(
                objectMapper,
                bulletIngestionService,
                config,
                metricsProvider != null
                        ? metricsProvider.getIfAvailable(DanmakuConsumerMetrics::new)
                        : new DanmakuConsumerMetrics()
        );
    }

    public DanmakuConsumer(
            ObjectMapper objectMapper,
            BulletIngestionService bulletIngestionService,
            RocketMqDanmakuConfig config,
            DanmakuConsumerMetrics metrics) {
        this.objectMapper = objectMapper;
        this.bulletIngestionService = bulletIngestionService;
        this.config = config;
        this.metrics = metrics == null ? new DanmakuConsumerMetrics() : metrics;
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

        if (msgs.size() == 1) {
            MessageExt single = msgs.get(0);
            long startNanos = System.nanoTime();
            try {
                DanmakuEvent event = decodeMessage(single);
                BatchPersistResult result = bulletIngestionService.persistBatch(List.of(event));
                metrics.recordBatchSuccess(System.nanoTime() - startNanos, result);
                return ConsumeConcurrentlyStatus.CONSUME_SUCCESS;
            } catch (RuntimeException ex) {
                metrics.recordBatchFailure(System.nanoTime() - startNanos);
                log.error("Failed to consume single danmaku message: msgId={}, reconsumeTimes={}",
                        msgIdOf(single), reconsumeTimesOf(single), ex);
                return ConsumeConcurrentlyStatus.RECONSUME_LATER;
            }
        }

        int total = msgs.size();
        for (int start = 0; start < total; start += BulletIngestionService.MAX_BATCH_SIZE) {
            int end = Math.min(start + BulletIngestionService.MAX_BATCH_SIZE, total);
            List<MessageExt> slice = msgs.subList(start, end);
            long startNanos = System.nanoTime();
            try {
                List<DanmakuEvent> events = decodeSlice(slice);
                BatchPersistResult result = bulletIngestionService.persistBatch(events);
                metrics.recordBatchSuccess(System.nanoTime() - startNanos, result);
                log.debug("Consumed danmaku batch: size={}, inserted={}, dupInBatch={}, existing={}, tombstone={}",
                        slice.size(),
                        result.insertedCount(),
                        result.skippedDuplicateInBatch(),
                        result.skippedExistingInDb(),
                        result.skippedTombstone());
            } catch (RuntimeException ex) {
                metrics.recordBatchFailure(System.nanoTime() - startNanos);
                log.warn("Danmaku batch slice failed (size={}), isolating poison pills: message={}",
                        slice.size(), ex.getMessage());
                if (!isolateAndRetrySlice(slice, context)) {
                    return ConsumeConcurrentlyStatus.RECONSUME_LATER;
                }
            }
        }
        return ConsumeConcurrentlyStatus.CONSUME_SUCCESS;
    }

    private boolean isolateAndRetrySlice(List<MessageExt> slice, ConsumeConcurrentlyContext context) {
        int succeededCount = 0;
        List<MessageExt> failedMessages = new ArrayList<>();

        for (MessageExt msg : slice) {
            try {
                DanmakuEvent event = decodeMessage(msg);
                bulletIngestionService.persistSingleInNewTransaction(event);
                succeededCount++;
            } catch (RuntimeException ex) {
                metrics.recordPoisonPillIsolated();
                log.error("Isolated poison-pill danmaku message: msgId={}, reconsumeTimes={}, reason={}",
                        msgIdOf(msg), reconsumeTimesOf(msg), ex.getMessage());
                failedMessages.add(msg);
            }
        }

        if (failedMessages.isEmpty()) {
            return true;
        }

        DefaultMQPushConsumer consumer = this.pushConsumer;
        if (consumer == null) {
            log.error("PushConsumer is not initialized, cannot sendMessageBack for {} failed messages",
                    failedMessages.size());
            return false;
        }

        int delayLevel = context != null ? context.getDelayLevelWhenNextConsume() : 0;
        String brokerName = (context != null && context.getMessageQueue() != null)
                ? context.getMessageQueue().getBrokerName()
                : null;

        for (MessageExt failedMsg : failedMessages) {
            try {
                if (brokerName != null && !brokerName.isBlank()) {
                    consumer.sendMessageBack(failedMsg, delayLevel, brokerName);
                } else {
                    consumer.sendMessageBack(failedMsg, delayLevel);
                }
                metrics.recordMessageRedelivered();
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                log.error("Interrupted while calling sendMessageBack: msgId={}, reconsumeTimes={}, delayLevel={}, brokerName={}",
                        msgIdOf(failedMsg), reconsumeTimesOf(failedMsg), delayLevel, brokerName, ex);
                return false;
            } catch (Exception ex) {
                log.error("Failed to sendMessageBack poison-pill message: msgId={}, reconsumeTimes={}, delayLevel={}, brokerName={}",
                        msgIdOf(failedMsg), reconsumeTimesOf(failedMsg), delayLevel, brokerName, ex);
                return false;
            }
        }

        log.warn("Poison-pill isolation complete: sliceSize={}, succeeded={}, sentBack={}, delayLevel={}",
                slice.size(), succeededCount, failedMessages.size(), delayLevel);
        return true;
    }

    private List<DanmakuEvent> decodeSlice(List<MessageExt> slice) {
        List<DanmakuEvent> events = new ArrayList<>(slice.size());
        for (MessageExt msg : slice) {
            events.add(decodeMessage(msg));
        }
        return events;
    }

    private DanmakuEvent decodeMessage(MessageExt msg) {
        if (msg == null || msg.getBody() == null) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "弹幕消息体为空");
        }
        String body = new String(msg.getBody(), StandardCharsets.UTF_8);
        return parseEvent(body);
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

    private String msgIdOf(MessageExt msg) {
        return msg == null ? "null" : msg.getMsgId();
    }

    private int reconsumeTimesOf(MessageExt msg) {
        return msg == null ? 0 : msg.getReconsumeTimes();
    }
}
