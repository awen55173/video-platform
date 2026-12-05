package com.mos.interaction.service;

import com.mos.testsupport.IntegrationTest;
import com.mos.common.BusinessException;
import com.mos.common.ErrorCode;
import com.mos.interaction.model.dto.CancelVideoActionRequest;
import com.mos.interaction.model.dto.VideoActionRequest;
import com.mos.security.CurrentUser;
import com.mos.video.model.enums.VideoStatus;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest
@ActiveProfiles("test")
@TestPropertySource(properties = "mos.rate-limit.favorite-per-minute=1000")
@IntegrationTest
class FavoriteConcurrencyIntegrationTest {

    private static final int CONCURRENT_THREADS = 100;

    @Autowired
    private FavoriteService favoriteService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void setUpTablesAndSeed() {
        jdbcTemplate.execute("""
                CREATE TABLE IF NOT EXISTS video (
                    video_id    BIGINT        NOT NULL PRIMARY KEY,
                    user_id     BIGINT        NOT NULL,
                    category_id INT           NOT NULL DEFAULT 0,
                    title       VARCHAR(255)  NOT NULL DEFAULT '',
                    cover_url   VARCHAR(2048) NOT NULL DEFAULT '',
                    file_url    VARCHAR(2048) NOT NULL DEFAULT '',
                    type        TINYINT       NOT NULL DEFAULT 0,
                    duration    DOUBLE        NOT NULL DEFAULT 0,
                    tags        VARCHAR(2048) NOT NULL DEFAULT '[]',
                    description VARCHAR(4096) NOT NULL DEFAULT '',
                    status      TINYINT       NOT NULL DEFAULT 0,
                    create_time TIMESTAMP(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
                    update_time TIMESTAMP(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
                    is_delete   TINYINT       NOT NULL DEFAULT 0
                )
                """);
        jdbcTemplate.execute("""
                CREATE TABLE IF NOT EXISTS video_stats (
                    video_id        BIGINT       NOT NULL PRIMARY KEY,
                    view_count      BIGINT       NOT NULL DEFAULT 0,
                    like_count      BIGINT       NOT NULL DEFAULT 0,
                    coin_count      BIGINT       NOT NULL DEFAULT 0,
                    favorite_count  BIGINT       NOT NULL DEFAULT 0,
                    comment_count   BIGINT       NOT NULL DEFAULT 0,
                    bullet_count    BIGINT       NOT NULL DEFAULT 0,
                    bullet_revision BIGINT       NOT NULL DEFAULT 0,
                    create_time     TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
                    update_time     TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
                    is_delete       TINYINT      NOT NULL DEFAULT 0
                )
                """);
        jdbcTemplate.execute("""
                CREATE TABLE IF NOT EXISTS favorite (
                    favorite_id BIGINT       NOT NULL PRIMARY KEY,
                    user_id     BIGINT       NOT NULL,
                    video_id    BIGINT       NOT NULL,
                    create_time TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
                    CONSTRAINT uk_favorite_user_video UNIQUE (user_id, video_id)
                )
                """);

        cleanUpRows();
        jdbcTemplate.update("""
                INSERT INTO video (video_id, user_id, category_id, title, status, is_delete)
                VALUES (200001, 100009, 7, '并发收藏测试视频', ?, 0)
                """, VideoStatus.PUBLISHED.getCode());
        jdbcTemplate.update("""
                INSERT INTO video_stats (video_id, favorite_count, is_delete)
                VALUES (200001, 0, 0)
                """);
    }

    @AfterEach
    void tearDown() {
        RequestContextHolder.resetRequestAttributes();
        cleanUpRows();
    }

