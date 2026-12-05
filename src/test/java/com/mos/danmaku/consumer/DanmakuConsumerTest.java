package com.mos.danmaku.consumer;

import com.mos.testsupport.SliceTest;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import com.mos.common.BusinessException;
import com.mos.common.ErrorCode;
import com.mos.config.RocketMqDanmakuConfig;
import com.mos.danmaku.model.event.DanmakuEvent;
import com.mos.danmaku.service.BulletIngestionService;
import com.mos.danmaku.service.BulletIngestionService.BatchPersistResult;
import com.mos.danmaku.service.impl.BulletIngestionServiceImpl;
import org.apache.rocketmq.client.consumer.DefaultMQPushConsumer;
import org.apache.rocketmq.client.consumer.listener.ConsumeConcurrentlyContext;
import org.apache.rocketmq.client.consumer.listener.ConsumeConcurrentlyStatus;
import org.apache.rocketmq.client.consumer.listener.MessageListenerConcurrently;
import org.apache.rocketmq.common.message.MessageExt;
import org.apache.rocketmq.common.message.MessageQueue;
import org.apache.rocketmq.remoting.exception.RemotingException;
import org.apache.rocketmq.spring.annotation.RocketMQMessageListener;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@SliceTest
class DanmakuConsumerTest {

    private final ObjectMapper objectMapper = new Jackson2ObjectMapperBuilder()
            .serializerByType(Long.class, ToStringSerializer.instance)
            .serializerByType(Long.TYPE, ToStringSerializer.instance)
            .findModulesViaServiceLoader(true)
            .build()
            .findAndRegisterModules();

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withBean(ObjectMapper.class, () -> objectMapper)
            .withBean(BulletIngestionService.class, () -> Mockito.mock(BulletIngestionService.class))
            .withUserConfiguration(RocketMqDanmakuConfig.class, DanmakuConsumer.class)
            .withPropertyValues(
                    "mos.danmaku.mq.topic=mos-danmaku",
                    "mos.danmaku.mq.consumer-group=mos-danmaku-consumer",
                    "mos.danmaku.mq.send-timeout-ms=3000",
                    "mos.danmaku.mq.consume-batch-size=50",
                    "mos.danmaku.mq.consume-threads=4",
                    "mos.danmaku.mq.pull-interval-ms=200"
            );

    @Test
    void configuresPushConsumerBatchParametersAndRegistersConcurrentListener() throws Exception {
        BulletIngestionService ingestionService = mock(BulletIngestionService.class);
        when(ingestionService.persistBatch(anyList()))
                .thenAnswer(inv -> {
                    List<?> list = inv.getArgument(0);
                    return new BatchPersistResult(list.size(), list.size(), 0, 0, 0);
                });

        DanmakuConsumer consumer = new DanmakuConsumer(objectMapper, ingestionService, validConfig());
        DefaultMQPushConsumer pushConsumer = mock(DefaultMQPushConsumer.class);

        consumer.prepareStart(pushConsumer);

        verify(pushConsumer).setConsumeMessageBatchMaxSize(50);
        verify(pushConsumer).setPullBatchSize(50);
        verify(pushConsumer).setConsumeThreadMin(4);
        verify(pushConsumer).setConsumeThreadMax(4);
        verify(pushConsumer).setPullInterval(200L);

        ArgumentCaptor<MessageListenerConcurrently> listenerCaptor =
                ArgumentCaptor.forClass(MessageListenerConcurrently.class);
        verify(pushConsumer).registerMessageListener(listenerCaptor.capture());
        MessageListenerConcurrently listener = listenerCaptor.getValue();

        Instant now = Instant.parse("2026-12-03T07:30:00Z");
        List<MessageExt> msgs = List.of(
                messageExt(new DanmakuEvent(1001L, 200001L, 101L, "m1", "#FFFFFF", 1.0, now)),
                messageExt(new DanmakuEvent(1002L, 200001L, 102L, "m2", "#FF0000", 2.0, now)),
                messageExt(new DanmakuEvent(1003L, 200001L, 103L, "m3", "#00FF00", 3.0, now))
        );

        ConsumeConcurrentlyStatus status = listener.consumeMessage(msgs, mock(ConsumeConcurrentlyContext.class));
        assertEquals(ConsumeConcurrentlyStatus.CONSUME_SUCCESS, status);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<DanmakuEvent>> batchCaptor = ArgumentCaptor.forClass(List.class);
        verify(ingestionService, times(1)).persistBatch(batchCaptor.capture());
        assertEquals(3, batchCaptor.getValue().size());
        assertEquals(1001L, batchCaptor.getValue().get(0).bulletId());
        assertEquals(1003L, batchCaptor.getValue().get(2).bulletId());
    }

