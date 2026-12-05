package com.mos.danmaku.controller;

import com.mos.testsupport.IntegrationTest;
import com.mos.common.ErrorCode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@IntegrationTest
class BulletControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void setUp() {
        jdbcTemplate.execute("""
                CREATE TABLE IF NOT EXISTS `user` (
                    `user_id`   BIGINT       NOT NULL PRIMARY KEY,
                    `nickname`  VARCHAR(64)  NOT NULL DEFAULT '',
                    `is_delete` TINYINT      NOT NULL DEFAULT 0
                )
                """);
        jdbcTemplate.execute("""
                CREATE TABLE IF NOT EXISTS `video` (
                    `video_id`  BIGINT  NOT NULL PRIMARY KEY,
                    `user_id`   BIGINT  NOT NULL,
                    `status`    TINYINT NOT NULL DEFAULT 0,
                    `is_delete` TINYINT NOT NULL DEFAULT 0
                )
                """);
        jdbcTemplate.execute("""
                CREATE TABLE IF NOT EXISTS `video_stats` (
                    `video_id`        BIGINT  NOT NULL PRIMARY KEY,
                    `bullet_count`    BIGINT  NOT NULL DEFAULT 0,
                    `bullet_revision` BIGINT  NOT NULL DEFAULT 0,
                    `is_delete`       TINYINT NOT NULL DEFAULT 0
                )
                """);
        jdbcTemplate.execute("""
                CREATE TABLE IF NOT EXISTS `bullet` (
                    `bullet_id`     BIGINT       NOT NULL PRIMARY KEY,
                    `video_id`      BIGINT       NOT NULL,
                    `user_id`       BIGINT       NOT NULL,
                    `content`       VARCHAR(512) NOT NULL DEFAULT '',
                    `color`         VARCHAR(32)  NOT NULL DEFAULT '#FFFFFF',
                    `playback_time` DOUBLE       NOT NULL DEFAULT 0,
                    `like_count`    BIGINT       NOT NULL DEFAULT 0,
                    `create_time`   TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3)
                )
                """);

        jdbcTemplate.update("DELETE FROM bullet");
        jdbcTemplate.update("DELETE FROM video_stats");
        jdbcTemplate.update("DELETE FROM video");
        jdbcTemplate.update("DELETE FROM `user`");

        jdbcTemplate.update("INSERT INTO `user` (user_id, nickname, is_delete) VALUES (1001, 'u1', 0)");
        jdbcTemplate.update("INSERT INTO video (video_id, user_id, status, is_delete) VALUES (200001, 1001, 2, 0)");
        jdbcTemplate.update("INSERT INTO video_stats (video_id, bullet_count, bullet_revision, is_delete) VALUES (200001, 2, 4, 0)");
        jdbcTemplate.update("INSERT INTO video (video_id, user_id, status, is_delete) VALUES (200002, 1001, 0, 0)");
        jdbcTemplate.update("INSERT INTO video_stats (video_id, bullet_count, bullet_revision, is_delete) VALUES (200002, 0, 1, 0)");

        Timestamp createTime = Timestamp.valueOf(LocalDateTime.ofInstant(
                Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC));
        jdbcTemplate.update(
                "INSERT INTO bullet (bullet_id, video_id, user_id, content, color, playback_time, like_count, create_time) "
                        + "VALUES (5001, 200001, 1001, '第一条弹幕', '#FFFFFF', 10.5, 0, ?)",
                createTime
        );
        jdbcTemplate.update(
                "INSERT INTO bullet (bullet_id, video_id, user_id, content, color, playback_time, like_count, create_time) "
                        + "VALUES (5002, 200001, 1001, '第二条弹幕', '#FF0000', 22.0, 3, ?)",
                createTime
        );
    }

    @Test
    void shouldAllowPublicAccessWithoutAuthorizationHeaderAndReturnWindow() throws Exception {
        mockMvc.perform(get("/video/bullets/window")
                        .param("videoId", "200001"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.videoId").value("200001"))
                .andExpect(jsonPath("$.data.bucket").value(0))
                .andExpect(jsonPath("$.data.startTime").value(0.0))
                .andExpect(jsonPath("$.data.endTime").value(60.0))
                .andExpect(jsonPath("$.data.version").value("4"))
                .andExpect(jsonPath("$.data.hasMore").value(false))
                .andExpect(jsonPath("$.data.items.length()").value(2))
                .andExpect(jsonPath("$.data.items[0].bulletId").value("5001"))
                .andExpect(jsonPath("$.data.items[0].content").value("第一条弹幕"))
                .andExpect(jsonPath("$.data.items[1].bulletId").value("5002"))
                .andExpect(jsonPath("$.data.items[1].color").value("#FF0000"));
    }

    @Test
    void shouldSupportCursorAndLimitParamsPublicly() throws Exception {
        mockMvc.perform(get("/video/bullets/window")
                        .param("videoId", "200001")
                        .param("bucket", "0")
                        .param("afterTime", "10.5")
                        .param("afterId", "5001")
                        .param("limit", "10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.items.length()").value(1))
                .andExpect(jsonPath("$.data.items[0].bulletId").value("5002"))
                .andExpect(jsonPath("$.data.hasMore").value(false));
    }

    @Test
    void shouldReturnBusinessErrorCodesForInvalidCursorOrHiddenVideo() throws Exception {
        mockMvc.perform(get("/video/bullets/window")
                        .param("videoId", "200001")
                        .param("afterTime", "10.5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(ErrorCode.PARAMS_ERROR.getCode()));

        mockMvc.perform(get("/video/bullets/window")
                        .param("videoId", "200002"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(ErrorCode.NOT_FOUND_ERROR.getCode()));
    }
}
