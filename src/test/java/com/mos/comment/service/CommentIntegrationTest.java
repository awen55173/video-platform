package com.mos.comment.service;

import com.mos.testsupport.IntegrationTest;
import com.mos.comment.model.dto.CreateCommentRequest;
import com.mos.comment.model.vo.CommentVO;
import com.mos.common.BusinessException;
import com.mos.common.ErrorCode;
import com.mos.common.PageResult;
import com.mos.interaction.model.dto.CancelVideoActionRequest;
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
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest
@ActiveProfiles("test")
@Transactional
@TestPropertySource(properties = "mos.rate-limit.comment-per-minute=1000")
@IntegrationTest
class CommentIntegrationTest {

    @Autowired
    private CommentService commentService;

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

        jdbcTemplate.execute("DELETE FROM comment");
        jdbcTemplate.execute("DELETE FROM video_stats");
        jdbcTemplate.execute("DELETE FROM video");
        jdbcTemplate.execute("DELETE FROM `user`");

        jdbcTemplate.update("INSERT INTO `user` (user_id, nickname, avatar, is_delete) VALUES (100001, '观众甲', '', 0)");
        jdbcTemplate.update("INSERT INTO `user` (user_id, nickname, avatar, is_delete) VALUES (100002, '观众乙', '', 0)");
        jdbcTemplate.update("""
                INSERT INTO video (video_id, user_id, category_id, title, status, is_delete)
                VALUES (200001, 100001, 7, '评论测试视频', ?, 0)
                """, VideoStatus.PUBLISHED.getCode());
        jdbcTemplate.update("INSERT INTO video_stats (video_id, comment_count, is_delete) VALUES (200001, 0, 0)");
    }

    @AfterEach
    void tearDown() {
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    void createNestedRepliesListWithPreviewCapAndPreventUnauthorizedDelete() {
        bindCurrentUser(100001L);
        CommentVO root = create(200001L, null, "顶层评论");

        bindCurrentUser(100002L);
        CommentVO r1 = create(200001L, root.getCommentId(), "回复1");
        CommentVO r2 = create(200001L, r1.getCommentId(), "楼中楼回复2");
        CommentVO r3 = create(200001L, root.getCommentId(), "回复3");
        create(200001L, root.getCommentId(), "回复4");

        assertEquals(root.getCommentId(), r2.getRootId());
        assertEquals(100002L, r2.getReplyToUserId());
        assertEquals("观众乙", r2.getReplyToNickname());
        assertEquals(5L, jdbcTemplate.queryForObject("SELECT comment_count FROM video_stats WHERE video_id = 200001", Long.class));

        PageResult<CommentVO> page = commentService.listComments(200001L, 1, 20);
        assertEquals(1L, page.getTotal());
        CommentVO loadedRoot = page.getRecords().get(0);
        assertEquals(4, loadedRoot.getReplyCount());
        assertEquals(3, loadedRoot.getReplies().size());

        // 分页展开更多回复：共 4 条回复，第 1 页 2 条，第 2 页 2 条，按时间升序
        PageResult<CommentVO> repliesPage1 = commentService.listReplies(200001L, root.getCommentId(), 1, 2);
        assertEquals(4L, repliesPage1.getTotal());
        assertEquals(2, repliesPage1.getRecords().size());
        assertEquals("回复1", repliesPage1.getRecords().get(0).getContent());
        assertEquals("楼中楼回复2", repliesPage1.getRecords().get(1).getContent());

        PageResult<CommentVO> repliesPage2 = commentService.listReplies(200001L, root.getCommentId(), 2, 2);
        assertEquals(4L, repliesPage2.getTotal());
        assertEquals(2, repliesPage2.getRecords().size());
        assertEquals("回复3", repliesPage2.getRecords().get(0).getContent());
        assertEquals("回复4", repliesPage2.getRecords().get(1).getContent());

        // 用户甲尝试删除用户乙的回复 r3：必须拒绝
        bindCurrentUser(100001L);
        CancelVideoActionRequest unauthorizedDelete = new CancelVideoActionRequest();
        unauthorizedDelete.setId(r3.getCommentId());
        unauthorizedDelete.setVideoId(200001L);
        BusinessException noAuth = assertThrows(BusinessException.class,
                () -> commentService.deleteComment(unauthorizedDelete));
        assertEquals(ErrorCode.NO_AUTH_ERROR.getCode(), noAuth.getCode());

        // 用户乙删除自己的回复 r3：成功且 comment_count - 1，重复删除报错
        bindCurrentUser(100002L);
        assertTrue(commentService.deleteComment(unauthorizedDelete));
        assertEquals(4L, jdbcTemplate.queryForObject("SELECT comment_count FROM video_stats WHERE video_id = 200001", Long.class));
        assertEquals(ErrorCode.NOT_FOUND_ERROR.getCode(),
                assertThrows(BusinessException.class, () -> commentService.deleteComment(unauthorizedDelete)).getCode());

        // 验证逻辑删除后的回复不计入主评 replyCount 且不进入前 N 条预览（补齐未删回复4）
        PageResult<CommentVO> afterDeletePage = commentService.listComments(200001L, 1, 20);
        CommentVO reloadedRoot = afterDeletePage.getRecords().get(0);
        assertEquals(3, reloadedRoot.getReplyCount());
        assertEquals(3, reloadedRoot.getReplies().size());
        assertEquals("回复4", reloadedRoot.getReplies().get(2).getContent());
    }

    private CommentVO create(long videoId, Long parentId, String content) {
        CreateCommentRequest req = new CreateCommentRequest();
        req.setVideoId(videoId);
        req.setParentId(parentId);
        req.setContent(content);
        return commentService.createComment(req);
    }

    private void bindCurrentUser(long userId) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setAttribute(CurrentUser.REQUEST_USER_ID_ATTR, userId);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }
}
