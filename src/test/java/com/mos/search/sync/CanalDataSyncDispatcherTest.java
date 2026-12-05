package com.mos.search.sync;

import com.mos.testsupport.SliceTest;
import com.alibaba.otter.canal.client.CanalConnector;
import com.alibaba.otter.canal.protocol.CanalEntry;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mos.config.CanalConfig;
import com.mos.user.repository.UserMapper;
import com.mos.user.repository.UserStatsMapper;
import com.mos.video.repository.VideoStatsMapper;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.data.elasticsearch.core.ElasticsearchOperations;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;

@SliceTest
class CanalDataSyncDispatcherTest {

    @Test
    void coalescesStatsUpdatesAndRespectsEntityBarriersInOrder() {
        UserIndexSync userIndexSync = mock(UserIndexSync.class);
        VideoIndexSync videoIndexSync = mock(VideoIndexSync.class);
        VideoCacheSync videoCacheSync = mock(VideoCacheSync.class);
        CanalDataSyncDispatcher dispatcher = new CanalDataSyncDispatcher(userIndexSync, videoIndexSync, videoCacheSync);

        // video_stats 连续多次更新合并为最终态，遇到 video DELETE 触发屏障先刷前序统计，随后再累积 delete 之后的统计
        CanalRowChange vs1 = row("video_stats", CanalEntry.EventType.UPDATE, Map.of(
                "video_id", "2001", "view_count", "10", "like_count", "2", "coin_count", "1",
                "favorite_count", "1", "comment_count", "0", "bullet_count", "1", "is_delete", "0"));
        CanalRowChange vs2 = row("video_stats", CanalEntry.EventType.UPDATE, Map.of(
                "video_id", "2001", "view_count", "15", "like_count", "5", "coin_count", "2",
                "favorite_count", "3", "comment_count", "1", "bullet_count", "3", "is_delete", "0"));
        CanalRowChange videoDelete = new CanalRowChange(
                "mos", "video", CanalEntry.EventType.DELETE,
                Map.of("video_id", "2001"), Map.of());
        CanalRowChange vs3 = row("video_stats", CanalEntry.EventType.UPDATE, Map.of(
                "video_id", "2001", "view_count", "20", "like_count", "6", "coin_count", "2",
                "favorite_count", "3", "comment_count", "1", "bullet_count", "4", "is_delete", "0"));

        // user_stats 同理验证屏障：合并前两次 -> user DELETE 屏障 -> 刷新 delete 之后的统计
        CanalRowChange us1 = row("user_stats", CanalEntry.EventType.UPDATE,
                Map.of("user_id", "1001", "followers", "50", "video_count", "5", "is_delete", "0"));
        CanalRowChange us2 = row("user_stats", CanalEntry.EventType.UPDATE,
                Map.of("user_id", "1001", "followers", "52", "video_count", "6", "is_delete", "0"));
        CanalRowChange userDelete = new CanalRowChange(
                "mos", "user", CanalEntry.EventType.DELETE,
                Map.of("user_id", "1001"), Map.of());
        CanalRowChange us3 = row("user_stats", CanalEntry.EventType.UPDATE,
                Map.of("user_id", "1001", "followers", "53", "video_count", "6", "is_delete", "0"));

        // 其他表应被安全忽略
        CanalRowChange ignoredBullet = row("bullet", CanalEntry.EventType.INSERT, Map.of("bullet_id", "9001"));

        dispatcher.handleBatch(101L, List.of(vs1, vs2, videoDelete, vs3, us1, us2, userDelete, us3, ignoredBullet));

        InOrder videoOrder = inOrder(videoIndexSync, videoCacheSync);
        videoOrder.verify(videoIndexSync).updateStatsIfExists(2001L, 15L, 3L);
        videoOrder.verify(videoCacheSync).updateStatsIfCacheExists(2001L, 15L, 5L, 2L, 3L, 1L, 3L);
        videoOrder.verify(videoIndexSync).handleVideoChange(videoDelete);
        videoOrder.verify(videoCacheSync).handleVideoChange(videoDelete);
        videoOrder.verify(videoIndexSync).updateStatsIfExists(2001L, 20L, 4L);
        videoOrder.verify(videoCacheSync).updateStatsIfCacheExists(2001L, 20L, 6L, 2L, 3L, 1L, 4L);
        videoOrder.verifyNoMoreInteractions();

        InOrder userOrder = inOrder(userIndexSync);
        userOrder.verify(userIndexSync).updateStatsIfExists(1001L, 52L, 6L);
        userOrder.verify(userIndexSync).handleUserChange(userDelete);
        userOrder.verify(userIndexSync).updateStatsIfExists(1001L, 53L, 6L);
        userOrder.verifyNoMoreInteractions();
    }

