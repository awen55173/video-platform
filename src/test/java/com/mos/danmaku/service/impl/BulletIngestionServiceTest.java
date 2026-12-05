package com.mos.danmaku.service.impl;

import com.mos.testsupport.IntegrationTest;
import com.mos.common.BusinessException;
import com.mos.common.ErrorCode;
import com.mos.danmaku.model.event.DanmakuEvent;
import com.mos.danmaku.service.BulletIngestionService;
import com.mos.danmaku.service.BulletIngestionService.BatchPersistResult;
import com.mos.danmaku.service.BulletPayloadHasher;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

@SpringBootTest
@ActiveProfiles("test")
@IntegrationTest
class BulletIngestionServiceTest {

    @Autowired
    private BulletIngestionService bulletIngestionService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void setUpTablesAndSeedData() {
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
        jdbcTemplate.execute("""
                CREATE TABLE IF NOT EXISTS `deleted_bullet` (
                    `bullet_id`    BIGINT      NOT NULL PRIMARY KEY,
                    `video_id`     BIGINT      NOT NULL,
                    `user_id`      BIGINT      NOT NULL,
                    `payload_hash` CHAR(64)    NOT NULL,
                    `deleted_at`   TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3)
                )
                """);

        jdbcTemplate.update("DELETE FROM deleted_bullet");
        jdbcTemplate.update("DELETE FROM bullet");
        jdbcTemplate.update("DELETE FROM video_stats");
        jdbcTemplate.update("DELETE FROM video");
        jdbcTemplate.update("DELETE FROM `user`");

        jdbcTemplate.update("INSERT INTO `user` (user_id, nickname, is_delete) VALUES (1001, 'u1', 0)");
        jdbcTemplate.update("INSERT INTO `user` (user_id, nickname, is_delete) VALUES (1002, 'u2', 0)");
        jdbcTemplate.update("INSERT INTO `user` (user_id, nickname, is_delete) VALUES (1003, 'deletedUser', 1)");

        // 200001 & 200002: 已发布；200003: 已下架；200004: 逻辑删除
        jdbcTemplate.update("INSERT INTO video (video_id, user_id, status, is_delete) VALUES (200001, 1001, 2, 0)");
        jdbcTemplate.update("INSERT INTO video_stats (video_id, bullet_count, bullet_revision, is_delete) VALUES (200001, 0, 0, 0)");

        jdbcTemplate.update("INSERT INTO video (video_id, user_id, status, is_delete) VALUES (200002, 1001, 2, 0)");
        jdbcTemplate.update("INSERT INTO video_stats (video_id, bullet_count, bullet_revision, is_delete) VALUES (200002, 5, 3, 0)");

        jdbcTemplate.update("INSERT INTO video (video_id, user_id, status, is_delete) VALUES (200003, 1001, 0, 0)");
        jdbcTemplate.update("INSERT INTO video_stats (video_id, bullet_count, bullet_revision, is_delete) VALUES (200003, 0, 0, 0)");

        jdbcTemplate.update("INSERT INTO video (video_id, user_id, status, is_delete) VALUES (200004, 1001, 2, 1)");
        jdbcTemplate.update("INSERT INTO video_stats (video_id, bullet_count, bullet_revision, is_delete) VALUES (200004, 0, 0, 0)");
    }

    @Test
    void persistsMultiVideoBatchAtomicallyAndUpdatesCountsAndRevisions() {
        Instant t1 = Instant.parse("2026-12-03T06:30:01.125Z");
        Instant t2 = Instant.parse("2026-12-03T06:30:02.250Z");
        Instant t3 = Instant.parse("2026-12-03T06:30:03.500Z");

        // 故意传入无序的 videoId（200002 在 200001 前），验证按升序加锁与统计累加正常
        List<DanmakuEvent> batch = List.of(
                new DanmakuEvent(9001L, 200002L, 1001L, "  高能  ", "#a1b2c3", 10.5, t1),
                new DanmakuEvent(9002L, 200001L, 1002L, "第一条", "#ffffff", 1.25, t2),
                new DanmakuEvent(9003L, 200001L, 1001L, "第二条", "#00FF00", 2.75, t3)
        );

        BatchPersistResult result = bulletIngestionService.persistBatch(batch);
        assertEquals(new BatchPersistResult(3, 3, 0, 0, 0), result);
        assertEquals(3, countBullets());

        Map<String, Object> b1 = jdbcTemplate.queryForMap(
                "SELECT video_id, user_id, content, color, playback_time, create_time FROM bullet WHERE bullet_id = 9001");
        assertEquals("高能", b1.get("content"));
        assertEquals("#A1B2C3", b1.get("color"));
        LocalDateTime storedUtc = ((Timestamp) b1.get("create_time")).toLocalDateTime();
        assertEquals(LocalDateTime.ofInstant(t1, ZoneOffset.UTC), storedUtc);

        assertVideoStats(200001L, 2L, 1L);
        assertVideoStats(200002L, 6L, 4L);
    }

