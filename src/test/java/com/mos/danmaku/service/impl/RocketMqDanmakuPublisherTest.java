package com.mos.danmaku.service.impl;

import com.mos.testsupport.SliceTest;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mos.common.BusinessException;
import com.mos.common.ErrorCode;
import com.mos.config.DanmakuConfig;
import com.mos.config.RocketMqDanmakuConfig;
import com.mos.danmaku.model.event.DanmakuEvent;
import com.mos.danmaku.service.DanmakuPublisher;
import org.apache.rocketmq.client.producer.SendResult;
import org.apache.rocketmq.client.producer.SendStatus;
import org.apache.rocketmq.spring.core.RocketMQTemplate;
import org.apache.rocketmq.spring.support.RocketMQHeaders;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.messaging.Message;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@SliceTest
class RocketMqDanmakuPublisherTest {

    private final ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withBean(ObjectMapper.class, () -> new ObjectMapper().findAndRegisterModules())
            .withBean(RocketMQTemplate.class, () -> Mockito.mock(RocketMQTemplate.class))
            .withUserConfiguration(
                    RocketMqDanmakuConfig.class,
                    RocketMqDanmakuPublisher.class,
                    DanmakuConfig.class)
            .withPropertyValues(
                    "mos.danmaku.mq.topic=mos-danmaku",
                    "mos.danmaku.mq.consumer-group=mos-danmaku-consumer",
                    "mos.danmaku.mq.send-timeout-ms=3000",
                    "mos.danmaku.mq.consume-batch-size=50",
                    "mos.danmaku.mq.consume-threads=4",
                    "mos.danmaku.mq.pull-interval-ms=200"
            );

    @Test
    @SuppressWarnings("unchecked")
    void publishesSerializedDanmakuEventSynchronouslyWithBulletKey() throws Exception {
        RocketMQTemplate template = mock(RocketMQTemplate.class);
        SendResult okResult = new SendResult();
        okResult.setSendStatus(SendStatus.SEND_OK);
        okResult.setMsgId("rmq-msg-1");
        when(template.syncSend(anyString(), any(Message.class), anyLong())).thenReturn(okResult);

        RocketMqDanmakuConfig cfg = validConfig();
        RocketMqDanmakuPublisher publisher = new RocketMqDanmakuPublisher(template, objectMapper, cfg);
        publisher.init();

        Instant createdAt = Instant.parse("2026-12-03T06:20:00.123Z");
        DanmakuEvent event = new DanmakuEvent(
                121850001001L,
                200001L,
                1001L,
                "前方高能",
                "#A1B2C3",
                12.5,
                createdAt
        );
        publisher.publish(event);

        ArgumentCaptor<Message<String>> messageCaptor = ArgumentCaptor.forClass(Message.class);
        verify(template, times(1)).syncSend(eq("mos-danmaku"), messageCaptor.capture(), eq(3000L));
        Message<String> captured = messageCaptor.getValue();
        assertEquals("121850001001", captured.getHeaders().get(RocketMQHeaders.KEYS));

        DanmakuEvent deserialized = objectMapper.readValue(captured.getPayload(), DanmakuEvent.class);
        assertEquals(event, deserialized);
    }

    @Test
    void throwsWhenBrokerReturnsNonOkStatusOrNullOrPropagatesException() {
        RocketMQTemplate template = mock(RocketMQTemplate.class);
        RocketMqDanmakuPublisher publisher = new RocketMqDanmakuPublisher(template, objectMapper, validConfig());
        DanmakuEvent event = new DanmakuEvent(
                121850001002L, 200001L, 1001L, "test", "#FFFFFF", 1.0, Instant.now());

        SendResult timeoutResult = new SendResult();
        timeoutResult.setSendStatus(SendStatus.FLUSH_DISK_TIMEOUT);
        when(template.syncSend(anyString(), any(Message.class), anyLong())).thenReturn(timeoutResult);
        BusinessException statusEx = assertThrows(BusinessException.class, () -> publisher.publish(event));
        assertEquals(ErrorCode.SYSTEM_ERROR.getCode(), statusEx.getCode());

        when(template.syncSend(anyString(), any(Message.class), anyLong())).thenReturn(null);
        BusinessException nullEx = assertThrows(BusinessException.class, () -> publisher.publish(event));
        assertEquals(ErrorCode.SYSTEM_ERROR.getCode(), nullEx.getCode());

        when(template.syncSend(anyString(), any(Message.class), anyLong()))
                .thenThrow(new IllegalStateException("broker unreachable"));
        assertThrows(IllegalStateException.class, () -> publisher.publish(event));

        BusinessException nullEventEx = assertThrows(BusinessException.class, () -> publisher.publish(null));
        assertEquals(ErrorCode.PARAMS_ERROR.getCode(), nullEventEx.getCode());
    }

    @Test
    void switchesPublisherBeanAccordingToMqEnabledProperty() {
        contextRunner
                .withPropertyValues("mos.danmaku.mq.enabled=true")
                .run(context -> {
                    DanmakuPublisher publisher = context.getBean(DanmakuPublisher.class);
                    assertInstanceOf(RocketMqDanmakuPublisher.class, publisher);
                });

        contextRunner
                .withPropertyValues("mos.danmaku.mq.enabled=false")
                .run(context -> {
                    DanmakuPublisher publisher = context.getBean(DanmakuPublisher.class);
                    assertInstanceOf(LoggingDanmakuPublisher.class, publisher);
                });
    }

    @Test
    void rejectsInvalidRocketMqProperties() {
        RocketMqDanmakuConfig badTopic = validConfig();
        badTopic.setTopic(" ");
        assertParamsError(badTopic::validateProperties);

        RocketMqDanmakuConfig badGroup = validConfig();
        badGroup.setConsumerGroup("");
        assertParamsError(badGroup::validateProperties);

        RocketMqDanmakuConfig badTimeout = validConfig();
        badTimeout.setSendTimeoutMs(50L);
        assertParamsError(badTimeout::validateProperties);

        RocketMqDanmakuConfig badBatchZero = validConfig();
        badBatchZero.setConsumeBatchSize(0);
        assertParamsError(badBatchZero::validateProperties);

        RocketMqDanmakuConfig badBatchOver = validConfig();
        badBatchOver.setConsumeBatchSize(51);
        assertParamsError(badBatchOver::validateProperties);

        RocketMqDanmakuConfig badThreads = validConfig();
        badThreads.setConsumeThreads(0);
        assertParamsError(badThreads::validateProperties);

        RocketMqDanmakuConfig badPullInterval = validConfig();
        badPullInterval.setPullIntervalMs(-1L);
        assertParamsError(badPullInterval::validateProperties);
    }

    private RocketMqDanmakuConfig validConfig() {
        RocketMqDanmakuConfig cfg = new RocketMqDanmakuConfig();
        cfg.setTopic("mos-danmaku");
        cfg.setConsumerGroup("mos-danmaku-consumer");
        cfg.setSendTimeoutMs(3000L);
        cfg.setConsumeBatchSize(50);
        cfg.setConsumeThreads(4);
        cfg.setPullIntervalMs(200L);
        return cfg;
    }

    private void assertParamsError(Runnable action) {
        BusinessException ex = assertThrows(BusinessException.class, action::run);
        assertEquals(ErrorCode.PARAMS_ERROR.getCode(), ex.getCode());
    }
}
