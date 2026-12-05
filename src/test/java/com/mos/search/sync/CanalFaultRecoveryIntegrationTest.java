package com.mos.search.sync;

import com.mos.testsupport.IntegrationTest;
import co.elastic.clients.elasticsearch._types.ElasticsearchException;
import co.elastic.clients.elasticsearch._types.ErrorCause;
import co.elastic.clients.elasticsearch._types.ErrorResponse;
import com.alibaba.otter.canal.client.CanalConnector;
import com.alibaba.otter.canal.protocol.CanalEntry;
import com.alibaba.otter.canal.protocol.Message;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mos.common.RedisConstants;
import com.mos.config.CanalConfig;
import com.mos.search.model.doc.SearchIndexConstants;
import com.mos.search.model.doc.UserDoc;
import com.mos.search.model.doc.VideoDoc;
import com.mos.user.model.entity.User;
import com.mos.user.model.entity.UserStats;
import com.mos.user.repository.UserMapper;
import com.mos.user.repository.UserStatsMapper;
import com.mos.video.model.entity.VideoStats;
import com.mos.video.repository.VideoStatsMapper;
import org.junit.jupiter.api.Test;
import org.springframework.data.elasticsearch.core.ElasticsearchOperations;
import org.springframework.data.elasticsearch.core.document.Document;
import org.springframework.data.elasticsearch.core.mapping.IndexCoordinates;
import org.springframework.data.elasticsearch.core.query.UpdateQuery;
import org.springframework.data.elasticsearch.core.query.UpdateResponse;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Canal -> ES/Redis 故障恢复集成测试：模拟 ES 宕机期间变更积压、rollback + 指数退避，以及 ES 恢复后的幂等重放收敛
 */
@IntegrationTest
class CanalFaultRecoveryIntegrationTest {

