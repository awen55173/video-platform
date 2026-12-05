package com.mos.video.service;

import com.mos.testsupport.IntegrationTest;
import com.mos.common.BusinessException;
import com.mos.common.ErrorCode;
import com.mos.security.CurrentUser;
import com.mos.video.model.dto.WatchHistoryReportRequest;
import com.mos.video.model.enums.VideoStatus;
import com.mos.video.model.vo.WatchHistoryPageVO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest
@ActiveProfiles("test")
@IntegrationTest
class WatchHistoryIntegrationTest {

    @Autowired
    private WatchHistoryService watchHistoryService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void setUpTablesAndSeed() {
        jdbcTemplate.execute("""
                CREATE TABLE IF NOT EXISTS `user` (
                    user_id     BIGINT        NOT NULL PRIMARY KEY,
                    phone       VARCHAR(32)   NULL,
                    email       VARCHAR(128)  NULL,
                    password    VARCHAR(255)  NOT NULL DEFAULT '',
                    nickname    VARCHAR(64)   NOT NULL DEFAULT '',
                    avatar      VARCHAR(2048) NOT NULL DEFAULT '',
                    gender      TINYINT       NOT NULL DEFAULT 0,
                    description VARCHAR(1024) NOT NULL DEFAULT '',
                    state       VARCHAR(32)   NOT NULL DEFAULT 'normal',
                    role        VARCHAR(32)   NOT NULL DEFAULT 'user',
                    create_time TIMESTAMP(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
                    update_time TIMESTAMP(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
                    is_delete   TINYINT       NOT NULL DEFAULT 0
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
                CREATE TABLE IF NOT EXISTS user_video_history (
                    user_id          BIGINT       NOT NULL,
                    video_id         BIGINT       NOT NULL,
                    position_seconds DOUBLE       NOT NULL DEFAULT 0,
                    watched_at       TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
                    PRIMARY KEY (user_id, video_id)
                )
                """);

        jdbcTemplate.execute("DELETE FROM user_video_history");
        jdbcTemplate.execute("DELETE FROM video_stats");
        jdbcTemplate.execute("DELETE FROM video");
        jdbcTemplate.execute("DELETE FROM `user`");

        jdbcTemplate.update(
                "INSERT INTO `user` (user_id, nickname, avatar, is_delete) VALUES (?, ?, ?, 0)",
                1001L, "UP主甲", "/media/u1.png");
        jdbcTemplate.update(
                "INSERT INTO video (video_id, user_id, category_id, title, cover_url, duration, status, is_delete) "
                        + "VALUES (2001, 1001, 1, '已发布视频1', '/media/c1.png', 100.0, ?, 0)",
                VideoStatus.PUBLISHED.getCode());
        jdbcTemplate.update(
                "INSERT INTO video (video_id, user_id, category_id, title, cover_url, duration, status, is_delete) "
                        + "VALUES (2002, 1001, 1, '已发布视频2', '/media/c2.png', 60.0, ?, 0)",
                VideoStatus.PUBLISHED.getCode());
        jdbcTemplate.update(
                "INSERT INTO video (video_id, user_id, category_id, title, cover_url, duration, status, is_delete) "
                        + "VALUES (2003, 1001, 1, '已下架视频3', '/media/c3.png', 50.0, ?, 0)",
                VideoStatus.OFFLINE.getCode());
        jdbcTemplate.update("INSERT INTO video_stats (video_id, view_count) VALUES (2001, 500), (2002, 120)");
    }

    @AfterEach
    void tearDown() {
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    void upsertsProgressValidatesBoundsFiltersUnpublishedAndIsolatesUsers() throws Exception {
        authenticateAs(20001L);

        // 1. 合法/非法进度校验与 1 秒误差截断
        assertEquals(ErrorCode.PARAMS_ERROR.getCode(),
                assertThrows(BusinessException.class,
                        () -> watchHistoryService.reportProgress(req(2001L, Double.NaN))).getCode());
        assertEquals(ErrorCode.PARAMS_ERROR.getCode(),
                assertThrows(BusinessException.class,
                        () -> watchHistoryService.reportProgress(req(2001L, -1.0))).getCode());
        assertEquals(ErrorCode.PARAMS_ERROR.getCode(),
                assertThrows(BusinessException.class,
                        () -> watchHistoryService.reportProgress(req(2001L, 101.5))).getCode());
        assertEquals(ErrorCode.NOT_FOUND_ERROR.getCode(),
                assertThrows(BusinessException.class,
                        () -> watchHistoryService.reportProgress(req(2003L, 10.0))).getCode());

        // 重复观看同一视频 2001：第 1 次 35.0s，第 2 次 100.5s（1 秒容差内截断为 100.0s），表中仍仅 1 条记录
        watchHistoryService.reportProgress(req(2001L, 35.0));
        Thread.sleep(20L);
        watchHistoryService.reportProgress(req(2001L, 100.5));
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM user_video_history WHERE user_id = 20001 AND video_id = 2001", Integer.class));
        assertEquals(100.0, jdbcTemplate.queryForObject(
                "SELECT position_seconds FROM user_video_history WHERE user_id = 20001 AND video_id = 2001", Double.class));

        // 观看视频 2002，并直接插入一条后续下架的视频 2003 历史记录验证列表过滤
        Thread.sleep(20L);
        watchHistoryService.reportProgress(req(2002L, 18.0));
        jdbcTemplate.update(
                "INSERT INTO user_video_history (user_id, video_id, position_seconds) VALUES (20001, 2003, 12.0)");

        WatchHistoryPageVO page1 = watchHistoryService.listHistory(1, 1);
        assertTrue(page1.isHasMore());
        assertEquals(1, page1.getItems().size());
        assertEquals(2002L, page1.getItems().get(0).getVideoId());
        assertEquals(18.0, page1.getItems().get(0).getPositionSeconds());

        WatchHistoryPageVO page2 = watchHistoryService.listHistory(2, 1);
        assertFalse(page2.isHasMore());
        assertEquals(1, page2.getItems().size());
        assertEquals(2001L, page2.getItems().get(0).getVideoId());
        assertEquals(500L, page2.getItems().get(0).getViewCount());

        // 2. 隐私隔离：用户 20002 看不到、也删不动用户 20001 的记录
        authenticateAs(20002L);
        watchHistoryService.reportProgress(req(2001L, 5.0));
        WatchHistoryPageVO otherHistory = watchHistoryService.listHistory(1, 20);
        assertEquals(1, otherHistory.getItems().size());
        assertEquals(5.0, otherHistory.getItems().get(0).getPositionSeconds());

        watchHistoryService.deleteHistoryItem(2002L);
        watchHistoryService.clearHistory();
        assertEquals(0, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM user_video_history WHERE user_id = 20002", Integer.class));

        // 用户 20001 的记录完好无损，并测试单删与清空
        authenticateAs(20001L);
        assertEquals(2, watchHistoryService.listHistory(1, 20).getItems().size());
        watchHistoryService.deleteHistoryItem(2001L);
        assertEquals(1, watchHistoryService.listHistory(1, 20).getItems().size());
        watchHistoryService.clearHistory();
        assertEquals(0, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM user_video_history WHERE user_id = 20001", Integer.class));
    }

    private static WatchHistoryReportRequest req(long videoId, double positionSeconds) {
        WatchHistoryReportRequest req = new WatchHistoryReportRequest();
        req.setVideoId(videoId);
        req.setPositionSeconds(positionSeconds);
        return req;
    }

    private static void authenticateAs(long userId) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setAttribute(CurrentUser.REQUEST_USER_ID_ATTR, userId);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }
}
