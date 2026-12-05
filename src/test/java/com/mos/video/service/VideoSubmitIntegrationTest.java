package com.mos.video.service;

import com.mos.testsupport.IntegrationTest;
import com.mos.common.BusinessException;
import com.mos.common.ErrorCode;
import com.mos.config.TestUploadObjectsConfig.InMemoryUploadObjects;
import com.mos.security.CurrentUser;
import com.mos.upload.UploadPolicy;
import com.mos.video.model.dto.VideoSubmitRequest;
import com.mos.video.model.enums.VideoStatus;
import com.mos.video.model.vo.VideoSubmitVO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest
@ActiveProfiles("test")
@IntegrationTest
class VideoSubmitIntegrationTest {

    private static final byte[] VALID_PNG = new byte[]{
            (byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x00, 0x00, 0x00, 0x0D
    };

    @Autowired
    private VideoSubmitService videoSubmitService;

    @Autowired
    private InMemoryUploadObjects inMemoryUploadObjects;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void setUpTablesAndSeed() {
        jdbcTemplate.execute("""
                CREATE TABLE IF NOT EXISTS category (
                    category_id   INT          NOT NULL PRIMARY KEY,
                    category_name VARCHAR(64)  NOT NULL,
                    sort_order    INT          NOT NULL DEFAULT 0,
                    create_time   TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
                    update_time   TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
                    is_delete     TINYINT      NOT NULL DEFAULT 0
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
                CREATE TABLE IF NOT EXISTS upload_session (
                    upload_id   VARCHAR(36)   NOT NULL PRIMARY KEY,
                    owner_id    BIGINT        NOT NULL,
                    file_hash   VARCHAR(64)   NOT NULL,
                    size_bytes  BIGINT        NOT NULL,
                    file_type   VARCHAR(16)   NOT NULL,
                    status      VARCHAR(16)   NOT NULL,
                    fence       BIGINT        NOT NULL DEFAULT 0,
                    lease_until TIMESTAMP(3)  NULL,
                    file_url    VARCHAR(2048) NULL,
                    create_time TIMESTAMP(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
                    update_time TIMESTAMP(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
                    expires_at  TIMESTAMP(3)  NOT NULL,
                    cleaned_at  TIMESTAMP(3)  NULL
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

        cleanUpAll();
        jdbcTemplate.update("INSERT INTO category (category_id, category_name, sort_order, is_delete) VALUES (7, '科技', 70, 0)");
        jdbcTemplate.update("INSERT INTO user_stats (user_id, video_count, is_delete) VALUES (100001, 2, 0)");
        jdbcTemplate.update("INSERT INTO user_stats (user_id, video_count, is_delete) VALUES (100002, 0, 0)");
        jdbcTemplate.update("""
                INSERT INTO upload_session (upload_id, owner_id, file_hash, size_bytes, file_type, status, fence, file_url, expires_at, cleaned_at)
                VALUES ('u-complete-101', 100001, '00000000000000000000000000000101', 1024, 'mp4', 'COMPLETE', 1, '/media/upload_u-complete-101_1.mp4', TIMESTAMPADD('HOUR', 24, CURRENT_TIMESTAMP), NULL),
                       ('u-uploading-101', 100001, '00000000000000000000000000000102', 2048, 'mp4', 'UPLOADING', 0, '/media/upload_u-uploading-101_1.mp4', TIMESTAMPADD('HOUR', 24, CURRENT_TIMESTAMP), NULL),
                       ('u-complete-102', 100002, '00000000000000000000000000000103', 4096, 'mp4', 'COMPLETE', 1, '/media/upload_u-complete-102_1.mp4', TIMESTAMPADD('HOUR', 24, CURRENT_TIMESTAMP), NULL),
                       ('u-cleaned-101', 100001, '00000000000000000000000000000104', 4096, 'mp4', 'COMPLETE', 1, '/media/upload_u-cleaned-101_1.mp4', TIMESTAMPADD('HOUR', -2, CURRENT_TIMESTAMP), CURRENT_TIMESTAMP)
                """);
    }

    @AfterEach
    void tearDown() {
        RequestContextHolder.resetRequestAttributes();
        cleanUpAll();
    }

    @Test
    void submitsVideoWithCoverAndInitializesStatsAtomically() {
        bindCurrentUser(100001L);

        VideoSubmitRequest req = submitRequest("/media/upload_u-complete-101_1.mp4", "实测投稿标题");
        req.setTags(List.of("Java", "SpringBoot", "Java"));
        MockMultipartFile cover = new MockMultipartFile("cover", "thumb.png", "image/png", VALID_PNG);

        VideoSubmitVO vo = videoSubmitService.submitVideo(req, cover);

        assertEquals("实测投稿标题", vo.title());
        assertEquals("/media/upload_u-complete-101_1.mp4", vo.fileUrl());
        assertEquals(VideoStatus.PUBLISHED.getCode(), vo.status());
        assertTrue(vo.coverUrl().startsWith("/media/cover_"));
        assertTrue(vo.coverUrl().endsWith(".png"));

        String coverObject = vo.coverUrl().substring("/media/".length());
        assertTrue(inMemoryUploadObjects.hasObject(coverObject));
        assertEquals("image/png", inMemoryUploadObjects.getContentType(coverObject));
        assertArrayEquals(VALID_PNG, inMemoryUploadObjects.getObjectBytes(coverObject));

        assertEquals(1, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM video WHERE video_id = ?", Integer.class, vo.videoId()));
        assertEquals("[\"Java\",\"SpringBoot\"]", jdbcTemplate.queryForObject(
                "SELECT tags FROM video WHERE video_id = ?", String.class, vo.videoId()));
        assertEquals(1, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM video_stats WHERE video_id = ?", Integer.class, vo.videoId()));
        assertEquals(3L, jdbcTemplate.queryForObject("SELECT video_count FROM user_stats WHERE user_id = 100001", Long.class));
    }

    @Test
    void rejectsSubmissionUsingAnotherUsersFileOrIncompleteUpload() {
        bindCurrentUser(100001L);

        MockMultipartFile cover = new MockMultipartFile("cover", "thumb.png", "image/png", VALID_PNG);

        BusinessException stolenEx = assertThrows(BusinessException.class,
                () -> videoSubmitService.submitVideo(submitRequest("/media/upload_u-complete-102_1.mp4", "盗用他人视频"), cover));
        assertEquals(ErrorCode.NO_AUTH_ERROR.getCode(), stolenEx.getCode());

        BusinessException incompleteEx = assertThrows(BusinessException.class,
                () -> videoSubmitService.submitVideo(submitRequest("/media/upload_u-uploading-101_1.mp4", "未合并视频"), cover));
        assertEquals(ErrorCode.NO_AUTH_ERROR.getCode(), incompleteEx.getCode());

        BusinessException cleanedEx = assertThrows(BusinessException.class,
                () -> videoSubmitService.submitVideo(submitRequest("/media/upload_u-cleaned-101_1.mp4", "已清理空壳视频"), cover));
        assertEquals(ErrorCode.NO_AUTH_ERROR.getCode(), cleanedEx.getCode());

        assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM video", Integer.class));
        assertEquals(2L, jdbcTemplate.queryForObject("SELECT video_count FROM user_stats WHERE user_id = 100001", Long.class));
    }

    @Test
    void rejectsSpoofedOrOversizedCoverImage() {
        bindCurrentUser(100001L);
        VideoSubmitRequest req = submitRequest("/media/upload_u-complete-101_1.mp4", "伪装封面测试");

        MockMultipartFile spoofed = new MockMultipartFile(
                "cover", "fake.png", "image/png", "<html>not png</html>".getBytes(StandardCharsets.UTF_8));
        BusinessException spoofEx = assertThrows(BusinessException.class,
                () -> videoSubmitService.submitVideo(req, spoofed));
        assertEquals(ErrorCode.PARAMS_ERROR.getCode(), spoofEx.getCode());

        MockMultipartFile oversized = new MockMultipartFile(
                "cover", "huge.png", "image/png", new byte[(int) UploadPolicy.MAX_COVER_SIZE_BYTES + 1]);
        BusinessException sizeEx = assertThrows(BusinessException.class,
                () -> videoSubmitService.submitVideo(req, oversized));
        assertEquals(ErrorCode.PARAMS_ERROR.getCode(), sizeEx.getCode());

        assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM video", Integer.class));
    }

    @Test
    void rollsBackTransactionAndCleansUpOrphanCoverOnDbFailure() {
        bindCurrentUser(100001L);
        jdbcTemplate.update("DELETE FROM user_stats WHERE user_id = 100001");

        VideoSubmitRequest req = submitRequest("/media/upload_u-complete-101_1.mp4", "事务回滚清理封面");
        MockMultipartFile cover = new MockMultipartFile("cover", "thumb.png", "image/png", VALID_PNG);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> videoSubmitService.submitVideo(req, cover));
        assertEquals(ErrorCode.SYSTEM_ERROR.getCode(), ex.getCode());
        assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM video", Integer.class));
        assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM video_stats", Integer.class));
        assertEquals(0, inMemoryUploadObjects.objectCount());
    }

    private VideoSubmitRequest submitRequest(String fileUrl, String title) {
        VideoSubmitRequest req = new VideoSubmitRequest();
        req.setFileUrl(fileUrl);
        req.setTitle(title);
        req.setCategoryId(7);
        req.setDescription("测试简介");
        req.setType(0);
        req.setDuration(60.0);
        return req;
    }

    private void cleanUpAll() {
        inMemoryUploadObjects.clear();
        jdbcTemplate.execute("DELETE FROM video_stats");
        jdbcTemplate.execute("DELETE FROM video");
        jdbcTemplate.execute("DELETE FROM upload_session");
        jdbcTemplate.execute("DELETE FROM user_stats");
        jdbcTemplate.execute("DELETE FROM category");
    }

    private void bindCurrentUser(long userId) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setAttribute(CurrentUser.REQUEST_USER_ID_ATTR, userId);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }
}
