package com.mos.interaction.service;

import com.mos.testsupport.IntegrationTest;
import com.mos.common.BusinessException;
import com.mos.common.ErrorCode;
import com.mos.interaction.model.dto.FeedbackReactionRequest;
import com.mos.interaction.model.vo.FeedbackReactionVO;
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

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest
@ActiveProfiles("test")
@IntegrationTest
class FeedbackReactionIntegrationTest {

    @Autowired
    private FeedbackReactionService feedbackReactionService;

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
                CREATE TABLE IF NOT EXISTS feedback_reaction (
                    reaction_id   BIGINT      NOT NULL PRIMARY KEY,
                    source        VARCHAR(16) NOT NULL,
                    item_id       BIGINT      NOT NULL,
                    user_id       BIGINT      NOT NULL,
                    reaction_type TINYINT     NOT NULL DEFAULT 1,
                    create_time   TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
                    CONSTRAINT uk_feedback_reaction_target_user UNIQUE (source, item_id, user_id)
                )
                """);

        jdbcTemplate.execute("DELETE FROM feedback_reaction");
        jdbcTemplate.execute("DELETE FROM bullet");
        jdbcTemplate.execute("DELETE FROM comment");
        jdbcTemplate.execute("DELETE FROM video");

        jdbcTemplate.update(
                "INSERT INTO video (video_id, user_id, title, status, is_delete) VALUES (2001, 1001, '已发布视频', ?, 0)",
                VideoStatus.PUBLISHED.getCode());
        jdbcTemplate.update(
                "INSERT INTO video (video_id, user_id, title, status, is_delete) VALUES (2002, 1001, '已下架视频', ?, 0)",
                VideoStatus.OFFLINE.getCode());

        jdbcTemplate.update(
                "INSERT INTO comment (comment_id, video_id, user_id, content, is_delete) VALUES (3001, 2001, 1001, '评论1', 0)");
        jdbcTemplate.update(
                "INSERT INTO comment (comment_id, video_id, user_id, content, is_delete) VALUES (3002, 2002, 1001, '下架视频评论', 0)");

        jdbcTemplate.update(
                "INSERT INTO bullet (bullet_id, video_id, user_id, content, playback_time) VALUES (4001, 2001, 1001, '弹幕1', 10.0)");
        jdbcTemplate.update(
                "INSERT INTO bullet (bullet_id, video_id, user_id, content, playback_time) VALUES (4002, 2002, 1001, '下架视频弹幕', 5.0)");
    }

    @AfterEach
    void tearDown() {
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    void idempotentlyTogglesCommentAndBulletReactionsAndQueriesCountsInBatch() {
        // 1. 用户 20001 对评论 3001 连续点赞两次：唯一约束幂等，仅 1 行记录
        authenticateAs(20001L);
        FeedbackReactionVO like1 = feedbackReactionService.setReaction(req("COMMENT", 3001L, true));
        FeedbackReactionVO like2 = feedbackReactionService.setReaction(req("comment", 3001L, true));
        assertEquals("COMMENT", like1.getSource());
        assertEquals(1L, like1.getLikeCount());
        assertTrue(like1.isLiked());
        assertEquals(1L, like2.getLikeCount());
        assertTrue(like2.isLiked());
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM feedback_reaction WHERE source = 'COMMENT' AND item_id = 3001", Integer.class));

        // 2. 用户 20002 点赞评论 3001 -> likeCount=2；同时通过 DANMAKU 别名对弹幕 4001 点赞
        authenticateAs(20002L);
        FeedbackReactionVO user2Like = feedbackReactionService.setReaction(req("COMMENT", 3001L, true));
        assertEquals(2L, user2Like.getLikeCount());
        assertTrue(user2Like.isLiked());

        FeedbackReactionVO bulletLike = feedbackReactionService.setReaction(req("DANMAKU", 4001L, true));
        assertEquals("BULLET", bulletLike.getSource());
        assertEquals(1L, bulletLike.getLikeCount());
        assertTrue(bulletLike.isLiked());

        // 3. 批量查询：3001（2赞，用户20002已赞）+ 不存在点赞的 9999（0赞，false）
        List<FeedbackReactionVO> user2Batch = feedbackReactionService.getReactions("COMMENT", List.of(3001L, 9999L, 3001L));
        assertEquals(2, user2Batch.size());
        assertEquals(3001L, user2Batch.get(0).getItemId());
        assertEquals(2L, user2Batch.get(0).getLikeCount());
        assertTrue(user2Batch.get(0).isLiked());
        assertEquals(9999L, user2Batch.get(1).getItemId());
        assertEquals(0L, user2Batch.get(1).getLikeCount());
        assertFalse(user2Batch.get(1).isLiked());

        // 4. 用户 20001 取消点赞评论 3001（幂等连续取消两次）-> likeCount 降为 1 且本人 liked=false
        authenticateAs(20001L);
        FeedbackReactionVO unliked1 = feedbackReactionService.setReaction(req("COMMENT", 3001L, false));
        FeedbackReactionVO unliked2 = feedbackReactionService.setReaction(req("COMMENT", 3001L, false));
        assertEquals(1L, unliked1.getLikeCount());
        assertFalse(unliked1.isLiked());
        assertEquals(1L, unliked2.getLikeCount());
        assertFalse(unliked2.isLiked());

        // 5. 匿名查询 4001 弹幕表态 -> likeCount=1, liked=false
        RequestContextHolder.resetRequestAttributes();
        List<FeedbackReactionVO> anonBullets = feedbackReactionService.getReactions("BULLET", List.of(4001L));
        assertEquals(1, anonBullets.size());
        assertEquals(1L, anonBullets.get(0).getLikeCount());
        assertFalse(anonBullets.get(0).isLiked());

        // 6. 边界防护：已下架视频下的评论/弹幕、不存在的目标、非法来源均拒绝
        authenticateAs(20001L);
        assertEquals(ErrorCode.NOT_FOUND_ERROR.getCode(),
                assertThrows(BusinessException.class,
                        () -> feedbackReactionService.setReaction(req("COMMENT", 3002L, true))).getCode());
        assertEquals(ErrorCode.NOT_FOUND_ERROR.getCode(),
                assertThrows(BusinessException.class,
                        () -> feedbackReactionService.setReaction(req("BULLET", 4002L, true))).getCode());
        assertEquals(ErrorCode.NOT_FOUND_ERROR.getCode(),
                assertThrows(BusinessException.class,
                        () -> feedbackReactionService.setReaction(req("COMMENT", 88888L, true))).getCode());
        assertEquals(ErrorCode.PARAMS_ERROR.getCode(),
                assertThrows(BusinessException.class,
                        () -> feedbackReactionService.setReaction(req("VIDEO", 2001L, true))).getCode());

        // 7. 已下架视频下的历史表态记录在批量查询中也必须被过滤（返回 0 赞且 liked=false）
        jdbcTemplate.update(
                "INSERT INTO feedback_reaction (reaction_id, source, item_id, user_id, reaction_type) "
                        + "VALUES (99001, 'COMMENT', 3002, 20001, 1)");
        jdbcTemplate.update(
                "INSERT INTO feedback_reaction (reaction_id, source, item_id, user_id, reaction_type) "
                        + "VALUES (99002, 'BULLET', 4002, 20001, 1)");
        List<FeedbackReactionVO> offlineComments = feedbackReactionService.getReactions("COMMENT", List.of(3002L));
        List<FeedbackReactionVO> offlineBullets = feedbackReactionService.getReactions("BULLET", List.of(4002L));
        assertEquals(0L, offlineComments.get(0).getLikeCount());
        assertFalse(offlineComments.get(0).isLiked());
        assertEquals(0L, offlineBullets.get(0).getLikeCount());
        assertFalse(offlineBullets.get(0).isLiked());
    }

    private static FeedbackReactionRequest req(String source, long itemId, boolean liked) {
        FeedbackReactionRequest req = new FeedbackReactionRequest();
        req.setSource(source);
        req.setItemId(itemId);
        req.setLiked(liked);
        return req;
    }

    private static void authenticateAs(long userId) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setAttribute(CurrentUser.REQUEST_USER_ID_ATTR, userId);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }
}