    @Test
    void hundredConcurrentFavoritesSucceedOnlyOnceAndIncrementCountByOne() throws Exception {
        AtomicInteger successCount = new AtomicInteger();
        AtomicInteger conflictCount = new AtomicInteger();
        AtomicInteger unexpectedCount = new AtomicInteger();

        runConcurrently(CONCURRENT_THREADS, () -> {
            bindCurrentUser(100001L);
            try {
                VideoActionRequest request = new VideoActionRequest();
                request.setVideoId(200001L);
                favoriteService.favoriteVideo(request);
                successCount.incrementAndGet();
            } catch (BusinessException ex) {
                if (ex.getCode() == ErrorCode.CONFLICT_ERROR.getCode()) {
                    conflictCount.incrementAndGet();
                } else {
                    unexpectedCount.incrementAndGet();
                }
            } finally {
                RequestContextHolder.resetRequestAttributes();
            }
            return null;
        });

        assertEquals(1, successCount.get());
        assertEquals(99, conflictCount.get());
        assertEquals(0, unexpectedCount.get());
        assertEquals(1, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM favorite", Integer.class));
        assertEquals(1L, jdbcTemplate.queryForObject("SELECT favorite_count FROM video_stats WHERE video_id = 200001", Long.class));
    }

    @Test
    void hundredConcurrentCancelFavoritesSucceedOnlyOnceAndNeverGoNegative() throws Exception {
        bindCurrentUser(100001L);
        VideoActionRequest favoriteReq = new VideoActionRequest();
        favoriteReq.setVideoId(200001L);
        Long favoriteId = favoriteService.favoriteVideo(favoriteReq);
        assertNotNull(favoriteId);
        RequestContextHolder.resetRequestAttributes();

        AtomicInteger successCount = new AtomicInteger();
        AtomicInteger notFoundCount = new AtomicInteger();
        AtomicInteger unexpectedCount = new AtomicInteger();

        runConcurrently(CONCURRENT_THREADS, () -> {
            bindCurrentUser(100001L);
            try {
                CancelVideoActionRequest cancelReq = new CancelVideoActionRequest();
                cancelReq.setId(favoriteId);
                cancelReq.setVideoId(200001L);
                favoriteService.cancelFavoriteVideo(cancelReq);
                successCount.incrementAndGet();
            } catch (BusinessException ex) {
                if (ex.getCode() == ErrorCode.NOT_FOUND_ERROR.getCode()) {
                    notFoundCount.incrementAndGet();
                } else {
                    unexpectedCount.incrementAndGet();
                }
            } finally {
                RequestContextHolder.resetRequestAttributes();
            }
            return null;
        });

        assertEquals(1, successCount.get());
        assertEquals(99, notFoundCount.get());
        assertEquals(0, unexpectedCount.get());
        assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM favorite", Integer.class));
        assertEquals(0L, jdbcTemplate.queryForObject("SELECT favorite_count FROM video_stats WHERE video_id = 200001", Long.class));
    }

    @Test
    void cannotCancelAnotherUsersFavorite() {
        bindCurrentUser(100001L);
        VideoActionRequest favoriteReq = new VideoActionRequest();
        favoriteReq.setVideoId(200001L);
        Long favoriteId = favoriteService.favoriteVideo(favoriteReq);
        RequestContextHolder.resetRequestAttributes();

        bindCurrentUser(100002L);
        CancelVideoActionRequest cancelReq = new CancelVideoActionRequest();
        cancelReq.setId(favoriteId);
        cancelReq.setVideoId(200001L);

        BusinessException ex = assertThrows(BusinessException.class, () -> favoriteService.cancelFavoriteVideo(cancelReq));
        assertEquals(ErrorCode.NO_AUTH_ERROR.getCode(), ex.getCode());
        assertEquals(1, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM favorite", Integer.class));
        assertEquals(1L, jdbcTemplate.queryForObject("SELECT favorite_count FROM video_stats WHERE video_id = 200001", Long.class));
    }

    private void cleanUpRows() {
        jdbcTemplate.execute("DELETE FROM favorite");
        jdbcTemplate.execute("DELETE FROM video_stats");
        jdbcTemplate.execute("DELETE FROM video");
    }

    private void bindCurrentUser(long userId) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setAttribute(CurrentUser.REQUEST_USER_ID_ATTR, userId);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

    private void runConcurrently(int threads, Callable<Void> task) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Void>> futures = new ArrayList<>(threads);
        try {
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    start.await(10, TimeUnit.SECONDS);
                    return task.call();
                }));
            }
            assertTrue(ready.await(10, TimeUnit.SECONDS));
            start.countDown();
            for (Future<Void> future : futures) {
                future.get(30, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }
    }
}
