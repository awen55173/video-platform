package com.mos.upload;

import com.mos.testsupport.UnitTest;
import com.mos.common.BusinessException;
import com.mos.common.ErrorCode;
import org.junit.jupiter.api.Test;

import java.util.OptionalInt;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@UnitTest
class UploadPolicyTest {

    @Test
    void validatesFileSizeBoundaries() {
        UploadPolicy.validateFileSize(1L);
        UploadPolicy.validateFileSize(UploadPolicy.CHUNK_SIZE_BYTES);
        UploadPolicy.validateFileSize(UploadPolicy.MAX_FILE_SIZE_BYTES);

        assertParamsError(() -> UploadPolicy.validateFileSize(0L));
        assertParamsError(() -> UploadPolicy.validateFileSize(-10L));
        assertParamsError(() -> UploadPolicy.validateFileSize(UploadPolicy.MAX_FILE_SIZE_BYTES + 1));
    }

    @Test
    void calculatesChunkCountAndExpectedChunkSizes() {
        assertEquals(1, UploadPolicy.chunkCount(1L));
        assertEquals(1, UploadPolicy.chunkCount(UploadPolicy.CHUNK_SIZE_BYTES));
        assertEquals(2, UploadPolicy.chunkCount(UploadPolicy.CHUNK_SIZE_BYTES + 1));
        assertEquals(615, UploadPolicy.chunkCount(UploadPolicy.MAX_FILE_SIZE_BYTES));
        assertEquals(UploadPolicy.MAX_CHUNK_COUNT, UploadPolicy.chunkCount(UploadPolicy.MAX_FILE_SIZE_BYTES));

        long fileSize = UploadPolicy.CHUNK_SIZE_BYTES * 2 + 1234L;
        assertEquals(3, UploadPolicy.chunkCount(fileSize));
        assertEquals(UploadPolicy.CHUNK_SIZE_BYTES, UploadPolicy.expectedChunkSize(fileSize, 0));
        assertEquals(UploadPolicy.CHUNK_SIZE_BYTES, UploadPolicy.expectedChunkSize(fileSize, 1));
        assertEquals(1234L, UploadPolicy.expectedChunkSize(fileSize, 2));

        // 恰好整除时，最后一片也应是完整的 5MB
        long exactTwoChunks = UploadPolicy.CHUNK_SIZE_BYTES * 2;
        assertEquals(UploadPolicy.CHUNK_SIZE_BYTES, UploadPolicy.expectedChunkSize(exactTwoChunks, 1));

        // 3GB 边界末片精确大小
        long maxLastChunk = UploadPolicy.MAX_FILE_SIZE_BYTES % UploadPolicy.CHUNK_SIZE_BYTES;
        assertEquals(maxLastChunk, UploadPolicy.expectedChunkSize(UploadPolicy.MAX_FILE_SIZE_BYTES, 614));

        assertParamsError(() -> UploadPolicy.expectedChunkSize(fileSize, -1));
        assertParamsError(() -> UploadPolicy.expectedChunkSize(fileSize, 3));
    }

    @Test
    void resolvesUrlBatchRanges() {
        UploadPolicy.ChunkRange firstBatch = UploadPolicy.resolveUrlBatchRange(70, 0, null);
        assertEquals(0, firstBatch.startIndex());
        assertEquals(32, firstBatch.endExclusive());
        assertEquals(32, firstBatch.size());
        assertFalse(firstBatch.isEmpty());

        UploadPolicy.ChunkRange lastBatch = UploadPolicy.resolveUrlBatchRange(70, 64, 32);
        assertEquals(64, lastBatch.startIndex());
        assertEquals(70, lastBatch.endExclusive());
        assertEquals(6, lastBatch.size());

        UploadPolicy.ChunkRange emptyBatch = UploadPolicy.resolveUrlBatchRange(70, 70, 10);
        assertEquals(70, emptyBatch.startIndex());
        assertEquals(70, emptyBatch.endExclusive());
        assertTrue(emptyBatch.isEmpty());

        assertParamsError(() -> UploadPolicy.resolveUrlBatchRange(0, 0, 10));
        assertParamsError(() -> UploadPolicy.resolveUrlBatchRange(10, -1, 10));
        assertParamsError(() -> UploadPolicy.resolveUrlBatchRange(10, 0, 0));
        assertParamsError(() -> UploadPolicy.resolveUrlBatchRange(10, 0, 33));
    }

    @Test
    void normalizesAndValidatesFileTypesAndContentTypes() {
        assertEquals("mp4", UploadPolicy.normalizeAndValidateFileType("MP4"));
        assertEquals("mp4", UploadPolicy.normalizeAndValidateFileType(" .mp4 "));
        assertEquals("mp4", UploadPolicy.normalizeAndValidateFileType("video/mp4"));
        assertEquals("webm", UploadPolicy.normalizeAndValidateFileType("video/webm"));
        assertEquals("mov", UploadPolicy.normalizeAndValidateFileType("VIDEO/QUICKTIME"));

        assertEquals("video/mp4", UploadPolicy.contentTypeFor("mp4"));
        assertEquals("video/webm", UploadPolicy.contentTypeFor(".webm"));
        assertEquals("video/quicktime", UploadPolicy.contentTypeFor("mov"));

        assertParamsError(() -> UploadPolicy.normalizeAndValidateFileType(null));
        assertParamsError(() -> UploadPolicy.normalizeAndValidateFileType(" "));
        assertParamsError(() -> UploadPolicy.normalizeAndValidateFileType("avi"));
        assertParamsError(() -> UploadPolicy.normalizeAndValidateFileType("application/octet-stream"));
    }

