package com.mos.interaction.service;

import com.mos.testsupport.AbstractMySqlIntegrationTest;
import com.mos.testsupport.IntegrationTest;
import com.mos.common.BusinessException;
import com.mos.common.ErrorCode;
import com.mos.interaction.model.dto.VideoActionRequest;
import com.mos.interaction.model.vo.TripleActionVO;
import com.mos.security.CurrentUser;
import com.mos.video.model.enums.VideoStatus;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@IntegrationTest
class TripleActionIntegrationTest extends AbstractMySqlIntegrationTest {

    @Autowired
    private TripleActionService tripleActionService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void setUpTablesAndSeed() {
        cleanUpRows();
        jdbcTemplate.update("""
                INSERT INTO video (video_id, user_id, category_id, title, status, is_delete)
                VALUES (200001, 100009, 7, '三连测试视频', ?, 0)
                """, VideoStatus.PUBLISHED.getCode());
        jdbcTemplate.update("INSERT INTO video_stats (video_id, like_count, coin_count, favorite_count, is_delete) VALUES (200001, 0, 0, 0, 0)");
    }

    @AfterEach
    void tearDown() {
        RequestContextHolder.resetRequestAttributes();
        cleanUpRows();
    }

    @Test
    void tripleActionIsIdempotentAcrossRepeatedCalls() {
        jdbcTemplate.update("INSERT INTO user_stats (user_id, coin_count, is_delete) VALUES (100001, 5, 0)");
        bindCurrentUser(100001L);

        VideoActionRequest req = new VideoActionRequest();
        req.setVideoId(200001L);

        TripleActionVO first = tripleActionService.tripleAction(req);
        assertTrue(first.isLiked() && first.isFavorited() && first.isCoined());
        assertEquals("一键三连成功", first.getMessage());

        TripleActionVO second = tripleActionService.tripleAction(req);
        assertEquals(first.getLikeId(), second.getLikeId());
        assertEquals(first.getFavoriteId(), second.getFavoriteId());
        assertTrue(second.isCoined());

        assertEquals(4L, jdbcTemplate.queryForObject("SELECT coin_count FROM user_stats WHERE user_id = 100001", Long.class));
        assertEquals(1, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM video_like", Integer.class));
        assertEquals(1, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM favorite", Integer.class));
        assertEquals(1, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM coin", Integer.class));
        assertEquals(1L, jdbcTemplate.queryForObject("SELECT like_count FROM video_stats WHERE video_id = 200001", Long.class));
        assertEquals(1L, jdbcTemplate.queryForObject("SELECT favorite_count FROM video_stats WHERE video_id = 200001", Long.class));
        assertEquals(1L, jdbcTemplate.queryForObject("SELECT coin_count FROM video_stats WHERE video_id = 200001", Long.class));
    }

    @Test
    void completesLikeAndFavoriteWhenUserHasZeroCoins() {
        jdbcTemplate.update("INSERT INTO user_stats (user_id, coin_count, is_delete) VALUES (100001, 0, 0)");
        bindCurrentUser(100001L);

        VideoActionRequest req = new VideoActionRequest();
        req.setVideoId(200001L);
        TripleActionVO vo = tripleActionService.tripleAction(req);

        assertTrue(vo.isLiked());
        assertTrue(vo.isFavorited());
        assertFalse(vo.isCoined());
        assertEquals("硬币余额不足，已完成点赞和收藏", vo.getMessage());
        assertEquals(1L, jdbcTemplate.queryForObject("SELECT like_count FROM video_stats WHERE video_id = 200001", Long.class));
        assertEquals(1L, jdbcTemplate.queryForObject("SELECT favorite_count FROM video_stats WHERE video_id = 200001", Long.class));
        assertEquals(0L, jdbcTemplate.queryForObject("SELECT coin_count FROM video_stats WHERE video_id = 200001", Long.class));
        assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM coin", Integer.class));
    }

    @Test
    void rollsBackAllWritesWhenStatsUpdateFails() {
        jdbcTemplate.update("INSERT INTO user_stats (user_id, coin_count, is_delete) VALUES (100001, 5, 0)");
        jdbcTemplate.execute("DELETE FROM video_stats WHERE video_id = 200001");
        bindCurrentUser(100001L);

        VideoActionRequest req = new VideoActionRequest();
        req.setVideoId(200001L);

        BusinessException ex = assertThrows(BusinessException.class, () -> tripleActionService.tripleAction(req));
        assertEquals(ErrorCode.SYSTEM_ERROR.getCode(), ex.getCode());
        assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM video_like", Integer.class));
        assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM favorite", Integer.class));
        assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM coin", Integer.class));
        assertEquals(5L, jdbcTemplate.queryForObject("SELECT coin_count FROM user_stats WHERE user_id = 100001", Long.class));
    }

    @Test
    void concurrentTripleActionsProduceSingleRecordsAndSingleDeduction() throws Exception {
        jdbcTemplate.update("INSERT INTO user_stats (user_id, coin_count, is_delete) VALUES (100001, 10, 0)");

        int threads = 20;
        AtomicInteger successCount = new AtomicInteger();
        AtomicInteger errorCount = new AtomicInteger();

        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Void>> futures = new ArrayList<>(threads);
        try {
            for (int i = 0; i < threads; i++) {
                Callable<Void> task = () -> {
                    ready.countDown();
                    start.await(10, TimeUnit.SECONDS);
                    bindCurrentUser(100001L);
                    try {
                        VideoActionRequest req = new VideoActionRequest();
                        req.setVideoId(200001L);
                        TripleActionVO vo = tripleActionService.tripleAction(req);
                        if (vo.isLiked() && vo.isFavorited() && vo.isCoined()) {
                            successCount.incrementAndGet();
                        } else {
                            errorCount.incrementAndGet();
                        }
                    } catch (Exception ex) {
                        errorCount.incrementAndGet();
                    } finally {
                        RequestContextHolder.resetRequestAttributes();
                    }
                    return null;
                };
                futures.add(pool.submit(task));
            }
            assertTrue(ready.await(10, TimeUnit.SECONDS));
            start.countDown();
            for (Future<Void> future : futures) {
                future.get(30, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }

        assertEquals(threads, successCount.get());
        assertEquals(0, errorCount.get());
        assertEquals(9L, jdbcTemplate.queryForObject("SELECT coin_count FROM user_stats WHERE user_id = 100001", Long.class));
        assertEquals(1, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM video_like", Integer.class));
        assertEquals(1, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM favorite", Integer.class));
        assertEquals(1, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM coin", Integer.class));
        assertEquals(1L, jdbcTemplate.queryForObject("SELECT like_count FROM video_stats WHERE video_id = 200001", Long.class));
        assertEquals(1L, jdbcTemplate.queryForObject("SELECT favorite_count FROM video_stats WHERE video_id = 200001", Long.class));
        assertEquals(1L, jdbcTemplate.queryForObject("SELECT coin_count FROM video_stats WHERE video_id = 200001", Long.class));
    }

    private void cleanUpRows() {
        jdbcTemplate.execute("DELETE FROM coin");
        jdbcTemplate.execute("DELETE FROM favorite");
        jdbcTemplate.execute("DELETE FROM video_like");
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