    @Test
    void retriesWithExponentialBackoffDuringEsOutageAndConvergesOnRecovery() {
        TestHarness harness = new TestHarness();

        // 预热视频详情 Redis Hash 缓存，验证故障恢复后 video_stats 合并结果能刷新到缓存
        Map<String, String> cachedHash = new LinkedHashMap<>();
        cachedHash.put("viewCount", "0");
        cachedHash.put("likeCount", "0");
        cachedHash.put("coinCount", "0");
        cachedHash.put("favoriteCount", "0");
        cachedHash.put("commentCount", "0");
        cachedHash.put("bulletCount", "0");
        harness.redisStore.put(RedisConstants.videoDetailKey(2001L), cachedHash);

        User author = new User();
        author.setUserId(1001L);
        author.setNickname("UP_A");
        when(harness.userMapper.selectById(1001L)).thenReturn(author);

        VideoStats videoStats = new VideoStats();
        videoStats.setVideoId(2001L);
        videoStats.setViewCount(0L);
        videoStats.setBulletCount(0L);
        when(harness.videoStatsMapper.selectById(2001L)).thenReturn(videoStats);

        UserStats userStats = new UserStats();
        userStats.setUserId(1001L);
        userStats.setFollowers(10L);
        userStats.setVideoCount(1L);
        when(harness.userStatsMapper.selectById(1001L)).thenReturn(userStats);

        Message outageBatch = message(101L, List.of(
                rowEntry("mos", "video", CanalEntry.EventType.INSERT, List.of(
                        rowData(List.of(), List.of(
                                col("video_id", "2001", false),
                                col("user_id", "1001", false),
                                col("title", "故障演练视频", false),
                                col("description", "ES宕机期间新增", false),
                                col("tags", "[\"弹幕\",\"测试\"]", false),
                                col("cover_url", "/cover/2001.png", false),
                                col("duration", "90.0", false),
                                col("status", "2", false),
                                col("is_delete", "0", false),
                                col("create_time", "2026-12-05 14:00:00", false)
                        ))
                )),
                rowEntry("mos", "user", CanalEntry.EventType.UPDATE, List.of(
                        rowData(List.of(), List.of(
                                col("user_id", "1001", false),
                                col("nickname", "改名UP", false),
                                col("avatar", "", false),
                                col("description", "", false),
                                col("is_delete", "0", false)
                        ))
                )),
                rowEntry("mos", "video_stats", CanalEntry.EventType.UPDATE, List.of(
                        rowData(List.of(), List.of(
                                col("video_id", "2001", false),
                                col("view_count", "5", false),
                                col("like_count", "2", false),
                                col("coin_count", "0", false),
                                col("favorite_count", "0", false),
                                col("comment_count", "0", false),
                                col("bullet_count", "1", false),
                                col("is_delete", "0", false)
                        )),
                        rowData(List.of(), List.of(
                                col("video_id", "2001", false),
                                col("view_count", "12", false),
                                col("like_count", "7", false),
                                col("coin_count", "3", false),
                                col("favorite_count", "4", false),
                                col("comment_count", "5", false),
                                col("bullet_count", "6", false),
                                col("is_delete", "0", false)
                        ))
                ))
        ));
        harness.pendingBatches.addLast(outageBatch);

        // ES 宕机期间：连续拉取同一批次均应 rollback 且指数退避，ES 内存库无任何写入
        harness.esDown.set(true);
        harness.runner.pollOnce();
        harness.runner.pollOnce();

        verify(harness.connector, times(2)).rollback(101L);
        verify(harness.connector, never()).ack(101L);
        assertEquals(List.of(100L, 200L), harness.sleeps);
        assertTrue(harness.videoDocs.isEmpty());
        assertTrue(harness.userDocs.isEmpty());

        // ES 恢复：重放 101L 批次成功 ack，退避间隔不增加，ES 与 Redis 缓存最终收敛
        harness.esDown.set(false);
        harness.runner.pollOnce();

        verify(harness.connector, times(1)).ack(101L);
        assertEquals(2, harness.sleeps.size());

        VideoDoc syncedVideo = harness.videoDocs.get("2001");
        assertNotNull(syncedVideo);
        assertEquals("故障演练视频", syncedVideo.getTitle());
        assertEquals(List.of("弹幕", "测试"), syncedVideo.getTags());
        assertEquals(12L, syncedVideo.getViewCount());
        assertEquals(6L, syncedVideo.getBulletCount());

        UserDoc syncedUser = harness.userDocs.get("1001");
        assertNotNull(syncedUser);
        assertEquals("改名UP", syncedUser.getNickname());
        assertEquals(10L, syncedUser.getFollowers());
        assertEquals(1L, syncedUser.getVideoCount());

        Map<String, String> updatedCache = harness.redisStore.get(RedisConstants.videoDetailKey(2001L));
        assertNotNull(updatedCache);
        assertEquals("12", updatedCache.get("viewCount"));
        assertEquals("7", updatedCache.get("likeCount"));
        assertEquals("3", updatedCache.get("coinCount"));
        assertEquals("4", updatedCache.get("favoriteCount"));
        assertEquals("5", updatedCache.get("commentCount"));
        assertEquals("6", updatedCache.get("bulletCount"));

        // 成功后退避计数器重置：再次遇到故障时应重新从 initialBackoffMs=100L 起步
        harness.pendingBatches.addLast(message(102L, List.of(
                rowEntry("mos", "user", CanalEntry.EventType.UPDATE, List.of(
                        rowData(List.of(), List.of(
                                col("user_id", "1001", false),
                                col("nickname", "二次退避验证", false),
                                col("is_delete", "0", false)
                        ))
                ))
        )));
        harness.esDown.set(true);
        harness.runner.pollOnce();

        verify(harness.connector, times(1)).rollback(102L);
        assertEquals(List.of(100L, 200L, 100L), harness.sleeps);
    }

