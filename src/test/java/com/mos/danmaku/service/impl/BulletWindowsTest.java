package com.mos.danmaku.service.impl;

import com.mos.testsupport.IntegrationTest;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mos.common.BusinessException;
import com.mos.common.ErrorCode;
import com.mos.common.RedisConstants;
import com.mos.danmaku.model.event.DanmakuEvent;
import com.mos.danmaku.model.vo.BulletItemVO;
import com.mos.danmaku.model.vo.BulletWindowVO;
import com.mos.danmaku.repository.BulletMapper;
import com.mos.danmaku.service.BulletIngestionService;
import com.mos.danmaku.service.BulletWindows;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.AdditionalAnswers;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@SpringBootTest
@ActiveProfiles("test")
@IntegrationTest
class BulletWindowsTest {

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private BulletMapper bulletMapper;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private BulletIngestionService bulletIngestionService;

    private StringRedisTemplate stringRedisTemplate;
    private ValueOperations<String, String> valueOps;
    private BulletWindowsImpl bulletWindows;

    @SuppressWarnings("unchecked")
    @BeforeEach
    void setUp() {
        jdbcTemplate.execute("""
                CREATE TABLE IF NOT EXISTS `user` (
                    `user_id`   BIGINT       NOT NULL PRIMARY KEY,
                    `nickname`  VARCHAR(64)  NOT NULL DEFAULT '',
                    `is_delete` TINYINT      NOT NULL DEFAULT 0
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

        jdbcTemplate.update("INSERT INTO `user` (user_id, nickname, is_delete) VALUES (1001, 'viewer1', 0)");
        // 200001: 已发布；200002: 已下架；200003: 逻辑删除
        jdbcTemplate.update("INSERT INTO video (video_id, user_id, status, is_delete) VALUES (200001, 1001, 2, 0)");
        jdbcTemplate.update("INSERT INTO video_stats (video_id, bullet_count, bullet_revision, is_delete) VALUES (200001, 0, 1, 0)");

        jdbcTemplate.update("INSERT INTO video (video_id, user_id, status, is_delete) VALUES (200002, 1001, 0, 0)");
        jdbcTemplate.update("INSERT INTO video_stats (video_id, bullet_count, bullet_revision, is_delete) VALUES (200002, 0, 1, 0)");

        jdbcTemplate.update("INSERT INTO video (video_id, user_id, status, is_delete) VALUES (200003, 1001, 2, 1)");
        jdbcTemplate.update("INSERT INTO video_stats (video_id, bullet_count, bullet_revision, is_delete) VALUES (200003, 0, 1, 0)");

        stringRedisTemplate = mock(StringRedisTemplate.class);
        valueOps = mock(ValueOperations.class);
        when(stringRedisTemplate.opsForValue()).thenReturn(valueOps);
        bulletWindows = new BulletWindowsImpl(bulletMapper, stringRedisTemplate, objectMapper);
    }

    @Test
    void shouldPartitionInto60SecondBucketsWithHalfOpenBounds() {
        insertBullet(1L, 200001L, 1001L, "start", 0.0);
        insertBullet(2L, 200001L, 1001L, "edge59", 59.999);
        insertBullet(3L, 200001L, 1001L, "exact60", 60.0);
        insertBullet(4L, 200001L, 1001L, "mid119", 119.5);
        insertBullet(5L, 200001L, 1001L, "exact120", 120.0);

        BulletWindowVO bucket0 = bulletWindows.getWindow(200001L, 0, null, null);
        assertEquals(0.0, bucket0.startTime());
        assertEquals(60.0, bucket0.endTime());
        assertEquals(List.of(1L, 2L), bucket0.items().stream().map(BulletItemVO::bulletId).toList());
        assertFalse(bucket0.hasMore());

        BulletWindowVO bucket1 = bulletWindows.getWindow(200001L, 1, null, null);
        assertEquals(60.0, bucket1.startTime());
        assertEquals(120.0, bucket1.endTime());
        assertEquals(List.of(3L, 4L), bucket1.items().stream().map(BulletItemVO::bulletId).toList());

        BulletWindowVO bucket2 = bulletWindows.getWindow(200001L, 2, null, null);
        assertEquals(120.0, bucket2.startTime());
        assertEquals(180.0, bucket2.endTime());
        assertEquals(List.of(5L), bucket2.items().stream().map(BulletItemVO::bulletId).toList());
    }

    @Test
    void shouldPaginateWithCursorAcrossMoreThan500ItemsIncludingPlaybackTimeTies() {
        // 构造 525 条弹幕，其中 #496-#505 拥有完全相同的 playback_time = 25.0，验证复合游标无重复无遗漏
        for (int i = 1; i <= 525; i++) {
            double playbackTime;
            if (i >= 496 && i <= 505) {
                playbackTime = 25.0;
            } else if (i < 496) {
                playbackTime = i * 0.05;
            } else {
                playbackTime = 25.0 + (i - 505) * 0.1;
            }
            insertBullet(1000L + i, 200001L, 1001L, "b-" + i, playbackTime);
        }

        BulletWindowVO page1 = bulletWindows.getWindow(200001L, 0, null, null);
        assertEquals(BulletWindows.DEFAULT_PAGE_SIZE, page1.items().size());
        assertTrue(page1.hasMore());
        assertNotNull(page1.nextAfterTime());
        assertNotNull(page1.nextAfterId());
        assertEquals(25.0, page1.nextAfterTime());
        assertEquals(1500L, page1.nextAfterId());

        BulletWindowVO page2 = bulletWindows.getWindow(
                200001L, 0, page1.nextAfterTime(), page1.nextAfterId());
        assertEquals(25, page2.items().size());
        assertFalse(page2.hasMore());
        assertNull(page2.nextAfterTime());
        assertNull(page2.nextAfterId());
        assertEquals(1501L, page2.items().get(0).bulletId());

        List<BulletItemVO> merged = new ArrayList<>();
        merged.addAll(page1.items());
        merged.addAll(page2.items());
        assertEquals(525, merged.size());

        Set<Long> seenIds = new HashSet<>();
        for (int i = 0; i < merged.size(); i++) {
            BulletItemVO current = merged.get(i);
            assertTrue(seenIds.add(current.bulletId()), "duplicate bulletId: " + current.bulletId());
            if (i > 0) {
                BulletItemVO prev = merged.get(i - 1);
                boolean ordered = prev.playbackTime() < current.playbackTime()
                        || (prev.playbackTime() == current.playbackTime() && prev.bulletId() < current.bulletId());
                assertTrue(ordered, "out-of-order item at index " + i);
            }
        }
        assertEquals(525, seenIds.size());
    }

    @Test
    void shouldHitVersionedRedisCacheWhenRevisionMatches() {
        Map<String, String> cacheStore = new HashMap<>();
        stubInMemoryRedis(cacheStore);

        insertBullet(7001L, 200001L, 1001L, "cached-bullet", 8.0);
        String expectedKey = RedisConstants.bulletWindowKey(200001L, 0);

        BulletWindowVO first = bulletWindows.getWindow(200001L, 0, null, null);
        assertEquals(1L, first.version());
        assertEquals(1, first.items().size());
        assertTrue(cacheStore.containsKey(expectedKey));
        verify(valueOps, times(1)).set(eq(expectedKey), anyString(), eq(RedisConstants.BULLET_WINDOW_CACHE_TTL));

        // 保持 bullet_revision 不变直接改动 DB，验证第二次读确实直接命中 Redis 缓存
        jdbcTemplate.update("DELETE FROM bullet WHERE bullet_id = 7001");

        BulletWindowVO second = bulletWindows.getWindow(200001L, 0, null, null);
        assertEquals(1L, second.version());
        assertEquals(1, second.items().size());
        assertEquals(7001L, second.items().get(0).bulletId());
        verify(valueOps, times(1)).set(eq(expectedKey), anyString(), eq(RedisConstants.BULLET_WINDOW_CACHE_TTL));
    }

    @Test
    void shouldRefreshCacheAfterBulletIngestionIncrementsRevision() {
        Map<String, String> cacheStore = new HashMap<>();
        stubInMemoryRedis(cacheStore);

        insertBullet(7101L, 200001L, 1001L, "initial", 5.0);
        String cacheKey = RedisConstants.bulletWindowKey(200001L, 0);

        BulletWindowVO v1 = bulletWindows.getWindow(200001L, 0, null, null);
        assertEquals(1L, v1.version());
        assertEquals(1, v1.items().size());

        // 通过真实入库服务写入第 2 条弹幕，使 bullet_revision 递增至 2
        DanmakuEvent event = new DanmakuEvent(
                7102L,
                200001L,
                1001L,
                "after-ingest",
                "#FFFFFF",
                12.5,
                Instant.parse("2026-01-01T00:00:00Z")
        );
        bulletIngestionService.persistBatch(List.of(event));

        BulletWindowVO v2 = bulletWindows.getWindow(200001L, 0, null, null);
        assertEquals(2L, v2.version());
        assertEquals(List.of(7101L, 7102L), v2.items().stream().map(BulletItemVO::bulletId).toList());
        verify(valueOps, times(2)).set(eq(cacheKey), anyString(), eq(RedisConstants.BULLET_WINDOW_CACHE_TTL));
    }

    @Test
    void shouldSkipStaleCacheWriteWhenRevisionChangesMidQuery() {
        insertBullet(7201L, 200001L, 1001L, "race-bullet", 4.0);

        BulletMapper wrappedMapper = mock(BulletMapper.class, AdditionalAnswers.delegatesTo(bulletMapper));
        AtomicBoolean bumpedMidQuery = new AtomicBoolean(false);
        doAnswer(invocation -> {
            Object result = bulletMapper.selectWindowFirstPage(
                    invocation.getArgument(0),
                    invocation.getArgument(1),
                    invocation.getArgument(2),
                    invocation.getArgument(3)
            );
            if (bumpedMidQuery.compareAndSet(false, true)) {
                jdbcTemplate.update("UPDATE video_stats SET bullet_revision = 99 WHERE video_id = 200001");
            }
            return result;
        }).when(wrappedMapper).selectWindowFirstPage(anyLong(), anyDouble(), anyDouble(), anyInt());

        BulletWindowsImpl racingService = new BulletWindowsImpl(wrappedMapper, stringRedisTemplate, objectMapper);
        BulletWindowVO result = racingService.getWindow(200001L, 0, null, null);

        assertTrue(bumpedMidQuery.get());
        assertEquals(1L, result.version());
        assertEquals(1, result.items().size());
        verify(valueOps, never()).set(anyString(), anyString(), any(Duration.class));
    }

    @Test
    void shouldDegradeGracefullyToMysqlWhenRedisGetOrSetThrows() {
        insertBullet(7301L, 200001L, 1001L, "db-fallback", 9.5);
        when(valueOps.get(anyString())).thenThrow(new RuntimeException("redis read unavailable"));
        doThrow(new RuntimeException("redis write unavailable"))
                .when(valueOps).set(anyString(), anyString(), any(Duration.class));

        BulletWindowVO result = bulletWindows.getWindow(200001L, 0, null, null);
        assertEquals(1, result.items().size());
        assertEquals("db-fallback", result.items().get(0).content());
    }

    @Test
    void shouldNotReadOrWriteCacheForCursorPageOrCustomLimit() {
        insertBullet(7401L, 200001L, 1001L, "a", 1.0);
        insertBullet(7402L, 200001L, 1001L, "b", 2.0);

        BulletWindowVO limited = bulletWindows.getWindow(200001L, 0, null, null, 1);
        assertEquals(1, limited.items().size());
        assertTrue(limited.hasMore());

        BulletWindowVO next = bulletWindows.getWindow(
                200001L, 0, limited.nextAfterTime(), limited.nextAfterId(), null);
        assertEquals(1, next.items().size());
        assertFalse(next.hasMore());

        verifyNoInteractions(valueOps);
    }

    @Test
    void shouldRejectInvalidParamsAndUnpublishedVideos() {
        BusinessException offlineEx = assertThrows(BusinessException.class,
                () -> bulletWindows.getWindow(200002L, 0, null, null));
        assertEquals(ErrorCode.NOT_FOUND_ERROR.getCode(), offlineEx.getCode());

        BusinessException deletedEx = assertThrows(BusinessException.class,
                () -> bulletWindows.getWindow(200003L, 0, null, null));
        assertEquals(ErrorCode.NOT_FOUND_ERROR.getCode(), deletedEx.getCode());

        BusinessException missingEx = assertThrows(BusinessException.class,
                () -> bulletWindows.getWindow(999999L, 0, null, null));
        assertEquals(ErrorCode.NOT_FOUND_ERROR.getCode(), missingEx.getCode());

        assertParamsError(() -> bulletWindows.getWindow(null, 0, null, null));
        assertParamsError(() -> bulletWindows.getWindow(0L, 0, null, null));
        assertParamsError(() -> bulletWindows.getWindow(200001L, -1, null, null));
        assertParamsError(() -> bulletWindows.getWindow(200001L, BulletWindows.MAX_BUCKET + 1, null, null));
        assertParamsError(() -> bulletWindows.getWindow(200001L, 0, 1.0, null));
        assertParamsError(() -> bulletWindows.getWindow(200001L, 0, null, 1L));
        assertParamsError(() -> bulletWindows.getWindow(200001L, 0, -0.1, 1L));
        assertParamsError(() -> bulletWindows.getWindow(200001L, 0, 60.0, 1L));
        assertParamsError(() -> bulletWindows.getWindow(200001L, 1, 10.0, 1L));
        assertParamsError(() -> bulletWindows.getWindow(200001L, 1, 59.999, 1L));
        assertParamsError(() -> bulletWindows.getWindow(200001L, 1, 120.0, 1L));
        assertParamsError(() -> bulletWindows.getWindow(200001L, 0, Double.NaN, 1L));
        assertParamsError(() -> bulletWindows.getWindow(200001L, 0, 1.0, 0L));
        assertParamsError(() -> bulletWindows.getWindow(200001L, 0, null, null, 0));
        assertParamsError(() -> bulletWindows.getWindow(200001L, 0, null, null, BulletWindows.MAX_PAGE_SIZE + 1));

        // 落在当前分段 [60.0, 120.0) 内的边界游标应允许查询
        insertBullet(7501L, 200001L, 1001L, "bucket1-start", 60.0);
        insertBullet(7502L, 200001L, 1001L, "bucket1-next", 70.0);
        BulletWindowVO inBucketCursor = bulletWindows.getWindow(200001L, 1, 60.0, 7501L, null);
        assertEquals(List.of(7502L), inBucketCursor.items().stream().map(BulletItemVO::bulletId).toList());
    }

    private void stubInMemoryRedis(Map<String, String> cacheStore) {
        when(valueOps.get(anyString())).thenAnswer(inv -> cacheStore.get(inv.getArgument(0, String.class)));
        doAnswer(inv -> {
            cacheStore.put(inv.getArgument(0, String.class), inv.getArgument(1, String.class));
            return null;
        }).when(valueOps).set(anyString(), anyString(), any(Duration.class));
    }

    private void insertBullet(long bulletId, long videoId, long userId, String content, double playbackTime) {
        Timestamp createTime = Timestamp.valueOf(LocalDateTime.ofInstant(
                Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC));
        jdbcTemplate.update(
                "INSERT INTO bullet (bullet_id, video_id, user_id, content, color, playback_time, like_count, create_time) "
                        + "VALUES (?, ?, ?, ?, '#FFFFFF', ?, 0, ?)",
                bulletId, videoId, userId, content, playbackTime, createTime
        );
    }

    private static void assertParamsError(Runnable action) {
        BusinessException ex = assertThrows(BusinessException.class, action::run);
        assertEquals(ErrorCode.PARAMS_ERROR.getCode(), ex.getCode());
    }
}
