package com.mos.upload.service;

import com.mos.testsupport.IntegrationTest;
import com.mos.common.BusinessException;
import com.mos.common.ErrorCode;
import com.mos.config.TestUploadObjectsConfig.InMemoryUploadObjects;
import com.mos.security.CurrentUser;
import com.mos.upload.UploadPolicy;
import com.mos.upload.model.dto.StartUploadRequest;
import com.mos.upload.model.enums.UploadStatus;
import com.mos.upload.model.vo.MergeUploadVO;
import com.mos.upload.model.vo.UploadProgressVO;
import com.mos.upload.model.vo.UploadSessionVO;
import com.mos.upload.model.vo.UploadUrlsVO;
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

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest
@ActiveProfiles("test")
@IntegrationTest
class UploadSessionsIntegrationTest {

    @Autowired
    private UploadSessions uploadSessions;

    @Autowired
    private InMemoryUploadObjects inMemoryUploadObjects;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void setUpTables() {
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
                CREATE TABLE IF NOT EXISTS `file` (
                    file_id     BIGINT        NOT NULL PRIMARY KEY,
                    file_hash   VARCHAR(64)   NOT NULL,
                    size_bytes  BIGINT        NOT NULL DEFAULT 0,
                    file_url    VARCHAR(2048) NOT NULL DEFAULT '',
                    create_time TIMESTAMP(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
                    update_time TIMESTAMP(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
                    is_delete   TINYINT       NOT NULL DEFAULT 0
                )
                """);

        cleanUpAll();
        jdbcTemplate.update("""
                INSERT INTO `user` (user_id, email, nickname, is_delete)
                VALUES (100001, 'u1@mos.local', 'UP1', 0),
                       (100002, 'u2@mos.local', 'UP2', 0)
                """);
    }

    @AfterEach
    void tearDown() {
        RequestContextHolder.resetRequestAttributes();
        cleanUpAll();
    }

    @Test
    void startReusesMatchingSessionAndEnforcesMaxThreeActiveSessions() {
        bindCurrentUser(100001L);

        StartUploadRequest req1 = startReq("00000000000000000000000000000001", 1024L, "mp4");
        UploadSessionVO s1 = uploadSessions.start(req1);
        UploadSessionVO reused = uploadSessions.start(startReq("00000000000000000000000000000001", 1024L, "VIDEO/MP4"));
        assertEquals(s1.uploadId(), reused.uploadId());

        uploadSessions.start(startReq("00000000000000000000000000000002", 2048L, "mp4"));
        uploadSessions.start(startReq("00000000000000000000000000000003", 3072L, "webm"));

        BusinessException quotaEx = assertThrows(BusinessException.class,
                () -> uploadSessions.start(startReq("00000000000000000000000000000004", 4096L, "mov")));
        assertEquals(ErrorCode.TOO_MANY_REQUESTS.getCode(), quotaEx.getCode());
    }

    @Test
    void rejectsCrossUserAccessToUrlsProgressAndMerge() {
        bindCurrentUser(100001L);
        UploadSessionVO session = uploadSessions.start(
                startReq("11111111111111111111111111111111", 1024L, "mp4"));

        bindCurrentUser(100002L);
        BusinessException urlsEx = assertThrows(BusinessException.class,
                () -> uploadSessions.getPresignedUrls(session.uploadId(), 0, 10));
        BusinessException progressEx = assertThrows(BusinessException.class,
                () -> uploadSessions.getProgress(session.uploadId()));
        BusinessException mergeEx = assertThrows(BusinessException.class,
                () -> uploadSessions.merge(session.uploadId()));

        assertEquals(ErrorCode.NO_AUTH_ERROR.getCode(), urlsEx.getCode());
        assertEquals(ErrorCode.NO_AUTH_ERROR.getCode(), progressEx.getCode());
        assertEquals(ErrorCode.NO_AUTH_ERROR.getCode(), mergeEx.getCode());
    }

    @Test
    void progressFiltersMismatchedChunkSizesAndMergeCompletesIdempotently() {
        bindCurrentUser(100001L);
        long totalSize = UploadPolicy.CHUNK_SIZE_BYTES + 256L;
        UploadSessionVO session = uploadSessions.start(
                startReq("22222222222222222222222222222222", totalSize, "mp4"));

        UploadUrlsVO urls = uploadSessions.getPresignedUrls(session.uploadId(), 0, null);
        assertEquals(2, urls.chunkCount());
        assertEquals(2, urls.urls().size());
        assertEquals(UploadPolicy.CHUNK_SIZE_BYTES, urls.urls().get(0).expectedSize());
        assertEquals(256L, urls.urls().get(1).expectedSize());

        byte[] chunk0 = new byte[(int) UploadPolicy.CHUNK_SIZE_BYTES];
        Arrays.fill(chunk0, (byte) 0x1A);
        byte[] badChunk1 = new byte[128];
        inMemoryUploadObjects.putChunk(session.uploadId(), 0, chunk0);
        inMemoryUploadObjects.putChunk(session.uploadId(), 1, badChunk1);
        // 越界分片序号（>= totalChunks）应被安全忽略，不导致 /progress 抛 400
        inMemoryUploadObjects.putChunk(session.uploadId(), 5, new byte[64]);

        UploadProgressVO partial = uploadSessions.getProgress(session.uploadId());
        assertEquals(List.of(0), partial.uploadedChunks());

        byte[] chunk1 = new byte[256];
        Arrays.fill(chunk1, (byte) 0x2B);
        inMemoryUploadObjects.putChunk(session.uploadId(), 1, chunk1);

        UploadProgressVO ready = uploadSessions.getProgress(session.uploadId());
        assertEquals(List.of(0, 1), ready.uploadedChunks());

        MergeUploadVO merged = uploadSessions.merge(session.uploadId());
        String expectedObject = "upload_" + session.uploadId() + "_1.mp4";
        assertEquals(UploadStatus.COMPLETE.name(), merged.status());
        assertEquals("/media/" + expectedObject, merged.fileUrl());
        assertTrue(inMemoryUploadObjects.hasObject(expectedObject));
        assertEquals("video/mp4", inMemoryUploadObjects.getContentType(expectedObject));

        byte[] combined = inMemoryUploadObjects.getObjectBytes(expectedObject);
        assertEquals((int) totalSize, combined.length);
        assertArrayEquals(chunk0, Arrays.copyOfRange(combined, 0, chunk0.length));
        assertArrayEquals(chunk1, Arrays.copyOfRange(combined, chunk0.length, combined.length));

        // 重复 merge 幂等返回相同结果，不重复写 file 表
        MergeUploadVO idempotent = uploadSessions.merge(session.uploadId());
        assertEquals(merged.fileUrl(), idempotent.fileUrl());
        assertEquals(1, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM `file`", Integer.class));

        // 完成后重新 start 同文件直接秒传复用
        UploadSessionVO instantReuse = uploadSessions.start(
                startReq("22222222222222222222222222222222", totalSize, "mp4"));
        assertEquals(session.uploadId(), instantReuse.uploadId());
        assertEquals(UploadStatus.COMPLETE.name(), instantReuse.status());
        assertEquals(merged.fileUrl(), instantReuse.fileUrl());
    }

    @Test
    void mergeRevertsToUploadingWhenChunksIncompleteOrComposeFails() {
        bindCurrentUser(100001L);
        long totalSize = UploadPolicy.CHUNK_SIZE_BYTES + 100L;
        UploadSessionVO session = uploadSessions.start(
                startReq("33333333333333333333333333333333", totalSize, "mp4"));

        inMemoryUploadObjects.putChunk(session.uploadId(), 0, new byte[(int) UploadPolicy.CHUNK_SIZE_BYTES]);
        BusinessException missingEx = assertThrows(BusinessException.class,
                () -> uploadSessions.merge(session.uploadId()));
        assertEquals(ErrorCode.PARAMS_ERROR.getCode(), missingEx.getCode());
        assertEquals("UPLOADING", jdbcTemplate.queryForObject(
                "SELECT status FROM upload_session WHERE upload_id = ?", String.class, session.uploadId()));

        inMemoryUploadObjects.putChunk(session.uploadId(), 1, new byte[100]);
        inMemoryUploadObjects.setBeforeComposeHook(target -> {
            throw new BusinessException(ErrorCode.OPERATION_ERROR, "模拟 MinIO 故障");
        });
        BusinessException composeEx = assertThrows(BusinessException.class,
                () -> uploadSessions.merge(session.uploadId()));
        assertEquals(ErrorCode.OPERATION_ERROR.getCode(), composeEx.getCode());
        assertEquals("UPLOADING", jdbcTemplate.queryForObject(
                "SELECT status FROM upload_session WHERE upload_id = ?", String.class, session.uploadId()));
        assertEquals(2L, jdbcTemplate.queryForObject(
                "SELECT fence FROM upload_session WHERE upload_id = ?", Long.class, session.uploadId()));
    }

    @Test
    void fencingAndLeasePreventStaleMergeFromOverwritingNewerWinner() throws Exception {
        bindCurrentUser(100001L);
        UploadSessionVO session = uploadSessions.start(
                startReq("44444444444444444444444444444444", 512L, "mp4"));
        inMemoryUploadObjects.putChunk(session.uploadId(), 0, new byte[512]);

        CountDownLatch requestAEnteredCompose = new CountDownLatch(1);
        CountDownLatch releaseRequestA = new CountDownLatch(1);
        String staleObject = "upload_" + session.uploadId() + "_1.mp4";
        String winnerObject = "upload_" + session.uploadId() + "_2.mp4";

        inMemoryUploadObjects.setBeforeComposeHook(target -> {
            if (staleObject.equals(target)) {
                requestAEnteredCompose.countDown();
                try {
                    assertTrue(releaseRequestA.await(10, TimeUnit.SECONDS));
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    throw new RuntimeException(ex);
                }
            }
        });

        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<MergeUploadVO> futureA = pool.submit(() -> {
                bindCurrentUser(100001L);
                try {
                    return uploadSessions.merge(session.uploadId());
                } finally {
                    RequestContextHolder.resetRequestAttributes();
                }
            });

            assertTrue(requestAEnteredCompose.await(5, TimeUnit.SECONDS));

            // 租约仍有效时，请求 B 无法抢占
            BusinessException activeLeaseEx = assertThrows(BusinessException.class,
                    () -> uploadSessions.merge(session.uploadId()));
            assertEquals(ErrorCode.CONFLICT_ERROR.getCode(), activeLeaseEx.getCode());

            // 模拟请求 A 的租约过期（与业务侧一致使用 UTC 时间），请求 B 以 fence=2 抢占并完成合并
            jdbcTemplate.update("UPDATE upload_session SET lease_until = ? WHERE upload_id = ?",
                    LocalDateTime.now(ZoneOffset.UTC).minusMinutes(1), session.uploadId());

            MergeUploadVO winnerResult = uploadSessions.merge(session.uploadId());
            assertEquals("/media/" + winnerObject, winnerResult.fileUrl());
            assertTrue(inMemoryUploadObjects.hasObject(winnerObject));

            // 放行卡住的请求 A，阶段 3 检测到栅栏失效后应拒绝提交并清理其孤儿产物
            releaseRequestA.countDown();
            Throwable exFromA = assertThrows(Exception.class, () -> futureA.get(10, TimeUnit.SECONDS)).getCause();
            assertTrue(exFromA instanceof BusinessException);
            assertEquals(ErrorCode.CONFLICT_ERROR.getCode(), ((BusinessException) exFromA).getCode());

            assertFalse(inMemoryUploadObjects.hasObject(staleObject));
            assertTrue(inMemoryUploadObjects.hasObject(winnerObject));
            assertEquals(1, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM `file`", Integer.class));
            assertEquals(2L, jdbcTemplate.queryForObject(
                    "SELECT fence FROM upload_session WHERE upload_id = ?", Long.class, session.uploadId()));
            assertEquals("/media/" + winnerObject, jdbcTemplate.queryForObject(
                    "SELECT file_url FROM upload_session WHERE upload_id = ?", String.class, session.uploadId()));
        } finally {
            releaseRequestA.countDown();
            pool.shutdownNow();
        }
    }

    private StartUploadRequest startReq(String hash, long sizeBytes, String fileType) {
        StartUploadRequest req = new StartUploadRequest();
        req.setFileHash(hash);
        req.setSizeBytes(sizeBytes);
        req.setFileType(fileType);
        return req;
    }

    private void cleanUpAll() {
        inMemoryUploadObjects.clear();
        jdbcTemplate.execute("DELETE FROM `file`");
        jdbcTemplate.execute("DELETE FROM upload_session");
        jdbcTemplate.execute("DELETE FROM `user`");
    }

    private void bindCurrentUser(long userId) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setAttribute(CurrentUser.REQUEST_USER_ID_ATTR, userId);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }
}
