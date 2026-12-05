package com.mos.video.service;

import com.mos.testsupport.IntegrationTest;
import com.mos.common.BusinessException;
import com.mos.common.ErrorCode;
import com.mos.common.PageResult;
import com.mos.security.CurrentUser;
import com.mos.video.model.enums.VideoStatus;
import com.mos.video.model.vo.CategoryVO;
import com.mos.video.model.vo.VideoCardVO;
import com.mos.video.model.vo.VideoDetailVO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest
@ActiveProfiles("test")
@Transactional
@IntegrationTest
class VideoReadIntegrationTest {

    @Autowired
    private CategoryService categoryService;

    @Autowired
    private VideoService videoService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void setUpTablesAndSeed() {
        jdbcTemplate.execute("""
                CREATE TABLE IF NOT EXISTS category (
                    category_id   INT         NOT NULL PRIMARY KEY,
                    category_name VARCHAR(64) NOT NULL,
                    sort_order    INT         NOT NULL DEFAULT 0,
                    create_time   TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
                    update_time   TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
                    is_delete     TINYINT     NOT NULL DEFAULT 0
                )
                """);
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
                CREATE TABLE IF NOT EXISTS video_like (
                    like_id     BIGINT       NOT NULL PRIMARY KEY,
                    user_id     BIGINT       NOT NULL,
                    video_id    BIGINT       NOT NULL,
                    create_time TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
                    CONSTRAINT uk_video_like_user_video UNIQUE (user_id, video_id)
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

        RequestContextHolder.resetRequestAttributes();
        jdbcTemplate.execute("DELETE FROM coin");
        jdbcTemplate.execute("DELETE FROM favorite");
        jdbcTemplate.execute("DELETE FROM video_like");
        jdbcTemplate.execute("DELETE FROM video_stats");
        jdbcTemplate.execute("DELETE FROM video");
        jdbcTemplate.execute("DELETE FROM `user`");
        jdbcTemplate.execute("DELETE FROM category");

        jdbcTemplate.update("INSERT INTO category (category_id, category_name, sort_order, is_delete) VALUES (7, '科技', 70, 0)");
        jdbcTemplate.update("INSERT INTO category (category_id, category_name, sort_order, is_delete) VALUES (6, '知识', 60, 0)");
        jdbcTemplate.update("INSERT INTO category (category_id, category_name, sort_order, is_delete) VALUES (99, '已删分区', 10, 1)");

        jdbcTemplate.update("INSERT INTO `user` (user_id, nickname, avatar, is_delete) VALUES (100001, '测试UP主', 'https://cdn.mos.local/a1.png', 0)");
        jdbcTemplate.update("INSERT INTO `user` (user_id, nickname, avatar, is_delete) VALUES (100002, '另一作者', 'https://cdn.mos.local/a2.png', 0)");

        jdbcTemplate.update("""
                INSERT INTO video (video_id, user_id, category_id, title, file_url, duration, tags, description, status, is_delete)
                VALUES (200001, 100001, 7, '科技公开视频', '/media/v1.mp4', 180.0, '["Java","Mos"]', '详情介绍1', ?, 0)
                """, VideoStatus.PUBLISHED.getCode());
        jdbcTemplate.update("""
                INSERT INTO video (video_id, user_id, category_id, title, file_url, duration, tags, description, status, is_delete)
                VALUES (200002, 100002, 6, '知识公开视频', '/media/v2.mp4', 240.0, '["MySQL"]', '详情介绍2', ?, 0)
                """, VideoStatus.PUBLISHED.getCode());
        jdbcTemplate.update("""
                INSERT INTO video (video_id, user_id, category_id, title, file_url, duration, status, is_delete)
                VALUES (200003, 100001, 7, '待审核视频', '/media/v3.mp4', 60.0, ?, 0)
                """, VideoStatus.PENDING_REVIEW.getCode());

        jdbcTemplate.update("INSERT INTO video_stats (video_id, view_count, like_count, coin_count, favorite_count, comment_count, bullet_count) VALUES (200001, 100, 12, 4, 8, 2, 5)");
        jdbcTemplate.update("INSERT INTO video_stats (video_id, view_count, like_count, coin_count, favorite_count, comment_count, bullet_count) VALUES (200002, 56, 6, 2, 3, 1, 0)");
    }

    @Test
    void listCategoriesReturnsOrderedActiveCategories() {
        List<CategoryVO> categories = categoryService.listCategories();

        assertEquals(2, categories.size());
        assertEquals("知识", categories.get(0).getCategoryName());
        assertEquals("科技", categories.get(1).getCategoryName());
    }

    @Test
    void listVideosAndSubmittedVideosFilterPublishedRowsWithMybatisPlusPagination() {
        PageResult<VideoCardVO> allPublished = videoService.listVideos(1, 10, null);
        assertEquals(2L, allPublished.getTotal());
        assertEquals(2, allPublished.getRecords().size());

        PageResult<VideoCardVO> techOnly = videoService.listVideos(1, 10, 7);
        assertEquals(1L, techOnly.getTotal());
        assertEquals(200001L, techOnly.getRecords().get(0).getVideoId());
        assertEquals("测试UP主", techOnly.getRecords().get(0).getAuthorNickname());
        assertEquals(100L, techOnly.getRecords().get(0).getViewCount());

        PageResult<VideoCardVO> user1Submissions = videoService.listSubmittedVideos(100001L, 1, 10);
        assertEquals(1L, user1Submissions.getTotal());
        assertEquals(200001L, user1Submissions.getRecords().get(0).getVideoId());
    }

    @Test
    void getVideoDetailLoadsHydratedPublishedDetailAndRejectsPendingVideo() {
        VideoDetailVO detail = videoService.getVideoDetail(200001L);

        assertEquals(200001L, detail.getVideoId());
        assertEquals("测试UP主", detail.getAuthorNickname());
        assertEquals("科技", detail.getCategoryName());
        assertEquals(List.of("Java", "Mos"), detail.getTags());
        assertEquals(12L, detail.getLikeCount());
        assertFalse(detail.isLiked());

        BusinessException ex = assertThrows(BusinessException.class, () -> videoService.getVideoDetail(200003L));
        assertEquals(ErrorCode.NOT_FOUND_ERROR.getCode(), ex.getCode());
    }

    @Test
    void getVideoDetailReturnsViewerSpecificInteractionStatusAndAllFalseWhenAnonymous() {
        jdbcTemplate.update("INSERT INTO video_like (like_id, user_id, video_id) VALUES (300001, 100001, 200001)");
        jdbcTemplate.update("INSERT INTO favorite (favorite_id, user_id, video_id) VALUES (400001, 100001, 200001)");
        jdbcTemplate.update("INSERT INTO coin (coin_id, user_id, video_id, amount) VALUES (500001, 100002, 200001, 1)");

        RequestContextHolder.resetRequestAttributes();
        VideoDetailVO anonymous = videoService.getVideoDetail(200001L);
        assertFalse(anonymous.isLiked());
        assertFalse(anonymous.isCoined());
        assertFalse(anonymous.isFavorited());
        assertNull(anonymous.getLikeId());
        assertNull(anonymous.getFavoriteId());

        setCurrentViewer(100001L);
        VideoDetailVO user1Detail = videoService.getVideoDetail(200001L);
        assertTrue(user1Detail.isLiked());
        assertEquals(300001L, user1Detail.getLikeId());
        assertTrue(user1Detail.isFavorited());
        assertEquals(400001L, user1Detail.getFavoriteId());
        assertFalse(user1Detail.isCoined());

        setCurrentViewer(100002L);
        VideoDetailVO user2Detail = videoService.getVideoDetail(200001L);
        assertFalse(user2Detail.isLiked());
        assertNull(user2Detail.getLikeId());
        assertFalse(user2Detail.isFavorited());
        assertNull(user2Detail.getFavoriteId());
        assertTrue(user2Detail.isCoined());
    }

    @AfterEach
    void resetRequestContext() {
        RequestContextHolder.resetRequestAttributes();
    }

    private void setCurrentViewer(Long userId) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setAttribute(CurrentUser.REQUEST_USER_ID_ATTR, userId);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }
}
