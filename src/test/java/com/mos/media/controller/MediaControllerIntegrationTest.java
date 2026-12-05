package com.mos.media.controller;

import com.mos.testsupport.IntegrationTest;
import com.mos.config.TestUploadObjectsConfig.InMemoryUploadObjects;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@IntegrationTest
class MediaControllerIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private InMemoryUploadObjects inMemoryUploadObjects;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private byte[] sampleVideoBytes;
    private byte[] sampleCoverBytes;
    private byte[] sampleWebpBytes;
    private byte[] sampleAvatarBytes;

    @BeforeEach
    void setUp() throws Exception {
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

        cleanUpAll();

        sampleVideoBytes = new byte[100];
        for (int i = 0; i < sampleVideoBytes.length; i++) {
            sampleVideoBytes[i] = (byte) i;
        }
        sampleCoverBytes = createPng(640, 360);
        sampleWebpBytes = new byte[]{'R', 'I', 'F', 'F', 0x24, 0x00, 0x00, 0x00, 'W', 'E', 'B', 'P', 0x56, 0x50, 0x38, 0x20};
        sampleAvatarBytes = createPng(200, 200);

        inMemoryUploadObjects.putObject("pub_video_1.mp4", sampleVideoBytes, "video/mp4");
        inMemoryUploadObjects.putObject("pub_cover_1.png", sampleCoverBytes, "image/png");
        inMemoryUploadObjects.putObject("pub_cover_2.webp", sampleWebpBytes, "image/webp");
        inMemoryUploadObjects.putObject("avatar_100001.png", sampleAvatarBytes, "image/png");
        inMemoryUploadObjects.putObject("draft_video_2.mp4", sampleVideoBytes, "video/mp4");
        inMemoryUploadObjects.putObject("unreferenced.mp4", sampleVideoBytes, "video/mp4");

        jdbcTemplate.update("""
                INSERT INTO `user` (user_id, email, nickname, avatar, is_delete)
                VALUES (100001, 'm1@mos.local', 'M1', '/media/avatar_100001.png', 0)
                """);
        jdbcTemplate.update("""
                INSERT INTO video (video_id, user_id, category_id, title, cover_url, file_url, status, is_delete)
                VALUES (200001, 100001, 7, '已发布视频', '/media/pub_cover_1.png', '/media/pub_video_1.mp4', 2, 0),
                       (200002, 100001, 7, '待审核视频', '', '/media/draft_video_2.mp4', 1, 0),
                       (200003, 100001, 7, 'WebP封面视频', '/media/pub_cover_2.webp', '/media/pub_video_1.mp4', 2, 0)
                """);
    }

    @AfterEach
    void tearDown() {
        cleanUpAll();
    }

    @Test
    void servesFullVideoAndHttpByteRanges() throws Exception {
        MvcResult full = executeMediaRequest(get("/media/pub_video_1.mp4"));
        assertEquals(200, full.getResponse().getStatus());
        assertEquals("video/mp4", full.getResponse().getContentType());
        assertEquals("bytes", full.getResponse().getHeader(HttpHeaders.ACCEPT_RANGES));
        assertEquals("100", full.getResponse().getHeader(HttpHeaders.CONTENT_LENGTH));
        assertArrayEquals(sampleVideoBytes, full.getResponse().getContentAsByteArray());

        MvcResult partialClosed = executeMediaRequest(
                get("/media/pub_video_1.mp4").header(HttpHeaders.RANGE, "bytes=0-9"));
        assertEquals(206, partialClosed.getResponse().getStatus());
        assertEquals("bytes 0-9/100", partialClosed.getResponse().getHeader(HttpHeaders.CONTENT_RANGE));
        assertEquals("10", partialClosed.getResponse().getHeader(HttpHeaders.CONTENT_LENGTH));
        assertArrayEquals(Arrays.copyOfRange(sampleVideoBytes, 0, 10),
                partialClosed.getResponse().getContentAsByteArray());

        MvcResult partialOpen = executeMediaRequest(
                get("/media/pub_video_1.mp4").header(HttpHeaders.RANGE, "bytes=90-"));
        assertEquals(206, partialOpen.getResponse().getStatus());
        assertEquals("bytes 90-99/100", partialOpen.getResponse().getHeader(HttpHeaders.CONTENT_RANGE));
        assertArrayEquals(Arrays.copyOfRange(sampleVideoBytes, 90, 100),
                partialOpen.getResponse().getContentAsByteArray());

        MvcResult partialSuffix = executeMediaRequest(
                get("/media/pub_video_1.mp4").header(HttpHeaders.RANGE, "bytes=-15"));
        assertEquals(206, partialSuffix.getResponse().getStatus());
        assertEquals("bytes 85-99/100", partialSuffix.getResponse().getHeader(HttpHeaders.CONTENT_RANGE));
        assertArrayEquals(Arrays.copyOfRange(sampleVideoBytes, 85, 100),
                partialSuffix.getResponse().getContentAsByteArray());

        MvcResult invalidRange = executeMediaRequest(
                get("/media/pub_video_1.mp4").header(HttpHeaders.RANGE, "bytes=200-300"));
        assertEquals(416, invalidRange.getResponse().getStatus());
        assertEquals("bytes */100", invalidRange.getResponse().getHeader(HttpHeaders.CONTENT_RANGE));
        assertEquals("no-store", invalidRange.getResponse().getHeader(HttpHeaders.CACHE_CONTROL));
    }

    @Test
    void servesCoverThumbnailAvatarAndRejectsInvalidWidthsWithHttpStatus() throws Exception {
        MvcResult fullCover = executeMediaRequest(get("/media/pub_cover_1.png"));
        assertEquals(200, fullCover.getResponse().getStatus());
        assertEquals("image/png", fullCover.getResponse().getContentType());
        assertArrayEquals(sampleCoverBytes, fullCover.getResponse().getContentAsByteArray());

        MvcResult thumb = executeMediaRequest(get("/media/pub_cover_1.png").param("w", "160"));
        assertEquals(200, thumb.getResponse().getStatus());
        assertEquals("image/png", thumb.getResponse().getContentType());
        BufferedImage decoded = ImageIO.read(new ByteArrayInputStream(thumb.getResponse().getContentAsByteArray()));
        assertNotNull(decoded);
        assertEquals(160, decoded.getWidth());
        assertEquals(90, decoded.getHeight());

        MvcResult avatar = executeMediaRequest(get("/media/avatar_100001.png"));
        assertEquals(200, avatar.getResponse().getStatus());
        assertArrayEquals(sampleAvatarBytes, avatar.getResponse().getContentAsByteArray());

        MvcResult badWidth = executeMediaRequest(get("/media/pub_cover_1.png").param("w", "999"));
        assertEquals(400, badWidth.getResponse().getStatus());
        assertEquals("no-store", badWidth.getResponse().getHeader(HttpHeaders.CACHE_CONTROL));
        assertEquals(0, badWidth.getResponse().getContentAsByteArray().length);

        MvcResult nonIntWidth = executeMediaRequest(get("/media/pub_cover_1.png").param("w", "abc"));
        assertEquals(400, nonIntWidth.getResponse().getStatus());
        assertEquals("no-store", nonIntWidth.getResponse().getHeader(HttpHeaders.CACHE_CONTROL));

        MvcResult videoWithWidth = executeMediaRequest(get("/media/pub_video_1.mp4").param("w", "160"));
        assertEquals(400, videoWithWidth.getResponse().getStatus());
        assertEquals("no-store", videoWithWidth.getResponse().getHeader(HttpHeaders.CACHE_CONTROL));

        MvcResult webpWithWidth = executeMediaRequest(get("/media/pub_cover_2.webp").param("w", "320"));
        assertEquals(200, webpWithWidth.getResponse().getStatus());
        assertEquals("image/webp", webpWithWidth.getResponse().getContentType());
        assertArrayEquals(sampleWebpBytes, webpWithWidth.getResponse().getContentAsByteArray());

        MvcResult webpInvalidWidth = executeMediaRequest(get("/media/pub_cover_2.webp").param("w", "999"));
        assertEquals(400, webpInvalidWidth.getResponse().getStatus());
        assertEquals("no-store", webpInvalidWidth.getResponse().getHeader(HttpHeaders.CACHE_CONTROL));
    }

    @Test
    void returns404NoStoreForUnreferencedPendingInvalidAndTraversalPaths() throws Exception {
        for (String path : new String[]{
                "/media/unreferenced.mp4",
                "/media/draft_video_2.mp4",
                "/media/missing_in_storage.mp4",
                "/media/evil.exe",
                "/media/sub/pub_video_1.mp4",
                "/media/..%2Fpub_video_1.mp4"
        }) {
            MvcResult res = executeMediaRequest(get(path));
            assertEquals(404, res.getResponse().getStatus(), "Expected 404 for path " + path);
            assertEquals("no-store", res.getResponse().getHeader(HttpHeaders.CACHE_CONTROL));
        }
    }

    private MvcResult executeMediaRequest(MockHttpServletRequestBuilder requestBuilder) throws Exception {
        MvcResult result = mockMvc.perform(requestBuilder).andReturn();
        if (result.getRequest().isAsyncStarted()) {
            return mockMvc.perform(asyncDispatch(result)).andReturn();
        }
        return result;
    }

    private byte[] createPng(int width, int height) throws Exception {
        BufferedImage img = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        g.setColor(Color.CYAN);
        g.fillRect(0, 0, width, height);
        g.dispose();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(img, "png", out);
        return out.toByteArray();
    }

    private void cleanUpAll() {
        inMemoryUploadObjects.clear();
        jdbcTemplate.execute("DELETE FROM video");
        jdbcTemplate.execute("DELETE FROM `user`");
    }
}