    @Test
    void deduplicatesIdenticalEventsWithinBatchAndRollsBackOnInBatchConflict() {
        Instant now = Instant.parse("2026-12-03T06:31:00Z");
        DanmakuEvent e1 = new DanmakuEvent(9101L, 200001L, 1001L, "同一条", "#aabbcc", 3.0, now);
        DanmakuEvent e1Dup = new DanmakuEvent(9101L, 200001L, 1001L, " 同一条 ", "#AABBCC", 3.0, now.plusSeconds(1));
        DanmakuEvent e2 = new DanmakuEvent(9102L, 200001L, 1002L, "正常弹幕", "#FFFFFF", 4.0, now);

        BatchPersistResult res = bulletIngestionService.persistBatch(List.of(e1, e1Dup, e2));
        assertEquals(new BatchPersistResult(3, 2, 1, 0, 0), res);
        assertEquals(2, countBullets());
        assertVideoStats(200001L, 2L, 1L);

        // 批内 bulletId 相同但内容不同 -> 冲突回滚整批
        List<DanmakuEvent> conflicting = List.of(
                new DanmakuEvent(9103L, 200001L, 1001L, "正常", "#FFFFFF", 1.0, now),
                new DanmakuEvent(9104L, 200001L, 1001L, "版本A", "#FFFFFF", 2.0, now),
                new DanmakuEvent(9104L, 200001L, 1001L, "版本B", "#FFFFFF", 2.0, now)
        );
        BusinessException ex = assertThrows(BusinessException.class,
                () -> bulletIngestionService.persistBatch(conflicting));
        assertEquals(ErrorCode.CONFLICT_ERROR.getCode(), ex.getCode());
        assertEquals(2, countBullets());
        assertVideoStats(200001L, 2L, 1L);
    }

    @Test
    void skipsExistingDbDuplicateIdempotentlyAndThrowsOnDbContentConflict() {
        Instant now = Instant.parse("2026-12-03T06:32:00Z");
        DanmakuEvent e1 = new DanmakuEvent(9201L, 200001L, 1001L, "幂等测试", "#FFFFFF", 5.0, now);
        assertEquals(1, bulletIngestionService.persistBatch(List.of(e1)).insertedCount());
        assertVideoStats(200001L, 1L, 1L);

        // 重复投递同一消息 -> 跳过且不重复加计数或版本号
        BatchPersistResult replay = bulletIngestionService.persistBatch(List.of(e1));
        assertEquals(new BatchPersistResult(1, 0, 0, 1, 0), replay);
        assertEquals(1, countBullets());
        assertVideoStats(200001L, 1L, 1L);

        // 同 ID 但内容不同 + 同批另一条有效消息 -> 整批回滚
        DanmakuEvent newValid = new DanmakuEvent(9202L, 200001L, 1001L, "同批正常弹幕", "#FFFFFF", 6.0, now);
        DanmakuEvent tampered = new DanmakuEvent(9201L, 200001L, 1001L, "被篡改内容", "#FFFFFF", 5.0, now);
        BusinessException ex = assertThrows(BusinessException.class,
                () -> bulletIngestionService.persistBatch(List.of(newValid, tampered)));
        assertEquals(ErrorCode.CONFLICT_ERROR.getCode(), ex.getCode());
        assertEquals(1, countBullets());
        assertVideoStats(200001L, 1L, 1L);
    }

