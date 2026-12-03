package com.mos.danmaku.service.impl;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mos.common.BusinessException;
import com.mos.common.ErrorCode;
import com.mos.common.ThrowUtils;
import com.mos.config.RocketMqDanmakuConfig;
import com.mos.danmaku.model.event.DanmakuEvent;
import com.mos.danmaku.service.DanmakuPublisher;
import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.apache.rocketmq.client.producer.SendResult;
import org.apache.rocketmq.client.producer.SendStatus;
import org.apache.rocketmq.spring.core.RocketMQTemplate;
import org.apache.rocketmq.spring.support.RocketMQHeaders;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.messaging.Message;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.stereotype.Service;

/**
 * 基于 RocketMQ 的弹幕事件发布实现（同步发送，失败直接上抛由网关拒绝广播）
 */
@Slf4j
@Service
@ConditionalOnProperty(prefix = "mos.danmaku.mq", name = "enabled", havingValue = "true", matchIfMissing = true)
public class RocketMqDanmakuPublisher implements DanmakuPublisher {

    private final RocketMQTemplate rocketMQTemplate;
    private final ObjectMapper objectMapper;
    private final RocketMqDanmakuConfig config;

    public RocketMqDanmakuPublisher(
            RocketMQTemplate rocketMQTemplate,
            ObjectMapper objectMapper,
            RocketMqDanmakuConfig config) {
        this.rocketMQTemplate = rocketMQTemplate;
        this.objectMapper = objectMapper;
        this.config = config;
    }

    @PostConstruct
    public void init() {
        config.validateProperties();
    }

    @Override
    public void publish(DanmakuEvent event) {
        ThrowUtils.throwIf(event == null, ErrorCode.PARAMS_ERROR, "弹幕事件不能为空");
        config.validateProperties();

        final String payload;
        try {
            payload = objectMapper.writeValueAsString(event);
        } catch (JsonProcessingException ex) {
            throw new BusinessException(ErrorCode.SYSTEM_ERROR, "弹幕事件序列化失败");
        }

        String topic = config.getTopic().trim();
        Message<String> message = MessageBuilder.withPayload(payload)
                .setHeader(RocketMQHeaders.KEYS, String.valueOf(event.bulletId()))
                .build();

        SendResult result = rocketMQTemplate.syncSend(topic, message, config.getSendTimeoutMs());
        if (result == null || result.getSendStatus() != SendStatus.SEND_OK) {
            String status = result == null ? "null" : String.valueOf(result.getSendStatus());
            throw new BusinessException(ErrorCode.SYSTEM_ERROR, "弹幕投递 RocketMQ 失败: status=" + status);
        }

        log.debug("Published danmaku to RocketMQ: topic={}, msgId={}, bulletId={}, videoId={}",
                topic, result.getMsgId(), event.bulletId(), event.videoId());
    }
}