    @Test
    void partialBatchFailureRollsBackAndConvergesIdempotentlyOnReplay() {
        TestHarness harness = new TestHarness();

        User user1002 = new User();
        user1002.setUserId(1002L);
        user1002.setNickname("部分失败用户");
        when(harness.userMapper.selectById(1002L)).thenReturn(user1002);

        UserStats userStats1002 = new UserStats();
        userStats1002.setUserId(1002L);
        userStats1002.setFollowers(3L);
        userStats1002.setVideoCount(1L);
        when(harness.userStatsMapper.selectById(1002L)).thenReturn(userStats1002);

        VideoStats videoStats2002 = new VideoStats();
        videoStats2002.setVideoId(2002L);
        videoStats2002.setViewCount(20L);
        videoStats2002.setBulletCount(2L);
        when(harness.videoStatsMapper.selectById(2002L)).thenReturn(videoStats2002);

        Message partialFailureBatch = message(201L, List.of(
                rowEntry("mos", "user", CanalEntry.EventType.INSERT, List.of(
                        rowData(List.of(), List.of(
                                col("user_id", "1002", false),
                                col("nickname", "部分失败用户", false),
                                col("avatar", "", false),
                                col("description", "desc", false),
                                col("is_delete", "0", false)
                        ))
                )),
                rowEntry("mos", "video", CanalEntry.EventType.INSERT, List.of(
                        rowData(List.of(), List.of(
                                col("video_id", "2002", false),
                                col("user_id", "1002", false),
                                col("title", "部分失败视频", false),
                                col("status", "2", false),
                                col("is_delete", "0", false)
                        ))
                ))
        ));
        harness.pendingBatches.addLast(partialFailureBatch);

        // 第 1 次处理：user 写入成功，写 video 时 ES 掉线 -> 整批回滚且退避 100ms
        harness.failVideoSaveOnce.set(true);
        harness.runner.pollOnce();

        verify(harness.connector, times(1)).rollback(201L);
        verify(harness.connector, never()).ack(201L);
        assertEquals(List.of(100L), harness.sleeps);
        assertNotNull(harness.userDocs.get("1002"));
        assertNull(harness.videoDocs.get("2002"));

        // 第 2 次重放：幂等覆盖 user 并补写 video -> ack 201L，两个文档最终齐全
        harness.runner.pollOnce();

        verify(harness.connector, times(1)).ack(201L);
        assertEquals(1, harness.sleeps.size());
        assertNotNull(harness.userDocs.get("1002"));
        assertEquals("部分失败用户", harness.userDocs.get("1002").getNickname());
        assertNotNull(harness.videoDocs.get("2002"));
        assertEquals("部分失败视频", harness.videoDocs.get("2002").getTitle());
        assertEquals(20L, harness.videoDocs.get("2002").getViewCount());
        assertEquals(2L, harness.videoDocs.get("2002").getBulletCount());
    }

    private static final class TestHarness {
        final CanalConnector connector = mock(CanalConnector.class);
        final ElasticsearchOperations esOps = mock(ElasticsearchOperations.class);
        final StringRedisTemplate stringRedisTemplate = mock(StringRedisTemplate.class);
        final UserMapper userMapper = mock(UserMapper.class);
        final UserStatsMapper userStatsMapper = mock(UserStatsMapper.class);
        final VideoStatsMapper videoStatsMapper = mock(VideoStatsMapper.class);

        final Deque<Message> pendingBatches = new ArrayDeque<>();
        final List<Long> sleeps = new ArrayList<>();
        final AtomicBoolean esDown = new AtomicBoolean(false);
        final AtomicBoolean failVideoSaveOnce = new AtomicBoolean(false);
        final Map<String, VideoDoc> videoDocs = new LinkedHashMap<>();
        final Map<String, UserDoc> userDocs = new LinkedHashMap<>();
        final Map<String, Map<String, String>> redisStore = new LinkedHashMap<>();

        final CanalSyncRunner runner;