    @Test
    void skipsDeletedTombstoneResurrectionAndRejectsTombstoneConflict() {
        Instant now = Instant.parse("2026-12-03T06:33:00Z");
        DanmakuEvent deletedEvent = new DanmakuEvent(9301L, 200001L, 1001L, "已删弹幕", "#FF0000", 8.0, now);
        String hash = BulletPayloadHasher.sha256Hex(deletedEvent);
        jdbcTemplate.update(
                "INSERT INTO deleted_bullet (bullet_id, video_id, user_id, payload_hash) VALUES (?, ?, ?, ?)",
                9301L, 200001L, 1001L, hash);

        DanmakuEvent normalEvent = new DanmakuEvent(9302L, 200001L, 1002L, "幸存弹幕", "#FFFFFF", 9.0, now);
        BatchPersistResult res = bulletIngestionService.persistBatch(List.of(deletedEvent, normalEvent));
        assertEquals(new BatchPersistResult(2, 1, 0, 0, 1), res);
        assertEquals(1, countBullets());
        assertVideoStats(200001L, 1L, 1L);

        // 全部命中墓碑时直接返回，不自增 bullet_revision
        BatchPersistResult onlyTombstone = bulletIngestionService.persistBatch(List.of(deletedEvent));
        assertEquals(new BatchPersistResult(1, 0, 0, 0, 1), onlyTombstone);
        assertVideoStats(200001L, 1L, 1L);

        // 同 bulletId 命中墓碑但内容指纹不一致 -> 冲突回滚
        DanmakuEvent mismatchTombstone = new DanmakuEvent(9301L, 200001L, 1001L, "不同内容", "#FF0000", 8.0, now);
        DanmakuEvent innocent = new DanmakuEvent(9303L, 200001L, 1001L, "无辜弹幕", "#FFFFFF", 10.0, now);
        BusinessException ex = assertThrows(BusinessException.class,
                () -> bulletIngestionService.persistBatch(List.of(innocent, mismatchTombstone)));
        assertEquals(ErrorCode.CONFLICT_ERROR.getCode(), ex.getCode());
        assertEquals(1, countBullets());
    }

    @Test
    void rollsBackWholeBatchWhenVideoOrUserMissingUnpublishedOrInvalid() {
        Instant now = Instant.parse("2026-12-03T06:34:00Z");
        DanmakuEvent good = new DanmakuEvent(9401L, 200001L, 1001L, "正常", "#FFFFFF", 1.0, now);

        for (long badVideoId : new long[]{999999L, 200003L, 200004L}) {
            DanmakuEvent badVideo = new DanmakuEvent(9402L, badVideoId, 1001L, "坏视频", "#FFFFFF", 2.0, now);
            BusinessException ex = assertThrows(BusinessException.class,
                    () -> bulletIngestionService.persistBatch(List.of(good, badVideo)));
            assertEquals(ErrorCode.NOT_FOUND_ERROR.getCode(), ex.getCode());
            assertEquals(0, countBullets());
            assertVideoStats(200001L, 0L, 0L);
        }

        // 不存在或已删除的用户 -> 整批回滚
        for (long badUserId : new long[]{888888L, 1003L}) {
            DanmakuEvent badUser = new DanmakuEvent(9403L, 200001L, badUserId, "坏用户", "#FFFFFF", 2.0, now);
            BusinessException ex = assertThrows(BusinessException.class,
                    () -> bulletIngestionService.persistBatch(List.of(good, badUser)));
            assertEquals(ErrorCode.NOT_FOUND_ERROR.getCode(), ex.getCode());
            assertEquals(0, countBullets());
        }

        // 批次边界校验
        BusinessException emptyEx = assertThrows(BusinessException.class,
                () -> bulletIngestionService.persistBatch(List.of()));
        assertEquals(ErrorCode.PARAMS_ERROR.getCode(), emptyEx.getCode());

        List<DanmakuEvent> oversized = new ArrayList<>();
        for (int i = 1; i <= BulletIngestionService.MAX_BATCH_SIZE + 1; i++) {
            oversized.add(new DanmakuEvent(9500L + i, 200001L, 1001L, "m" + i, "#FFFFFF", i, now));
        }
        BusinessException overEx = assertThrows(BusinessException.class,
                () -> bulletIngestionService.persistBatch(oversized));
        assertEquals(ErrorCode.PARAMS_ERROR.getCode(), overEx.getCode());

        // 颜色格式非法 -> PARAMS_ERROR
        DanmakuEvent badColor = new DanmakuEvent(9404L, 200001L, 1001L, "颜色错", "red", 2.0, now);
        BusinessException colorEx = assertThrows(BusinessException.class,
                () -> bulletIngestionService.persistBatch(List.of(badColor)));
        assertEquals(ErrorCode.PARAMS_ERROR.getCode(), colorEx.getCode());
    }

