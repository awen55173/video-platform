package com.mos.upload.service;

import com.mos.testsupport.IntegrationTest;
import com.mos.config.TestUploadObjectsConfig.InMemoryUploadObjects;
import com.mos.upload.UploadPolicy;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.time.LocalDateTime;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest
@ActiveProfiles("test")
@IntegrationTest
class UploadCleanupIntegrationTest {

    @Autowired
    private UploadCleanupService uploadCleanupService;

    @Autowired
    private InMemoryUploadObjects inMemoryUploadObjects;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void setUpTables() {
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

        cleanUpAll();
    }

    @AfterEach
    void tearDown() {
        cleanUpAll();
    }

    @Test
    void cleansExpiredChunksAndUnreferencedMergedFilesWhilePreservingReferencedAndGraceSessions() {
        LocalDateTime nowUtc = LocalDateTime.now(ZoneOffset.UTC);
        LocalDateTime pastCutoff = nowUtc.minus(UploadPolicy.CLEANUP_GRACE_PERIOD).minusMinutes(10);
        LocalDateTime insideGrace = nowUtc.minusMinutes(10);

        // 1. 超过宽限期的 UPLOADING 会话：应清理分片并记录 cleaned_at
        insertSession("u-exp-uploading", "UPLOADING", null, pastCutoff, null);
        inMemoryUploadObjects.putChunk("u-exp-uploading", 0, new byte[128]);
        inMemoryUploadObjects.putChunk("u-exp-uploading", 1, new byte[128]);

        // 2. 超过宽限期且未被引用的 COMPLETE 会话：应清理分片与合并产物并记录 cleaned_at
        insertSession("u-exp-unreferenced", "COMPLETE", "/media/upload_u-exp-unreferenced_1.mp4", pastCutoff, null);
        inMemoryUploadObjects.putChunk("u-exp-unreferenced", 0, new byte[128]);
        inMemoryUploadObjects.putObject("upload_u-exp-unreferenced_1.mp4", new byte[128], "video/mp4");

        // 3. 超过宽限期但已被视频（含待审核 status=1）引用的 COMPLETE 会话：清理分片与旧 fence 孤儿产物，保留被引用的最终产物
        insertSession("u-exp-referenced", "COMPLETE", "/media/upload_u-exp-referenced_2.mp4", pastCutoff, null);
        inMemoryUploadObjects.putChunk("u-exp-referenced", 0, new byte[128]);
        inMemoryUploadObjects.putObject("upload_u-exp-referenced_1.mp4", new byte[128], "video/mp4");
        inMemoryUploadObjects.putObject("upload_u-exp-referenced_2.mp4", new byte[128], "video/mp4");
        jdbcTemplate.update("""
                INSERT INTO video (video_id, user_id, category_id, title, file_url, status, is_delete)
                VALUES (200001, 100001, 7, '待审核引用视频', '/media/upload_u-exp-referenced_2.mp4', 1, 0)
                """);

        // 4. 仍在 30 分钟宽限期内的过期会话：不应被清理
        insertSession("u-in-grace", "UPLOADING", null, insideGrace, null);
        inMemoryUploadObjects.putChunk("u-in-grace", 0, new byte[128]);

        // 5. expires_at 已过宽限期但合并租约 lease_until 仍在宽限期内：不应被清理
        insertSession("u-active-lease", "MERGING", null, pastCutoff, insideGrace);
        inMemoryUploadObjects.putChunk("u-active-lease", 0, new byte[128]);

        int cleaned = uploadCleanupService.cleanupExpiredSessions();
        assertEquals(3, cleaned);

        assertTrue(inMemoryUploadObjects.listChunks("u-exp-uploading").isEmpty());
        assertNotNull(cleanedAt("u-exp-uploading"));

        assertTrue(inMemoryUploadObjects.listChunks("u-exp-unreferenced").isEmpty());
        assertFalse(inMemoryUploadObjects.hasObject("upload_u-exp-unreferenced_1.mp4"));
        assertNotNull(cleanedAt("u-exp-unreferenced"));

        assertTrue(inMemoryUploadObjects.listChunks("u-exp-referenced").isEmpty());
        assertFalse(inMemoryUploadObjects.hasObject("upload_u-exp-referenced_1.mp4"));
        assertTrue(inMemoryUploadObjects.hasObject("upload_u-exp-referenced_2.mp4"));
        assertNotNull(cleanedAt("u-exp-referenced"));

        assertEquals(1, inMemoryUploadObjects.listChunks("u-in-grace").size());
        assertNull(cleanedAt("u-in-grace"));

        assertEquals(1, inMemoryUploadObjects.listChunks("u-active-lease").size());
        assertNull(cleanedAt("u-active-lease"));
    }

    @Test
    void processesExpiredSessionsInSmallBatchesOfThree() {
        LocalDateTime nowUtc = LocalDateTime.now(ZoneOffset.UTC);
        LocalDateTime baseExpired = nowUtc.minus(UploadPolicy.CLEANUP_GRACE_PERIOD).minusHours(2);

        for (int i = 0; i < 5; i++) {
            String id = "u-batch-" + i;
            insertSession(id, "UPLOADING", null, baseExpired.plusMinutes(i), null);
            inMemoryUploadObjects.putChunk(id, 0, new byte[64]);
        }

        int firstBatch = uploadCleanupService.cleanupExpiredSessions();
        assertEquals(3, firstBatch);
        assertNotNull(cleanedAt("u-batch-0"));
        assertNotNull(cleanedAt("u-batch-1"));
        assertNotNull(cleanedAt("u-batch-2"));
        assertNull(cleanedAt("u-batch-3"));
        assertNull(cleanedAt("u-batch-4"));

        int secondBatch = uploadCleanupService.cleanupExpiredSessions();
        assertEquals(2, secondBatch);
        assertNotNull(cleanedAt("u-batch-3"));
        assertNotNull(cleanedAt("u-batch-4"));

        assertEquals(0, uploadCleanupService.cleanupExpiredSessions());
    }

    private void insertSession(
            String uploadId, String status, String fileUrl, LocalDateTime expiresAt, LocalDateTime leaseUntil) {
        jdbcTemplate.update("""
                INSERT INTO upload_session (upload_id, owner_id, file_hash, size_bytes, file_type, status, fence, lease_until, file_url, expires_at)
                VALUES (?, 100001, '00000000000000000000000000000001', 128, 'mp4', ?, 1, ?, ?, ?)
                """, uploadId, status, leaseUntil, fileUrl, expiresAt);
    }

    private Object cleanedAt(String uploadId) {
        return jdbcTemplate.queryForObject(
                "SELECT cleaned_at FROM upload_session WHERE upload_id = ?", Object.class, uploadId);
    }

    private void cleanUpAll() {
        inMemoryUploadObjects.clear();
        jdbcTemplate.execute("DELETE FROM video");
        jdbcTemplate.execute("DELETE FROM upload_session");
    }
}