        TestHarness() {
            stubCanalConnector();
            stubElasticsearch();
            stubRedis();

            CanalConfig config = new CanalConfig();
            config.setHost("127.0.0.1");
            config.setPort(11111);
            config.setDestination("example");
            config.setUsername("");
            config.setPassword("");
            config.setSubscribe("mos\\..*");
            config.setBatchSize(1000);
            config.setIdleSleepMs(50L);
            config.setInitialBackoffMs(100L);
            config.setMaxBackoffMs(1000L);

            UserIndexSync userIndexSync = new UserIndexSync(esOps, userStatsMapper);
            VideoIndexSync videoIndexSync = new VideoIndexSync(esOps, userMapper, videoStatsMapper, new ObjectMapper());
            VideoCacheSync videoCacheSync = new VideoCacheSync(stringRedisTemplate);
            CanalDataSyncDispatcher dispatcher = new CanalDataSyncDispatcher(userIndexSync, videoIndexSync, videoCacheSync);
            this.runner = new CanalSyncRunner(config, connector, dispatcher, sleeps::add);
        }

        private void stubCanalConnector() {
            when(connector.getWithoutAck(anyInt())).thenAnswer(invocation -> {
                Message head = pendingBatches.peekFirst();
                return head != null ? head : new Message(-1L);
            });
            doAnswer(invocation -> {
                long batchId = invocation.getArgument(0);
                Message head = pendingBatches.peekFirst();
                if (head != null && head.getId() == batchId) {
                    pendingBatches.pollFirst();
                }
                return null;
            }).when(connector).ack(anyLong());
        }

        private void stubElasticsearch() {
            when(esOps.save(any(Object.class), any(IndexCoordinates.class))).thenAnswer(invocation -> {
                checkEsAvailable();
                Object entity = invocation.getArgument(0);
                IndexCoordinates index = invocation.getArgument(1);
                String indexName = index.getIndexName();
                if (SearchIndexConstants.VIDEO_INDEX_ALIAS.equals(indexName) && entity instanceof VideoDoc videoDoc) {
                    if (failVideoSaveOnce.compareAndSet(true, false)) {
                        throw new IllegalStateException("Simulated ES connection drop on video index");
                    }
                    videoDocs.put(String.valueOf(videoDoc.getId()), videoDoc);
                    return videoDoc;
                }
                if (SearchIndexConstants.USER_INDEX_ALIAS.equals(indexName) && entity instanceof UserDoc userDoc) {
                    userDocs.put(String.valueOf(userDoc.getId()), userDoc);
                    return userDoc;
                }
                return entity;
            });

            when(esOps.exists(anyString(), any(IndexCoordinates.class))).thenAnswer(invocation -> {
                checkEsAvailable();
                String id = invocation.getArgument(0);
                IndexCoordinates index = invocation.getArgument(1);
                if (SearchIndexConstants.VIDEO_INDEX_ALIAS.equals(index.getIndexName())) {
                    return videoDocs.containsKey(id);
                }
                if (SearchIndexConstants.USER_INDEX_ALIAS.equals(index.getIndexName())) {
                    return userDocs.containsKey(id);
                }
                return false;
            });

            when(esOps.update(any(UpdateQuery.class), any(IndexCoordinates.class))).thenAnswer(invocation -> {
                checkEsAvailable();
                UpdateQuery query = invocation.getArgument(0);
                IndexCoordinates index = invocation.getArgument(1);
                String id = query.getId();
                Document fields = query.getDocument();
                if (SearchIndexConstants.VIDEO_INDEX_ALIAS.equals(index.getIndexName())) {
                    VideoDoc doc = videoDocs.get(id);
                    if (doc == null) {
                        throw documentMissingException(id);
                    }
                    if (fields != null) {
                        if (fields.containsKey("viewCount")) {
                            doc.setViewCount(((Number) fields.get("viewCount")).longValue());
                        }
                        if (fields.containsKey("bulletCount")) {
                            doc.setBulletCount(((Number) fields.get("bulletCount")).longValue());
                        }
                    }
                    return mock(UpdateResponse.class);
                }
                if (SearchIndexConstants.USER_INDEX_ALIAS.equals(index.getIndexName())) {
                    UserDoc doc = userDocs.get(id);
                    if (doc == null) {
                        throw documentMissingException(id);
                    }
                    if (fields != null) {
                        if (fields.containsKey("followers")) {
                            doc.setFollowers(((Number) fields.get("followers")).longValue());
                        }
                        if (fields.containsKey("videoCount")) {
                            doc.setVideoCount(((Number) fields.get("videoCount")).longValue());
                        }
                    }
                    return mock(UpdateResponse.class);
                }
                return mock(UpdateResponse.class);
            });

            when(esOps.delete(anyString(), any(IndexCoordinates.class))).thenAnswer(invocation -> {
                checkEsAvailable();
                String id = invocation.getArgument(0);
                IndexCoordinates index = invocation.getArgument(1);
                if (SearchIndexConstants.VIDEO_INDEX_ALIAS.equals(index.getIndexName())) {
                    videoDocs.remove(id);
                } else if (SearchIndexConstants.USER_INDEX_ALIAS.equals(index.getIndexName())) {
                    userDocs.remove(id);
                }
                return id;
            });
        }