    @Test
    void persistsSingleEventInNewTransaction() {
        Instant now = Instant.parse("2026-12-03T06:35:00Z");
        DanmakuEvent single = new DanmakuEvent(9601L, 200001L, 1001L, "独立事务单条", "#FFFFFF", 7.5, now);
        BatchPersistResult res = bulletIngestionService.persistSingleInNewTransaction(single);
        assertEquals(new BatchPersistResult(1, 1, 0, 0, 0), res);
        assertEquals(1, countBullets());
        assertVideoStats(200001L, 1L, 1L);
    }

    @Test
    void skipsExistingAndTombstoneRedeliveryEvenAfterVideoIsOfflineOrDeleted() {
        Instant now = Instant.parse("2026-12-03T06:36:00Z");
        DanmakuEvent persisted = new DanmakuEvent(9701L, 200001L, 1001L, "下架前已入库", "#FFFFFF", 5.0, now);
        assertEquals(new BatchPersistResult(1, 1, 0, 0, 0), bulletIngestionService.persistBatch(List.of(persisted)));

        DanmakuEvent tombstoned = new DanmakuEvent(9702L, 200001L, 1001L, "下架前已删除", "#FF0000", 6.0, now);
        jdbcTemplate.update(
                "INSERT INTO deleted_bullet (bullet_id, video_id, user_id, payload_hash) VALUES (?, ?, ?, ?)",
                9702L, 200001L, 1001L, BulletPayloadHasher.sha256Hex(tombstoned));

        // 创作者下架视频 (status = 0)，随后 MQ 重投旧消息与墓碑消息应幂等跳过而非沦为毒丸
        jdbcTemplate.update("UPDATE video SET status = 0 WHERE video_id = 200001");
        assertEquals(new BatchPersistResult(1, 0, 0, 1, 0),
                bulletIngestionService.persistBatch(List.of(persisted)));
        assertEquals(new BatchPersistResult(1, 0, 0, 0, 1),
                bulletIngestionService.persistBatch(List.of(tombstoned)));
        assertVideoStats(200001L, 1L, 1L);

        // 创作者进一步逻辑删除视频 (is_delete = 1)，重投旧消息与墓碑消息仍应幂等跳过
        jdbcTemplate.update("UPDATE video SET status = 2, is_delete = 1 WHERE video_id = 200001");
        assertEquals(new BatchPersistResult(2, 0, 0, 1, 1),
                bulletIngestionService.persistBatch(List.of(persisted, tombstoned)));
        assertVideoStats(200001L, 1L, 1L);

        // 但针对已下架/已删除视频的全新弹幕仍必须拒绝并抛出 NOT_FOUND_ERROR
        DanmakuEvent brandNew = new DanmakuEvent(9703L, 200001L, 1001L, "下架后新弹幕", "#FFFFFF", 7.0, now);
        BusinessException ex = assertThrows(BusinessException.class,
                () -> bulletIngestionService.persistBatch(List.of(persisted, brandNew)));
        assertEquals(ErrorCode.NOT_FOUND_ERROR.getCode(), ex.getCode());
        assertEquals(1, countBullets());
    }

    private int countBullets() {
        Integer count = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bullet", Integer.class);
        return count == null ? 0 : count;
    }

    private void assertVideoStats(long videoId, long expectedCount, long expectedRevision) {
        Map<String, Object> stats = jdbcTemplate.queryForMap(
                "SELECT bullet_count, bullet_revision FROM video_stats WHERE video_id = ?", videoId);
        assertEquals(expectedCount, ((Number) stats.get("bullet_count")).longValue());
        assertEquals(expectedRevision, ((Number) stats.get("bullet_revision")).longValue());
    }
}