    @Test
    void validatesAndNormalizesMd5Hash() {
        assertEquals("0123456789abcdef0123456789abcdef",
                UploadPolicy.validateFileHash(" 0123456789ABCDEF0123456789abcdef "));

        assertParamsError(() -> UploadPolicy.validateFileHash(null));
        assertParamsError(() -> UploadPolicy.validateFileHash(""));
        assertParamsError(() -> UploadPolicy.validateFileHash("0123456789abcdef"));
        assertParamsError(() -> UploadPolicy.validateFileHash("0123456789abcdef0123456789abcdeg"));
    }

    @Test
    void buildsObjectKeysAndParsesChunkIndexesSafely() {
        String uploadId = "550e8400-e29b-41d4-a716-446655440000";
        assertEquals("uploads/" + uploadId + "/chunks/", UploadPolicy.chunkPrefix(uploadId));
        assertEquals("uploads/" + uploadId + "/chunks/0", UploadPolicy.chunkObjectKey(uploadId, 0));
        assertEquals("uploads/" + uploadId + "/chunks/614", UploadPolicy.chunkObjectKey(uploadId, 614));

        assertEquals(OptionalInt.of(0),
                UploadPolicy.parseChunkIndex(uploadId, "uploads/" + uploadId + "/chunks/0"));
        assertEquals(OptionalInt.of(614),
                UploadPolicy.parseChunkIndex(uploadId, "uploads/" + uploadId + "/chunks/614"));

        // 前导零、越界、路径穿越、非数字与前缀不匹配均应安全返回 empty
        assertTrue(UploadPolicy.parseChunkIndex(uploadId, "uploads/" + uploadId + "/chunks/01").isEmpty());
        assertTrue(UploadPolicy.parseChunkIndex(uploadId, "uploads/" + uploadId + "/chunks/615").isEmpty());
        assertTrue(UploadPolicy.parseChunkIndex(uploadId, "uploads/" + uploadId + "/chunks/-1").isEmpty());
        assertTrue(UploadPolicy.parseChunkIndex(uploadId, "uploads/" + uploadId + "/chunks/abc").isEmpty());
        assertTrue(UploadPolicy.parseChunkIndex(uploadId, "uploads/" + uploadId + "/chunks/1/extra").isEmpty());
        assertTrue(UploadPolicy.parseChunkIndex(uploadId, "uploads/other/chunks/1").isEmpty());
        assertTrue(UploadPolicy.parseChunkIndex("../bad", "uploads/../bad/chunks/1").isEmpty());

        assertEquals("upload_" + uploadId + "_2.mp4",
                UploadPolicy.mergedObjectName(uploadId, 2L, "video/mp4"));
        assertEquals("/media/upload_" + uploadId + "_2.mp4",
                UploadPolicy.mediaUrl("upload_" + uploadId + "_2.mp4"));

        assertParamsError(() -> UploadPolicy.chunkObjectKey(uploadId, -1));
        assertParamsError(() -> UploadPolicy.chunkObjectKey(uploadId, 615));
        assertParamsError(() -> UploadPolicy.mergedObjectName(uploadId, 0L, "mp4"));
        assertParamsError(() -> UploadPolicy.mergedObjectName("../evil", 1L, "mp4"));
        assertParamsError(() -> UploadPolicy.mediaUrl("../secret.mp4"));
    }

    @Test
    void detectsValidCoverMagicBytesAndRejectsSpoofedOrOversizedImages() {
        byte[] jpeg = new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0x00};
        byte[] png = new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x00};
        byte[] webp = new byte[]{'R', 'I', 'F', 'F', 0x24, 0x00, 0x00, 0x00, 'W', 'E', 'B', 'P'};

        assertEquals(new UploadPolicy.DetectedImageType("jpg", "image/jpeg"),
                UploadPolicy.detectAndValidateCoverImage(jpeg));
        assertEquals(new UploadPolicy.DetectedImageType("png", "image/png"),
                UploadPolicy.detectAndValidateCoverImage(png));
        assertEquals(new UploadPolicy.DetectedImageType("webp", "image/webp"),
                UploadPolicy.detectAndValidateCoverImage(webp));

        assertEquals("cover_90001.png", UploadPolicy.coverObjectName("90001", "PNG"));

        assertParamsError(() -> UploadPolicy.detectAndValidateCoverImage(null));
        assertParamsError(() -> UploadPolicy.detectAndValidateCoverImage(new byte[0]));
        assertParamsError(() -> UploadPolicy.detectAndValidateCoverImage(new byte[(int) UploadPolicy.MAX_COVER_SIZE_BYTES + 1]));
        assertParamsError(() -> UploadPolicy.detectAndValidateCoverImage("not-an-image".getBytes()));
        assertParamsError(() -> UploadPolicy.coverObjectName("../evil", "png"));
        assertParamsError(() -> UploadPolicy.coverObjectName("90001", "gif"));
    }

    private void assertParamsError(Runnable action) {
        BusinessException ex = assertThrows(BusinessException.class, action::run);
        assertEquals(ErrorCode.PARAMS_ERROR.getCode(), ex.getCode());
    }
}
