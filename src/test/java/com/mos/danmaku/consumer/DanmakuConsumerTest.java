package com.mos.danmaku.consumer;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import com.mos.common.BusinessException;
import com.mos.common.ErrorCode;
import com.mos.danmaku.model.event.DanmakuEvent;
import com.mos.danmaku.service.BulletIngestionService;
import com.mos.danmaku.service.BulletIngestionService.BatchPersistResult;
import com.mos.danmaku.service.impl.BulletIngestionServiceImpl;
import org.apache.rocketmq.spring.annotation.RocketMQMessageListener;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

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
            .withUserConfiguration(DanmakuConsumer.class);

    @Test
    void consumesValidMessageAndDelegatesToIngestionService() throws Exception {
        BulletIngestionService ingestionService = mock(BulletIngestionService.class);
        when(ingestionService.persistBatch(anyList()))
                .thenReturn(new BatchPersistResult(1, 1, 0, 0, 0));

        DanmakuConsumer consumer = new DanmakuConsumer(objectMapper, ingestionService);
        DanmakuEvent event = new DanmakuEvent(
                121860001001L,
                200001L,
                1001L,
                "单条消费测试",
                "#A1B2C3",
                15.25,
                Instant.parse("2026-12-03T07:00:00.250Z")
        );
        String json = objectMapper.writeValueAsString(event);

        consumer.onMessage(json);
        verify(ingestionService, times(1)).persistBatch(List.of(event));
    }

    @Test
    void rejectsEmptyOrMalformedJsonWithoutCallingIngestionAndPropagatesServiceFailure() {
        BulletIngestionService ingestionService = mock(BulletIngestionService.class);
        DanmakuConsumer consumer = new DanmakuConsumer(objectMapper, ingestionService);

        for (String badMessage : new String[]{null, " ", "null", "{bad json"}) {
            BusinessException ex = assertThrows(BusinessException.class, () -> consumer.onMessage(badMessage));
            assertEquals(ErrorCode.PARAMS_ERROR.getCode(), ex.getCode());
        }
        verify(ingestionService, never()).persistBatch(anyList());

        when(ingestionService.persistBatch(anyList())).thenThrow(new IllegalStateException("db temporary error"));
        String validJson = """
                {"bulletId":"121860001002","videoId":"200001","userId":"1001","content":"hi","color":"#FFFFFF","playbackTime":1.0,"createdAt":"2026-12-03T07:00:00Z"}
                """;
        assertThrows(IllegalStateException.class, () -> consumer.onMessage(validJson));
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
    void persistsAndHandlesIdempotentReplayAgainstH2() throws Exception {
        SingleConnectionDataSource ds = new SingleConnectionDataSource(
                "jdbc:h2:mem:danmaku_consumer_step3;MODE=MySQL;DB_CLOSE_DELAY=-1", true);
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
            DanmakuConsumer consumer = new DanmakuConsumer(objectMapper, ingestionService);
            DanmakuEvent event = new DanmakuEvent(
                    121860001009L, 200001L, 1001L, "消费入库", "#FFFFFF", 3.5, Instant.parse("2026-12-03T07:05:00Z"));
            String json = objectMapper.writeValueAsString(event);

            consumer.onMessage(json);
            consumer.onMessage(json);

            assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM bullet", Integer.class));
            assertEquals(1L, jdbc.queryForObject("SELECT bullet_count FROM video_stats WHERE video_id = 200001", Long.class));
            assertEquals(1L, jdbc.queryForObject("SELECT bullet_revision FROM video_stats WHERE video_id = 200001", Long.class));
        } finally {
            ds.destroy();
        }
    }
}