    @Test
    void handlesEmptyOversizedAndFailingBatchesInConcurrentListener() throws Exception {
        BulletIngestionService ingestionService = mock(BulletIngestionService.class);
        when(ingestionService.persistBatch(anyList()))
                .thenAnswer(inv -> {
                    List<?> list = inv.getArgument(0);
                    return new BatchPersistResult(list.size(), list.size(), 0, 0, 0);
                });

        DanmakuConsumer consumer = new DanmakuConsumer(objectMapper, ingestionService, validConfig());
        ConsumeConcurrentlyContext ctx = mock(ConsumeConcurrentlyContext.class);

        // 空批直接返回成功且不调用入库
        assertEquals(ConsumeConcurrentlyStatus.CONSUME_SUCCESS, consumer.consumeBatch(List.of(), ctx));
        assertEquals(ConsumeConcurrentlyStatus.CONSUME_SUCCESS, consumer.consumeBatch(null, ctx));
        verify(ingestionService, never()).persistBatch(anyList());

        // 超过 50 条的投递会自动拆分为 <=50 的分片（55 -> 50 + 5）
        Instant now = Instant.parse("2026-12-03T07:31:00Z");
        List<MessageExt> oversized = new ArrayList<>();
        for (int i = 1; i <= 55; i++) {
            oversized.add(messageExt(new DanmakuEvent(2000L + i, 200001L, 101L, "m" + i, "#FFFFFF", i, now)));
        }
        assertEquals(ConsumeConcurrentlyStatus.CONSUME_SUCCESS, consumer.consumeBatch(oversized, ctx));
        verify(ingestionService, times(2)).persistBatch(anyList());

        // 单条非法 JSON 消息体 -> 直接返回 RECONSUME_LATER，不触发逐条 sendMessageBack
        MessageExt badJson = new MessageExt();
        badJson.setMsgId("msg-bad-1");
        badJson.setBody("{bad json".getBytes(StandardCharsets.UTF_8));
        assertEquals(ConsumeConcurrentlyStatus.RECONSUME_LATER, consumer.consumeBatch(List.of(badJson), ctx));
        verify(ingestionService, never()).persistSingleInNewTransaction(any());

        // 单条入库异常 -> 直接返回 RECONSUME_LATER，不重复写库
        when(ingestionService.persistBatch(anyList())).thenThrow(new IllegalStateException("db timeout"));
        MessageExt valid = messageExt(new DanmakuEvent(3001L, 200001L, 101L, "valid", "#FFFFFF", 1.0, now));
        assertEquals(ConsumeConcurrentlyStatus.RECONSUME_LATER, consumer.consumeBatch(List.of(valid), ctx));
        verify(ingestionService, never()).persistSingleInNewTransaction(any());
    }

