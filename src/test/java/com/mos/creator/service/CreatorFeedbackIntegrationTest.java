package com.mos.creator.service;

import com.mos.testsupport.IntegrationTest;
import com.mos.common.BusinessException;
import com.mos.common.ErrorCode;
import com.mos.creator.model.vo.CreatorFeedbackItemVO;
import com.mos.creator.model.vo.CreatorPageVO;
import com.mos.danmaku.model.event.DanmakuEvent;
import com.mos.danmaku.model.vo.BulletWindowVO;
import com.mos.danmaku.service.BulletIngestionService;
import com.mos.danmaku.service.BulletIngestionService.BatchPersistResult;
import com.mos.danmaku.service.BulletWindows;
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
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest
@ActiveProfiles("test")
@IntegrationTest
class CreatorFeedbackIntegrationTest {

    @Autowired
    private CreatorFeedbackService creatorFeedbackService;

    @Autowired
    private BulletIngestionService bulletIngestionService;

    @Autowired
    private BulletWindows bulletWindows;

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
                CREATE TABLE IF NOT EXISTS comment (
                    comment_id       BIGINT        NOT NULL PRIMARY KEY,
                    video_id         BIGINT        NOT NULL,
                    user_id          BIGINT        NOT NULL,
                    parent_id        BIGINT        NOT NULL DEFAULT 0,
                    root_id          BIGINT        NOT NULL DEFAULT 0,
                    reply_to_user_id BIGINT        NOT NULL DEFAULT 0,
                    content          VARCHAR(4096) NOT NULL DEFAULT '',
                    like_count       BIGINT        NOT NULL DEFAULT 0,
                    create_time      TIMESTAMP(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
                    update_time      TIMESTAMP(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
                    is_delete        TINYINT       NOT NULL DEFAULT 0
                )
                """);
        jdbcTemplate.execute("""
                CREATE TABLE IF NOT EXISTS bullet (
                    bullet_id     BIGINT       NOT NULL PRIMARY KEY,
                    video_id      BIGINT       NOT NULL,
                    user_id       BIGINT       NOT NULL,
                    content       VARCHAR(512) NOT NULL DEFAULT '',
                    color         VARCHAR(32)  NOT NULL DEFAULT '#FFFFFF',
                    playback_time DOUBLE       NOT NULL DEFAULT 0,
                    like_count    BIGINT       NOT NULL DEFAULT 0,
                    create_time   TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3)
                )
                """);
        jdbcTemplate.execute("""
                CREATE TABLE IF NOT EXISTS deleted_bullet (
                    bullet_id    BIGINT       NOT NULL PRIMARY KEY,
                    video_id     BIGINT       NOT NULL,
                    user_id      BIGINT       NOT NULL,
                    payload_hash VARCHAR(64)  NOT NULL,
                    deleted_at   TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3)
                )
                """);

        jdbcTemplate.execute("DELETE FROM deleted_bullet");
        jdbcTemplate.execute("DELETE FROM bullet");
        jdbcTemplate.execute("DELETE FROM comment");
        jdbcTemplate.execute("DELETE FROM video_stats");
        jdbcTemplate.execute("DELETE FROM video");
        jdbcTemplate.execute("DELETE FROM `user`");

        jdbcTemplate.update(
                "INSERT INTO `user` (user_id, nickname, avatar, is_delete) VALUES (?, ?, ?, 0)",
                1001L, "创作者A", "/media/a.png");
        jdbcTemplate.update(
                "INSERT INTO `user` (user_id, nickname, avatar, is_delete) VALUES (?, ?, ?, 0)",
                1002L, "观众B", "/media/b.png");

        // 视频 2001 归属 1001，视频 2002 归属 1002，视频 2003 归属 1001 但已删除
        jdbcTemplate.update(
                "INSERT INTO video (video_id, user_id, title, status, is_delete) VALUES (?, ?, ?, ?, 0)",
                2001L, 1001L, "A的视频", VideoStatus.PUBLISHED.getCode());
        jdbcTemplate.update(
                "INSERT INTO video (video_id, user_id, title, status, is_delete) VALUES (?, ?, ?, ?, 0)",
                2002L, 1002L, "B的视频", VideoStatus.PUBLISHED.getCode());
        jdbcTemplate.update(
                "INSERT INTO video (video_id, user_id, title, status, is_delete) VALUES (?, ?, ?, ?, 1)",
                2003L, 1001L, "已删视频", VideoStatus.OFFLINE.getCode());

        jdbcTemplate.update(
                "INSERT INTO video_stats (video_id, comment_count, bullet_count, bullet_revision) VALUES (?, 3, 2, 1)",
                2001L);
        jdbcTemplate.update(
                "INSERT INTO video_stats (video_id, comment_count, bullet_count, bullet_revision) VALUES (?, 1, 1, 1)",
                2002L);

        // 评论：3001(主评) + 3002(3001的回复) 在 2001 下；3003(独立主评) 在 2001 下；3004 在别人视频 2002 下；3005 在已删视频 2003 下
        jdbcTemplate.update(
                "INSERT INTO comment (comment_id, video_id, user_id, parent_id, root_id, content, create_time, is_delete) "
                        + "VALUES (?, 2001, 1002, 0, 0, ?, TIMESTAMP '2026-12-05 10:00:00', 0)",
                3001L, "顶层评论");
        jdbcTemplate.update(
                "INSERT INTO comment (comment_id, video_id, user_id, parent_id, root_id, content, create_time, is_delete) "
                        + "VALUES (?, 2001, 1001, 3001, 3001, ?, TIMESTAMP '2026-12-05 11:00:00', 0)",
                3002L, "楼中回复");
        jdbcTemplate.update(
                "INSERT INTO comment (comment_id, video_id, user_id, parent_id, root_id, content, create_time, is_delete) "
                        + "VALUES (?, 2001, 1002, 0, 0, ?, TIMESTAMP '2026-12-05 12:00:00', 0)",
                3003L, "另一条主评");
        jdbcTemplate.update(
                "INSERT INTO comment (comment_id, video_id, user_id, parent_id, root_id, content, create_time, is_delete) "
                        + "VALUES (?, 2002, 1001, 0, 0, ?, TIMESTAMP '2026-12-05 13:00:00', 0)",
                3004L, "他人视频评论");
        jdbcTemplate.update(
                "INSERT INTO comment (comment_id, video_id, user_id, parent_id, root_id, content, create_time, is_delete) "
                        + "VALUES (?, 2003, 1002, 0, 0, ?, TIMESTAMP '2026-12-05 14:00:00', 0)",
                3005L, "已删视频评论");

        // 弹幕：4001/4002 在 2001 下；4003 在别人视频 2002 下
        jdbcTemplate.update(
                "INSERT INTO bullet (bullet_id, video_id, user_id, content, color, playback_time, create_time) "
                        + "VALUES (4001, 2001, 1002, '前方高能', '#FF0000', 12.5, TIMESTAMP '2026-12-05 10:00:00')");
        jdbcTemplate.update(
                "INSERT INTO bullet (bullet_id, video_id, user_id, content, color, playback_time, create_time) "
                        + "VALUES (4002, 2001, 1002, '测试弹幕2', '#FFFFFF', 20.0, TIMESTAMP '2026-12-05 11:00:00')");
        jdbcTemplate.update(
                "INSERT INTO bullet (bullet_id, video_id, user_id, content, color, playback_time, create_time) "
                        + "VALUES (4003, 2002, 1001, '他人视频弹幕', '#FFFFFF', 5.0, TIMESTAMP '2026-12-05 12:00:00')");
    }

    @AfterEach
    void tearDown() {
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    void listsOwnFeedbackRejectsInvalidSourceAndHidesOthersAsNotFound() {
        authenticateAs(1001L);

        // 非法 source 拒绝
        assertEquals(ErrorCode.PARAMS_ERROR.getCode(),
                assertThrows(BusinessException.class,
                        () -> creatorFeedbackService.listFeedback("BULLET", 1, 20)).getCode());

        // 评论列表只返回 2001 下的 3 条，且支持 LIMIT+1 分页
        CreatorPageVO<CreatorFeedbackItemVO> commentPage1 = creatorFeedbackService.listFeedback("comment", 1, 2);
        assertTrue(commentPage1.isHasMore());
        assertEquals(2, commentPage1.getItems().size());
        assertEquals(3003L, commentPage1.getItems().get(0).getItemId());
        assertEquals("观众B", commentPage1.getItems().get(0).getAuthorNickname());
        assertEquals(3002L, commentPage1.getItems().get(1).getItemId());

        CreatorPageVO<CreatorFeedbackItemVO> commentPage2 = creatorFeedbackService.listFeedback("COMMENT", 2, 2);
        assertFalse(commentPage2.isHasMore());
        assertEquals(1, commentPage2.getItems().size());
        assertEquals(3001L, commentPage2.getItems().get(0).getItemId());

        // 弹幕列表只返回 2001 下的 2 条
        CreatorPageVO<CreatorFeedbackItemVO> danmakuPage = creatorFeedbackService.listFeedback("DANMAKU", 1, 20);
        assertFalse(danmakuPage.isHasMore());
        assertEquals(2, danmakuPage.getItems().size());
        assertEquals(4002L, danmakuPage.getItems().get(0).getItemId());
        assertEquals(4001L, danmakuPage.getItems().get(1).getItemId());

        // 删除他人视频下的评论/弹幕 与 删除不存在项 返回完全一致的 NOT_FOUND_ERROR("反馈不存在")
        BusinessException otherCommentEx = assertThrows(BusinessException.class,
                () -> creatorFeedbackService.deleteFeedback("COMMENT", 3004L));
        BusinessException missingCommentEx = assertThrows(BusinessException.class,
                () -> creatorFeedbackService.deleteFeedback("COMMENT", 9999L));
        assertEquals(ErrorCode.NOT_FOUND_ERROR.getCode(), otherCommentEx.getCode());
        assertEquals("反馈不存在", otherCommentEx.getMessage());
        assertEquals(otherCommentEx.getCode(), missingCommentEx.getCode());
        assertEquals(otherCommentEx.getMessage(), missingCommentEx.getMessage());

        BusinessException otherDanmakuEx = assertThrows(BusinessException.class,
                () -> creatorFeedbackService.deleteFeedback("DANMAKU", 4003L));
        BusinessException missingDanmakuEx = assertThrows(BusinessException.class,
                () -> creatorFeedbackService.deleteFeedback("DANMAKU", 9999L));
        assertEquals(ErrorCode.NOT_FOUND_ERROR.getCode(), otherDanmakuEx.getCode());
        assertEquals("反馈不存在", otherDanmakuEx.getMessage());
        assertEquals(otherDanmakuEx.getCode(), missingDanmakuEx.getCode());
        assertEquals(otherDanmakuEx.getMessage(), missingDanmakuEx.getMessage());
    }

    @Test
    void deletesRootCommentCascadeAndWritesDanmakuTombstoneToBlockReplay() {
        authenticateAs(1001L);

        // 1. 删除顶层评论 3001 -> 级联软删 3001 与 3002，comment_count 3 -> 1
        creatorFeedbackService.deleteFeedback("COMMENT", 3001L);
        Integer remainingComments = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM comment WHERE video_id = 2001 AND is_delete = 0", Integer.class);
        Long commentCount = jdbcTemplate.queryForObject(
                "SELECT comment_count FROM video_stats WHERE video_id = 2001", Long.class);
        assertEquals(1, remainingComments);
        assertEquals(1L, commentCount);

        // 2. 删除弹幕 4001 -> 写入 deleted_bullet 墓碑、删除 bullet、bullet_count 2->1、bullet_revision 1->2
        creatorFeedbackService.deleteFeedback("DANMAKU", 4001L);
        Integer bulletRemaining = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM bullet WHERE bullet_id = 4001", Integer.class);
        Integer tombstoneCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM deleted_bullet WHERE bullet_id = 4001 AND video_id = 2001", Integer.class);
        Long bulletCount = jdbcTemplate.queryForObject(
                "SELECT bullet_count FROM video_stats WHERE video_id = 2001", Long.class);
        Long revision = jdbcTemplate.queryForObject(
                "SELECT bullet_revision FROM video_stats WHERE video_id = 2001", Long.class);
        assertEquals(0, bulletRemaining);
        assertEquals(1, tombstoneCount);
        assertEquals(1L, bulletCount);
        assertEquals(2L, revision);

        // 3. 历史弹幕窗口立即不再返回 4001 且版本升为 2
        BulletWindowVO window = bulletWindows.getWindow(2001L, 0, null, null, 20);
        assertEquals(2L, window.version());
        assertEquals(1, window.items().size());
        assertEquals(4002L, window.items().get(0).bulletId());

        // 4. 重放 MQ 消息（相同 bulletId + 规范化前等价内容）：命中墓碑跳过，不会复活
        DanmakuEvent replay = new DanmakuEvent(
                4001L, 2001L, 1002L, " 前方高能 ", "#ff0000", 12.5, Instant.parse("2026-12-05T10:00:00Z"));
        BatchPersistResult persistResult = bulletIngestionService.persistBatch(List.of(replay));
        assertEquals(0, persistResult.insertedCount());
        assertEquals(1, persistResult.skippedTombstone());
        assertEquals(0, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM bullet WHERE bullet_id = 4001", Integer.class));
        assertEquals(1L, jdbcTemplate.queryForObject(
                "SELECT bullet_count FROM video_stats WHERE video_id = 2001", Long.class));
    }

    private static void authenticateAs(long userId) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setAttribute(CurrentUser.REQUEST_USER_ID_ATTR, userId);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }
}
