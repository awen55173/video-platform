package com.mos.danmaku.consumer;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mos.common.BusinessException;
import com.mos.common.ErrorCode;
import com.mos.common.ThrowUtils;
import com.mos.danmaku.model.event.DanmakuEvent;
import com.mos.danmaku.service.BulletIngestionService;
import com.mos.danmaku.service.BulletIngestionService.BatchPersistResult;
import lombok.extern.slf4j.Slf4j;
import org.apache.rocketmq.spring.annotation.RocketMQMessageListener;
import org.apache.rocketmq.spring.core.RocketMQListener;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 弹幕 RocketMQ 消费者（单条消费基线实现，后续步骤将扩展为批量消费与毒丸隔离）
 */
@Slf4j
@Component
@ConditionalOnProperty(prefix = "mos.danmaku.mq", name = "enabled", havingValue = "true", matchIfMissing = true)
@RocketMQMessageListener(
        topic = "${mos.danmaku.mq.topic}",
        consumerGroup = "${mos.danmaku.mq.consumer-group}"
)
public class DanmakuConsumer implements RocketMQListener<String> {

    private final ObjectMapper objectMapper;
    private final BulletIngestionService bulletIngestionService;

    public DanmakuConsumer(ObjectMapper objectMapper, BulletIngestionService bulletIngestionService) {
        this.objectMapper = objectMapper;
        this.bulletIngestionService = bulletIngestionService;
    }

    @Override
    public void onMessage(String message) {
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

        BatchPersistResult result = bulletIngestionService.persistBatch(List.of(event));
        log.debug("Consumed danmaku message: bulletId={}, videoId={}, inserted={}, skippedExisting={}, skippedTombstone={}",
                event.bulletId(),
                event.videoId(),
                result.insertedCount(),
                result.skippedExistingInDb(),
                result.skippedTombstone());
    }
}
