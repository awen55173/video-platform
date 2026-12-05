package com.mos.danmaku.consumer;

import com.mos.testsupport.IntegrationTest;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mos.config.RocketMqDanmakuConfig;
import com.mos.danmaku.model.event.DanmakuEvent;
import com.mos.danmaku.service.BulletIngestionService;
import org.apache.rocketmq.client.consumer.DefaultMQPushConsumer;
import org.apache.rocketmq.client.consumer.listener.ConsumeConcurrentlyContext;
import org.apache.rocketmq.client.consumer.listener.ConsumeConcurrentlyStatus;
import org.apache.rocketmq.client.consumer.listener.MessageListenerConcurrently;
import org.apache.rocketmq.common.message.MessageExt;
import org.apache.rocketmq.common.message.MessageQueue;
import org.apache.rocketmq.remoting.exception.RemotingException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

@SpringBootTest
@ActiveProfiles("test")
@IntegrationTest
class DanmakuConsumerPoisonPillIntegrationTest {

    @Autowired
    private BulletIngestionService bulletIngestionService;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private RocketMqDanmakuConfig rocketMqDanmakuConfig;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void setUpTablesAndSeedData() {
        jdbcTemplate.execute("""
                CREATE TABLE IF NOT EXISTS `user` (
                    `user_id`   BIGINT      NOT NULL PRIMARY KEY,
                    `nickname`  VARCHAR(64) NOT NULL DEFAULT '',
                    `is_delete` TINYINT     NOT NULL DEFAULT 0
                )
                """);
        jdbcTemplate.execute("""
                CREATE TABLE IF NOT EXISTS `video` (
                    `video_id`  BIGINT  NOT NULL PRIMARY KEY,
                    `user_id`   BIGINT  NOT NULL,
                    `status`    TINYINT NOT NULL DEFAULT 0,
                    `is_delete` TINYINT NOT NULL DEFAULT 0
                )
                """);
        jdbcTemplate.execute("""
                CREATE TABLE IF NOT EXISTS `video_stats` (
                    `video_id`        BIGINT  NOT NULL PRIMARY KEY,
                    `bullet_count`    BIGINT  NOT NULL DEFAULT 0,
                    `bullet_revision` BIGINT  NOT NULL DEFAULT 0,
                    `is_delete`       TINYINT NOT NULL DEFAULT 0
                )
                """);
        jdbcTemplate.execute("""
                CREATE TABLE IF NOT EXISTS `bullet` (
                    `bullet_id`     BIGINT       NOT NULL PRIMARY KEY,
                    `video_id`      BIGINT       NOT NULL,
                    `user_id`       BIGINT       NOT NULL,
                    `content`       VARCHAR(512) NOT NULL DEFAULT '',
                    `color`         VARCHAR(32)  NOT NULL DEFAULT '#FFFFFF',
                    `playback_time` DOUBLE       NOT NULL DEFAULT 0,
                    `like_count`    BIGINT       NOT NULL DEFAULT 0,
                    `create_time`   TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3)
                )
                """);
        jdbcTemplate.execute("""
                CREATE TABLE IF NOT EXISTS `deleted_bullet` (
                    `bullet_id`    BIGINT       NOT NULL PRIMARY KEY,
                    `video_id`     BIGINT       NOT NULL,
                    `user_id`      BIGINT       NOT NULL,
                    `payload_hash` CHAR(64)     NOT NULL,
                    `deleted_at`   TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3)
                )
                """);

        jdbcTemplate.update("DELETE FROM deleted_bullet");
        jdbcTemplate.update("DELETE FROM bullet");
        jdbcTemplate.update("DELETE FROM video_stats");
        jdbcTemplate.update("DELETE FROM video");
        jdbcTemplate.update("DELETE FROM `user`");

        jdbcTemplate.update("INSERT INTO `user` (user_id, nickname, is_delete) VALUES (1001, 'u1', 0)");
        jdbcTemplate.update("INSERT INTO video (video_id, user_id, status, is_delete) VALUES (200001, 1001, 2, 0)");
        jdbcTemplate.update("INSERT INTO video_stats (video_id, bullet_count, bullet_revision, is_delete) VALUES (200001, 0, 0, 0)");
    }