    @Test
    void isolatesMalformedAndFailingMessagesViaSingleTxAndSendMessageBack() throws Exception {
        BulletIngestionService ingestionService = mock(BulletIngestionService.class);
        DanmakuConsumer consumer = new DanmakuConsumer(objectMapper, ingestionService, validConfig());
        DefaultMQPushConsumer pushConsumer = mock(DefaultMQPushConsumer.class);
        consumer.prepareStart(pushConsumer);

        Instant now = Instant.parse("2026-12-03T08:00:00Z");
        DanmakuEvent okEvent1 = new DanmakuEvent(4001L, 200001L, 1001L, "ok-1", "#FFFFFF", 1.0, now);
        DanmakuEvent badVideoEvent = new DanmakuEvent(4002L, 999999L, 1001L, "missing-video", "#FFFFFF", 2.0, now);
        DanmakuEvent okEvent2 = new DanmakuEvent(4003L, 200001L, 1001L, "ok-2", "#FFFFFF", 3.0, now);

        MessageExt msgOk1 = messageExt(okEvent1);
        msgOk1.setMsgId("m-ok-1");
        MessageExt msgMalformed = new MessageExt();
        msgMalformed.setMsgId("m-bad-json");
        msgMalformed.setBody("not-json".getBytes(StandardCharsets.UTF_8));
        MessageExt msgBadVideo = messageExt(badVideoEvent);
        msgBadVideo.setMsgId("m-bad-video");
        MessageExt msgOk2 = messageExt(okEvent2);
        msgOk2.setMsgId("m-ok-2");

        when(ingestionService.persistSingleInNewTransaction(okEvent1))
                .thenReturn(new BatchPersistResult(1, 1, 0, 0, 0));
        when(ingestionService.persistSingleInNewTransaction(okEvent2))
                .thenReturn(new BatchPersistResult(1, 1, 0, 0, 0));
        when(ingestionService.persistSingleInNewTransaction(badVideoEvent))
                .thenThrow(new BusinessException(ErrorCode.NOT_FOUND_ERROR, "视频不存在"));

        // 1) 包含坏 JSON + 坏视频的多条批次：有 brokerName 时调用三参 sendMessageBack
        ConsumeConcurrentlyContext ctxWithQueue = new ConsumeConcurrentlyContext(
                new MessageQueue("mos-danmaku", "broker-a", 0));
        ctxWithQueue.setDelayLevelWhenNextConsume(3);

        ConsumeConcurrentlyStatus status1 = consumer.consumeBatch(
                List.of(msgOk1, msgMalformed, msgOk2), ctxWithQueue);
        assertEquals(ConsumeConcurrentlyStatus.CONSUME_SUCCESS, status1);
        verify(ingestionService, never()).persistBatch(anyList());
        verify(ingestionService).persistSingleInNewTransaction(okEvent1);
        verify(ingestionService).persistSingleInNewTransaction(okEvent2);
        verify(pushConsumer, times(1)).sendMessageBack(msgMalformed, 3, "broker-a");

        // 2) persistBatch 抛异常且无 MessageQueue 时，调用两参 sendMessageBack
        when(ingestionService.persistBatch(anyList()))
                .thenThrow(new BusinessException(ErrorCode.NOT_FOUND_ERROR, "视频不存在"));
        ConsumeConcurrentlyContext ctxNoQueue = mock(ConsumeConcurrentlyContext.class);
        when(ctxNoQueue.getDelayLevelWhenNextConsume()).thenReturn(2);
        when(ctxNoQueue.getMessageQueue()).thenReturn(null);

        ConsumeConcurrentlyStatus status2 = consumer.consumeBatch(
                List.of(msgOk1, msgBadVideo, msgOk2), ctxNoQueue);
        assertEquals(ConsumeConcurrentlyStatus.CONSUME_SUCCESS, status2);
        verify(pushConsumer, times(1)).sendMessageBack(msgBadVideo, 2);

        // 3) sendMessageBack 失败时，必须返回 RECONSUME_LATER 防止丢消息
        doThrow(new RemotingException("broker down"))
                .when(pushConsumer).sendMessageBack(any(MessageExt.class), anyInt(), anyString());
        assertEquals(ConsumeConcurrentlyStatus.RECONSUME_LATER,
                consumer.consumeBatch(List.of(msgOk1, msgMalformed), ctxWithQueue));

        // 4) 未调用 prepareStart（pushConsumer 为空）时，安全退化为 RECONSUME_LATER
        DanmakuConsumer unstarted = new DanmakuConsumer(objectMapper, ingestionService, validConfig());
        assertEquals(ConsumeConcurrentlyStatus.RECONSUME_LATER,
                unstarted.consumeBatch(List.of(msgOk1, msgMalformed), ctxWithQueue));
    }

    @Test
    void supportsSingleOnMessageFallbackAndRejectsMalformedJson() throws Exception {
        BulletIngestionService ingestionService = mock(BulletIngestionService.class);
        when(ingestionService.persistBatch(anyList()))
                .thenReturn(new BatchPersistResult(1, 1, 0, 0, 0));

        DanmakuConsumer consumer = new DanmakuConsumer(objectMapper, ingestionService, validConfig());
        DanmakuEvent event = new DanmakuEvent(
                121860001001L, 200001L, 1001L, "单条兼容测试", "#A1B2C3", 15.25,
                Instant.parse("2026-12-03T07:00:00.250Z"));
        consumer.onMessage(objectMapper.writeValueAsString(event));
        verify(ingestionService, times(1)).persistBatch(List.of(event));

        for (String badMessage : new String[]{null, " ", "null", "{bad json"}) {
            BusinessException ex = assertThrows(BusinessException.class, () -> consumer.onMessage(badMessage));
            assertEquals(ErrorCode.PARAMS_ERROR.getCode(), ex.getCode());
        }
    }

    @Test
    void registersBeanConditionallyAndConfiguresListenerMetadata() {
        RocketMQMessageListener annotation = DanmakuConsumer.class.getAnnotation(RocketMQMessageListener.class);
        assertNotNull(annotation);
        assertEquals("${mos.danmaku.mq.topic}", annotation.topic());
        assertEquals("${mos.danmaku.mq.consumer-group}", annotation.consumerGroup());

        contextRunner
                .withPropertyValues("mos.danmaku.mq.enabled=true")
                .run(context -> assertTrue(context.containsBean("danmakuConsumer")));

        contextRunner
                .withPropertyValues("mos.danmaku.mq.enabled=false")
                .run(context -> assertFalse(context.containsBean("danmakuConsumer")));
    }

