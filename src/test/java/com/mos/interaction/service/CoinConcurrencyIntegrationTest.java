package com.mos.interaction.service;

import com.mos.testsupport.IntegrationTest;
import com.mos.common.BusinessException;
import com.mos.common.ErrorCode;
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
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest
@ActiveProfiles("test")
@TestPropertySource(properties = "mos.rate-limit.coin-per-minute=1000")
@IntegrationTest
class CoinConcurrencyIntegrationTest {

    @Autowired
    private CoinService coinService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void setUpTablesAndSeed() {
        jdbcTemplate.execute("""
                CREATE TABLE IF NOT EXISTS user_stats (
                    user_id                 BIGINT       NOT NULL PRIMARY KEY,
                    followers               BIGINT       NOT NULL DEFAULT 0,
                    following               BIGINT       NOT NULL DEFAULT 0,
                    video_count             BIGINT       NOT NULL DEFAULT 0,
                    coin_count              BIGINT       NOT NULL DEFAULT 0,
                    last_online_reward_date DATE,
                    create_time             TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
                    update_time             TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
                    is_delete               TINYINT      NOT NULL DEFAULT 0
                )
                """);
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
                CREATE TABLE IF NOT EXISTS coin (
                    coin_id     BIGINT       NOT NULL PRIMARY KEY,
                    user_id     BIGINT       NOT NULL,
                    video_id    BIGINT       NOT NULL,
                    amount      TINYINT      NOT NULL DEFAULT 1,
                    create_time TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
                    CONSTRAINT uk_coin_user_video UNIQUE (user_id, video_id)
                )
                """);

        cleanUpRows();
        jdbcTemplate.update("""
                INSERT INTO video (video_id, user_id, category_id, title, status, is_delete)
                VALUES (200001, 100009, 7, '并发投币测试视频1', ?, 0)
                """, VideoStatus.PUBLISHED.getCode());
        jdbcTemplate.update("""
                INSERT INTO video (video_id, user_id, category_id, title, status, is_delete)
                VALUES (200002, 100009, 7, '并发投币测试视频2', ?, 0)
                """, VideoStatus.PUBLISHED.getCode());
        jdbcTemplate.update("INSERT INTO video_stats (video_id, coin_count, is_delete) VALUES (200001, 0, 0)");
        jdbcTemplate.update("INSERT INTO video_stats (video_id, coin_count, is_delete) VALUES (200002, 0, 0)");
    }

    @AfterEach
    void tearDown() {
        RequestContextHolder.resetRequestAttributes();
        cleanUpRows();
    }

    @Test
    void concurrentCoinsAcrossTwoVideosWithSingleBalanceSucceedOnlyOnceAndRollBackLoser() throws Exception {
        jdbcTemplate.update("INSERT INTO user_stats (user_id, coin_count, is_delete) VALUES (100001, 1, 0)");

        AtomicInteger successCount = new AtomicInteger();
        AtomicInteger insufficientBalanceCount = new AtomicInteger();
        AtomicInteger unexpectedCount = new AtomicInteger();

        List<Callable<Void>> tasks = List.of(
                () -> coinTask(100001L, 200001L, successCount, insufficientBalanceCount, unexpectedCount),
                () -> coinTask(100001L, 200002L, successCount, insufficientBalanceCount, unexpectedCount)
        );
        runAllSimultaneously(tasks);

        assertEquals(1, successCount.get());
        assertEquals(1, insufficientBalanceCount.get());
        assertEquals(0, unexpectedCount.get());
        assertEquals(0L, jdbcTemplate.queryForObject("SELECT coin_count FROM user_stats WHERE user_id = 100001", Long.class));
        assertEquals(1, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM coin", Integer.class));
        assertEquals(1L, jdbcTemplate.queryForObject("SELECT SUM(coin_count) FROM video_stats", Long.class));
    }

    @Test
    void hundredConcurrentCoinsOnSameVideoSucceedOnlyOnce() throws Exception {
        jdbcTemplate.update("INSERT INTO user_stats (user_id, coin_count, is_delete) VALUES (100001, 100, 0)");

        AtomicInteger successCount = new AtomicInteger();
        AtomicInteger conflictCount = new AtomicInteger();
        AtomicInteger unexpectedCount = new AtomicInteger();

        List<Callable<Void>> tasks = new ArrayList<>(100);
        for (int i = 0; i < 100; i++) {
            tasks.add(() -> {
                bindCurrentUser(100001L);
                try {
                    VideoActionRequest req = new VideoActionRequest();
                    req.setVideoId(200001L);
                    coinService.coinVideo(req);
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
        }
        runAllSimultaneously(tasks);

        assertEquals(1, successCount.get());
        assertEquals(99, conflictCount.get());
        assertEquals(0, unexpectedCount.get());
        assertEquals(99L, jdbcTemplate.queryForObject("SELECT coin_count FROM user_stats WHERE user_id = 100001", Long.class));
        assertEquals(1, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM coin", Integer.class));
        assertEquals(1L, jdbcTemplate.queryForObject("SELECT coin_count FROM video_stats WHERE video_id = 200001", Long.class));
    }

    private Void coinTask(
            long userId,
            long videoId,
            AtomicInteger successCount,
            AtomicInteger insufficientCount,
            AtomicInteger unexpectedCount) {
        bindCurrentUser(userId);
        try {
            VideoActionRequest req = new VideoActionRequest();
            req.setVideoId(videoId);
            coinService.coinVideo(req);
            successCount.incrementAndGet();
        } catch (BusinessException ex) {
            if (ex.getCode() == ErrorCode.OPERATION_ERROR.getCode()) {
                insufficientCount.incrementAndGet();
            } else {
                unexpectedCount.incrementAndGet();
            }
        } finally {
            RequestContextHolder.resetRequestAttributes();
        }
        return null;
    }

    private void runAllSimultaneously(List<Callable<Void>> tasks) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(tasks.size());
        CountDownLatch ready = new CountDownLatch(tasks.size());
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Void>> futures = new ArrayList<>(tasks.size());
        try {
            for (Callable<Void> task : tasks) {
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

    private void cleanUpRows() {
        jdbcTemplate.execute("DELETE FROM coin");
        jdbcTemplate.execute("DELETE FROM user_stats");
        jdbcTemplate.execute("DELETE FROM video_stats");
        jdbcTemplate.execute("DELETE FROM video");
    }

    private void bindCurrentUser(long userId) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setAttribute(CurrentUser.REQUEST_USER_ID_ATTR, userId);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }
}