    @Test
    void flushesPendingStatsBeforeNonUpdateStatsEventAndPropagatesErrors() {
        UserIndexSync userIndexSync = mock(UserIndexSync.class);
        VideoIndexSync videoIndexSync = mock(VideoIndexSync.class);
        VideoCacheSync videoCacheSync = mock(VideoCacheSync.class);
        CanalDataSyncDispatcher dispatcher = new CanalDataSyncDispatcher(userIndexSync, videoIndexSync, videoCacheSync);

        CanalRowChange vsUpdate = row("video_stats", CanalEntry.EventType.UPDATE,
                Map.of("video_id", "2002", "view_count", "100", "bullet_count", "8", "is_delete", "0"));
        CanalRowChange vsInsert = row("video_stats", CanalEntry.EventType.INSERT,
                Map.of("video_id", "2002", "view_count", "0", "bullet_count", "0", "is_delete", "0"));

        doThrow(new RuntimeException("ES flush failed"))
                .when(videoIndexSync).updateStatsIfExists(2002L, 100L, 8L);

        assertThrows(RuntimeException.class,
                () -> dispatcher.handleBatch(102L, List.of(vsUpdate, vsInsert)));
    }

    @Test
    void dispatcherSupersedesLoggingHandlerWhenElasticsearchEnabled() {
        new ApplicationContextRunner()
                .withAllowBeanDefinitionOverriding(true)
                .withPropertyValues(
                        "mos.canal.enabled=true",
                        "mos.canal.host=127.0.0.1",
                        "mos.canal.port=11111",
                        "mos.canal.destination=example",
                        "mos.canal.subscribe=mos\\..*",
                        "mos.canal.batch-size=1000",
                        "mos.canal.idle-sleep-ms=100",
                        "mos.canal.initial-backoff-ms=1000",
                        "mos.canal.max-backoff-ms=60000",
                        "mos.elasticsearch.enabled=true"
                )
                .withBean("canalConnector", CanalConnector.class, () -> mock(CanalConnector.class))
                .withBean(ElasticsearchOperations.class, () -> mock(ElasticsearchOperations.class))
                .withBean(StringRedisTemplate.class, () -> mock(StringRedisTemplate.class))
                .withBean(UserMapper.class, () -> mock(UserMapper.class))
                .withBean(UserStatsMapper.class, () -> mock(UserStatsMapper.class))
                .withBean(VideoStatsMapper.class, () -> mock(VideoStatsMapper.class))
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .withUserConfiguration(
                        UserIndexSync.class,
                        VideoIndexSync.class,
                        VideoCacheSync.class,
                        CanalDataSyncDispatcher.class,
                        CanalConfig.class,
                        CanalSyncRunner.class
                )
                .run(context -> {
                    CanalBatchHandler handler = context.getBean(CanalBatchHandler.class);
                    assertInstanceOf(CanalDataSyncDispatcher.class, handler);
                });
    }

    private static CanalRowChange row(String table, CanalEntry.EventType eventType, Map<String, String> after) {
        return new CanalRowChange("mos", table, eventType, Map.of(), after);
    }
}