    @Test
    void isolatesMissingVideoAndMalformedJsonWithoutBlockingHealthyMessages() throws Exception {
        DefaultMQPushConsumer pushConsumer = mock(DefaultMQPushConsumer.class);
        MessageListenerConcurrently listener = registerConsumerListener(pushConsumer);

        Instant now = Instant.parse("2026-12-03T08:10:00Z");
        MessageExt healthy1 = messageExt("m-h1", new DanmakuEvent(8101L, 200001L, 1001L, "正常1", "#FFFFFF", 1.0, now));
        MessageExt poisonVideo = messageExt("m-p-video", new DanmakuEvent(8102L, 999999L, 1001L, "不存在视频", "#FFFFFF", 2.0, now));
        MessageExt poisonJson = rawMessageExt("m-p-json", "{invalid-json");
        MessageExt healthy2 = messageExt("m-h2", new DanmakuEvent(8103L, 200001L, 1001L, "正常2", "#A1B2C3", 3.0, now));

        ConsumeConcurrentlyContext ctx = contextWithQueue(3);
        ConsumeConcurrentlyStatus status = listener.consumeMessage(
                List.of(healthy1, poisonVideo, poisonJson, healthy2), ctx);

        assertEquals(ConsumeConcurrentlyStatus.CONSUME_SUCCESS, status);
        assertEquals(2, countBullets());
        assertVideoStats(200001L, 2L, 2L);

        verify(pushConsumer, never()).sendMessageBack(healthy1, 3, "broker-a");
        verify(pushConsumer, never()).sendMessageBack(healthy2, 3, "broker-a");
        verify(pushConsumer, times(1)).sendMessageBack(poisonVideo, 3, "broker-a");
        verify(pushConsumer, times(1)).sendMessageBack(poisonJson, 3, "broker-a");
    }

    @Test
    void isolatesDbConflictMessageWithoutBlockingHealthyMessages() throws Exception {
        Instant now = Instant.parse("2026-12-03T08:11:00Z");
        bulletIngestionService.persistBatch(List.of(
                new DanmakuEvent(8201L, 200001L, 1001L, "原始内容", "#FFFFFF", 1.0, now)));
        assertVideoStats(200001L, 1L, 1L);

        DefaultMQPushConsumer pushConsumer = mock(DefaultMQPushConsumer.class);
        MessageListenerConcurrently listener = registerConsumerListener(pushConsumer);

        MessageExt healthy1 = messageExt("m-c1", new DanmakuEvent(8202L, 200001L, 1001L, "正常A", "#FFFFFF", 2.0, now));
        MessageExt conflictPill = messageExt("m-c-conflict", new DanmakuEvent(8201L, 200001L, 1001L, "被篡改内容", "#FFFFFF", 1.0, now));
        MessageExt healthy2 = messageExt("m-c2", new DanmakuEvent(8203L, 200001L, 1001L, "正常B", "#FFFFFF", 3.0, now));

        ConsumeConcurrentlyContext ctx = contextWithQueue(1);
        ConsumeConcurrentlyStatus status = listener.consumeMessage(
                List.of(healthy1, conflictPill, healthy2), ctx);

        assertEquals(ConsumeConcurrentlyStatus.CONSUME_SUCCESS, status);
        assertEquals(3, countBullets());
        assertVideoStats(200001L, 3L, 3L);
        verify(pushConsumer, times(1)).sendMessageBack(conflictPill, 1, "broker-a");
        verify(pushConsumer, never()).sendMessageBack(healthy1, 1, "broker-a");
        verify(pushConsumer, never()).sendMessageBack(healthy2, 1, "broker-a");
    }

