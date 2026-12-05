package com.mos.user.service;

import com.mos.testsupport.IntegrationTest;
import com.mos.common.BusinessException;
import com.mos.common.ErrorCode;
import com.mos.common.PageResult;
import com.mos.security.CurrentUser;
import com.mos.user.model.dto.FollowRequest;
import com.mos.user.model.vo.UserProfileVO;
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
@TestPropertySource(properties = "mos.rate-limit.follow-per-minute=1000")
@IntegrationTest
class FollowConcurrencyIntegrationTest {

    private static final int CONCURRENT_THREADS = 50;

    @Autowired
    private FollowService followService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void setUpTablesAndSeed() {
        jdbcTemplate.execute("""
                CREATE TABLE IF NOT EXISTS `user` (
                    user_id     BIGINT       NOT NULL PRIMARY KEY,
                    phone       VARCHAR(20),
                    email       VARCHAR(128),
                    password    VARCHAR(255) NOT NULL DEFAULT '',
                    nickname    VARCHAR(64)  NOT NULL DEFAULT '',
                    avatar      VARCHAR(512) NOT NULL DEFAULT '',
                    gender      TINYINT      NOT NULL DEFAULT 0,
                    description VARCHAR(512) NOT NULL DEFAULT '',
                    state       VARCHAR(32)  NOT NULL DEFAULT 'normal',
                    role        VARCHAR(32)  NOT NULL DEFAULT 'user',
                    create_time TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
                    update_time TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
                    is_delete   TINYINT      NOT NULL DEFAULT 0
                )
                """);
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
                CREATE TABLE IF NOT EXISTS follow (
                    follow_id   BIGINT       NOT NULL PRIMARY KEY,
                    follower_id BIGINT       NOT NULL,
                    followee_id BIGINT       NOT NULL,
                    create_time TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
                    CONSTRAINT uk_follow_pair UNIQUE (follower_id, followee_id)
                )
                """);

        cleanUpRows();
        jdbcTemplate.update("INSERT INTO `user` (user_id, nickname, is_delete) VALUES (100001, '粉丝甲', 0)");
        jdbcTemplate.update("INSERT INTO `user` (user_id, nickname, is_delete) VALUES (100002, 'UP主乙', 0)");
        jdbcTemplate.update("INSERT INTO user_stats (user_id, followers, following, is_delete) VALUES (100001, 0, 0, 0)");
        jdbcTemplate.update("INSERT INTO user_stats (user_id, followers, following, is_delete) VALUES (100002, 0, 0, 0)");
    }

    @AfterEach
    void tearDown() {
        RequestContextHolder.resetRequestAttributes();
        cleanUpRows();
    }

    @Test
    void concurrentFollowAndCancelFollowMaintainConsistentStatsAndLists() throws Exception {
        AtomicInteger followSuccess = new AtomicInteger();
        AtomicInteger followConflict = new AtomicInteger();
        AtomicInteger followUnexpected = new AtomicInteger();

        runConcurrently(CONCURRENT_THREADS, () -> {
            bindCurrentUser(100001L);
            try {
                FollowRequest req = new FollowRequest();
                req.setFolloweeId(100002L);
                followService.follow(req);
                followSuccess.incrementAndGet();
            } catch (BusinessException ex) {
                if (ex.getCode() == ErrorCode.CONFLICT_ERROR.getCode()) {
                    followConflict.incrementAndGet();
                } else {
                    followUnexpected.incrementAndGet();
                }
            } finally {
                RequestContextHolder.resetRequestAttributes();
            }
            return null;
        });

        assertEquals(1, followSuccess.get());
        assertEquals(CONCURRENT_THREADS - 1, followConflict.get());
        assertEquals(0, followUnexpected.get());
        assertEquals(1L, jdbcTemplate.queryForObject("SELECT following FROM user_stats WHERE user_id = 100001", Long.class));
        assertEquals(1L, jdbcTemplate.queryForObject("SELECT followers FROM user_stats WHERE user_id = 100002", Long.class));

        PageResult<UserProfileVO> focus = followService.listFocus(100001L, 1, 20);
        assertEquals(1L, focus.getTotal());
        assertEquals("UP主乙", focus.getRecords().get(0).getNickname());

        PageResult<UserProfileVO> fans = followService.listFans(100002L, 1, 20);
        assertEquals(1L, fans.getTotal());
        assertEquals("粉丝甲", fans.getRecords().get(0).getNickname());

        AtomicInteger cancelSuccess = new AtomicInteger();
        AtomicInteger cancelNotFound = new AtomicInteger();
        AtomicInteger cancelUnexpected = new AtomicInteger();

        runConcurrently(CONCURRENT_THREADS, () -> {
            bindCurrentUser(100001L);
            try {
                FollowRequest req = new FollowRequest();
                req.setFolloweeId(100002L);
                followService.cancelFollow(req);
                cancelSuccess.incrementAndGet();
            } catch (BusinessException ex) {
                if (ex.getCode() == ErrorCode.NOT_FOUND_ERROR.getCode()) {
                    cancelNotFound.incrementAndGet();
                } else {
                    cancelUnexpected.incrementAndGet();
                }
            } finally {
                RequestContextHolder.resetRequestAttributes();
            }
            return null;
        });

        assertEquals(1, cancelSuccess.get());
        assertEquals(CONCURRENT_THREADS - 1, cancelNotFound.get());
        assertEquals(0, cancelUnexpected.get());
        assertEquals(0L, jdbcTemplate.queryForObject("SELECT following FROM user_stats WHERE user_id = 100001", Long.class));
        assertEquals(0L, jdbcTemplate.queryForObject("SELECT followers FROM user_stats WHERE user_id = 100002", Long.class));
        assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM follow", Integer.class));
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

    private void cleanUpRows() {
        jdbcTemplate.execute("DELETE FROM follow");
        jdbcTemplate.execute("DELETE FROM user_stats");
        jdbcTemplate.execute("DELETE FROM `user`");
    }

    private void bindCurrentUser(long userId) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setAttribute(CurrentUser.REQUEST_USER_ID_ATTR, userId);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }
}