        @SuppressWarnings("unchecked")
        private void stubRedis() {
            when(stringRedisTemplate.delete(anyString())).thenAnswer(invocation -> {
                String key = invocation.getArgument(0);
                return redisStore.remove(key) != null;
            });
            when(stringRedisTemplate.execute(any(RedisScript.class), anyList(), any(Object[].class)))
                    .thenAnswer(invocation -> {
                        List<String> keys = invocation.getArgument(1);
                        if (keys == null || keys.isEmpty()) {
                            return 0L;
                        }
                        String key = keys.get(0);
                        Map<String, String> target = redisStore.get(key);
                        if (target == null) {
                            return 0L;
                        }
                        target.put("viewCount", String.valueOf((Object) invocation.getArgument(2)));
                        target.put("likeCount", String.valueOf((Object) invocation.getArgument(3)));
                        target.put("coinCount", String.valueOf((Object) invocation.getArgument(4)));
                        target.put("favoriteCount", String.valueOf((Object) invocation.getArgument(5)));
                        target.put("commentCount", String.valueOf((Object) invocation.getArgument(6)));
                        target.put("bulletCount", String.valueOf((Object) invocation.getArgument(7)));
                        return 1L;
                    });
        }

        private void checkEsAvailable() {
            if (esDown.get()) {
                throw new IllegalStateException("Simulated Elasticsearch outage (503 Service Unavailable)");
            }
        }
    }

    private static ElasticsearchException documentMissingException(String id) {
        ErrorCause cause = ErrorCause.of(b -> b
                .type("document_missing_exception")
                .reason("[" + id + "]: document missing"));
        ErrorResponse response = ErrorResponse.of(b -> b.status(404).error(cause));
        return new ElasticsearchException("update", response);
    }

    private static Message message(long batchId, List<CanalEntry.Entry> entries) {
        Message msg = new Message(batchId);
        msg.setEntries(entries);
        return msg;
    }

    private static CanalEntry.Entry rowEntry(
            String schema,
            String table,
            CanalEntry.EventType eventType,
            List<CanalEntry.RowData> rows) {
        CanalEntry.RowChange rowChange = CanalEntry.RowChange.newBuilder()
                .setEventType(eventType)
                .setIsDdl(false)
                .addAllRowDatas(rows)
                .build();
        CanalEntry.Header header = CanalEntry.Header.newBuilder()
                .setSchemaName(schema)
                .setTableName(table)
                .build();
        return CanalEntry.Entry.newBuilder()
                .setHeader(header)
                .setEntryType(CanalEntry.EntryType.ROWDATA)
                .setStoreValue(rowChange.toByteString())
                .build();
    }

    private static CanalEntry.RowData rowData(
            List<CanalEntry.Column> beforeColumns,
            List<CanalEntry.Column> afterColumns) {
        return CanalEntry.RowData.newBuilder()
                .addAllBeforeColumns(beforeColumns)
                .addAllAfterColumns(afterColumns)
                .build();
    }

    private static CanalEntry.Column col(String name, String value, boolean isNull) {
        CanalEntry.Column.Builder builder = CanalEntry.Column.newBuilder()
                .setName(name)
                .setIsNull(isNull);
        if (value != null) {
            builder.setValue(value);
        }
        return builder.build();
    }
}