    @Test
    void handlesTransientSendMessageBackFailureWithIdempotentRedelivery() throws Exception {
        DefaultMQPushConsumer pushConsumer = mock(DefaultMQPushConsumer.class);
        MessageListenerConcurrently listener = registerConsumerListener(pushConsumer);

        Instant now = Instant.parse("2026-12-03T08:12:00Z");
        MessageExt healthy1 = messageExt("m-r1", new DanmakuEvent(8301L, 200001L, 1001L, "重试前正常1", "#FFFFFF", 1.0, now));
        MessageExt poison = messageExt("m-r-bad", new DanmakuEvent(8302L, 999999L, 1001L, "缺失视频", "#FFFFFF", 2.0, now));
        MessageExt healthy2 = messageExt("m-r2", new DanmakuEvent(8303L, 200001L, 1001L, "重试前正常2", "#FFFFFF", 3.0, now));
        List<MessageExt> batch = List.of(healthy1, poison, healthy2);
        ConsumeConcurrentlyContext ctx = contextWithQueue(2);

        // 第 1 次：正常弹幕独立事务落库，但 sendMessageBack 暂时失败 -> 返回 RECONSUME_LATER
        doThrow(new RemotingException("temporary network error"))
                .when(pushConsumer).sendMessageBack(any(MessageExt.class), anyInt(), anyString());
        assertEquals(ConsumeConcurrentlyStatus.RECONSUME_LATER, listener.consumeMessage(batch, ctx));
        assertEquals(2, countBullets());
        assertVideoStats(200001L, 2L, 2L);

        // 第 2 次：整批重投后，健康弹幕幂等跳过不重复加计数，毒丸成功交回 Broker
        doNothing().when(pushConsumer).sendMessageBack(any(MessageExt.class), anyInt(), anyString());
        assertEquals(ConsumeConcurrentlyStatus.CONSUME_SUCCESS, listener.consumeMessage(batch, ctx));
        assertEquals(2, countBullets());
        assertVideoStats(200001L, 2L, 2L);
        verify(pushConsumer, times(2)).sendMessageBack(poison, 2, "broker-a");
        verify(pushConsumer, never()).sendMessageBack(healthy1, 2, "broker-a");
        verify(pushConsumer, never()).sendMessageBack(healthy2, 2, "broker-a");
    }

    private MessageListenerConcurrently registerConsumerListener(DefaultMQPushConsumer pushConsumer) {
        DanmakuConsumer consumer = new DanmakuConsumer(objectMapper, bulletIngestionService, rocketMqDanmakuConfig);
        consumer.prepareStart(pushConsumer);
        ArgumentCaptor<MessageListenerConcurrently> captor = ArgumentCaptor.forClass(MessageListenerConcurrently.class);
        verify(pushConsumer).registerMessageListener(captor.capture());
        return captor.getValue();
    }

    private ConsumeConcurrentlyContext contextWithQueue(int delayLevel) {
        ConsumeConcurrentlyContext ctx = new ConsumeConcurrentlyContext(
                new MessageQueue("mos-danmaku", "broker-a", 0));
        ctx.setDelayLevelWhenNextConsume(delayLevel);
        return ctx;
    }

    private MessageExt messageExt(String msgId, DanmakuEvent event) throws Exception {
        return rawMessageExt(msgId, objectMapper.writeValueAsString(event));
    }

    private MessageExt rawMessageExt(String msgId, String payload) {
        MessageExt msg = new MessageExt();
        msg.setMsgId(msgId);
        msg.setBody(payload.getBytes(StandardCharsets.UTF_8));
        return msg;
    }

    private int countBullets() {
        Integer count = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bullet", Integer.class);
        return count == null ? 0 : count;
    }

    private void assertVideoStats(long videoId, long expectedCount, long expectedRevision) {
        Map<String, Object> stats = jdbcTemplate.queryForMap(
                "SELECT bullet_count, bullet_revision FROM video_stats WHERE video_id = ?", videoId);
        assertEquals(expectedCount, ((Number) stats.get("bullet_count")).longValue());
        assertEquals(expectedRevision, ((Number) stats.get("bullet_revision")).longValue());
    }
}