    @Test
    void persistsBatchAndHandlesIdempotentReplayThroughRegisteredListenerOnH2() throws Exception {
        SingleConnectionDataSource ds = new SingleConnectionDataSource(
                "jdbc:h2:mem:danmaku_consumer_step4;MODE=MySQL;DB_CLOSE_DELAY=-1", true);
        try {
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            jdbc.execute("CREATE TABLE IF NOT EXISTS `user` (`user_id` BIGINT PRIMARY KEY, `is_delete` TINYINT NOT NULL DEFAULT 0)");
            jdbc.execute("CREATE TABLE IF NOT EXISTS `video` (`video_id` BIGINT PRIMARY KEY, `user_id` BIGINT NOT NULL, `status` TINYINT NOT NULL, `is_delete` TINYINT NOT NULL DEFAULT 0)");
            jdbc.execute("CREATE TABLE IF NOT EXISTS `video_stats` (`video_id` BIGINT PRIMARY KEY, `bullet_count` BIGINT NOT NULL DEFAULT 0, `bullet_revision` BIGINT NOT NULL DEFAULT 0, `is_delete` TINYINT NOT NULL DEFAULT 0)");
            jdbc.execute("CREATE TABLE IF NOT EXISTS `bullet` (`bullet_id` BIGINT PRIMARY KEY, `video_id` BIGINT NOT NULL, `user_id` BIGINT NOT NULL, `content` VARCHAR(512) NOT NULL, `color` VARCHAR(32) NOT NULL, `playback_time` DOUBLE NOT NULL, `like_count` BIGINT NOT NULL DEFAULT 0, `create_time` TIMESTAMP(3) NOT NULL)");
            jdbc.execute("CREATE TABLE IF NOT EXISTS `deleted_bullet` (`bullet_id` BIGINT PRIMARY KEY, `video_id` BIGINT NOT NULL, `user_id` BIGINT NOT NULL, `payload_hash` CHAR(64) NOT NULL, `deleted_at` TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3))");
            jdbc.update("DELETE FROM deleted_bullet");
            jdbc.update("DELETE FROM bullet");
            jdbc.update("DELETE FROM video_stats");
            jdbc.update("DELETE FROM video");
            jdbc.update("DELETE FROM `user`");
            jdbc.update("INSERT INTO `user` VALUES (1001, 0)");
            jdbc.update("INSERT INTO video VALUES (200001, 1001, 2, 0)");
            jdbc.update("INSERT INTO video_stats VALUES (200001, 0, 0, 0)");

            BulletIngestionService ingestionService = new BulletIngestionServiceImpl(jdbc);
            DanmakuConsumer consumer = new DanmakuConsumer(objectMapper, ingestionService, validConfig());
            DefaultMQPushConsumer pushConsumer = mock(DefaultMQPushConsumer.class);
            consumer.prepareStart(pushConsumer);

            ArgumentCaptor<MessageListenerConcurrently> listenerCaptor =
                    ArgumentCaptor.forClass(MessageListenerConcurrently.class);
            verify(pushConsumer).registerMessageListener(listenerCaptor.capture());
            MessageListenerConcurrently listener = listenerCaptor.getValue();

            Instant now = Instant.parse("2026-12-03T07:35:00Z");
            List<MessageExt> batch = List.of(
                    messageExt(new DanmakuEvent(121860002001L, 200001L, 1001L, "批量1", "#FFFFFF", 1.0, now)),
                    messageExt(new DanmakuEvent(121860002002L, 200001L, 1001L, "批量2", "#A1B2C3", 2.0, now))
            );
            ConsumeConcurrentlyContext ctx = mock(ConsumeConcurrentlyContext.class);

            assertEquals(ConsumeConcurrentlyStatus.CONSUME_SUCCESS, listener.consumeMessage(batch, ctx));
            // 重复投递整批 -> 幂等跳过，计数与版本号保持不变
            assertEquals(ConsumeConcurrentlyStatus.CONSUME_SUCCESS, listener.consumeMessage(batch, ctx));

            assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM bullet", Integer.class));
            assertEquals(2L, jdbc.queryForObject("SELECT bullet_count FROM video_stats WHERE video_id = 200001", Long.class));
            assertEquals(1L, jdbc.queryForObject("SELECT bullet_revision FROM video_stats WHERE video_id = 200001", Long.class));
        } finally {
            ds.destroy();
        }
    }

    private MessageExt messageExt(DanmakuEvent event) throws Exception {
        MessageExt msg = new MessageExt();
        msg.setBody(objectMapper.writeValueAsBytes(event));
        return msg;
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
}
