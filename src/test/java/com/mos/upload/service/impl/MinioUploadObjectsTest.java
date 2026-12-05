package com.mos.upload.service.impl;

import com.mos.testsupport.UnitTest;
import com.mos.common.BusinessException;
import com.mos.common.ErrorCode;
import com.mos.config.MinioConfig;
import com.mos.upload.UploadPolicy;
import com.mos.upload.model.vo.PresignedChunkUploadVO;
import com.mos.upload.model.vo.UploadedChunkInfo;
import io.minio.BucketExistsArgs;
import io.minio.ComposeObjectArgs;
import io.minio.ListObjectsArgs;
import io.minio.MakeBucketArgs;
import io.minio.MinioClient;
import io.minio.PostPolicy;
import io.minio.PutObjectArgs;
import io.minio.RemoveObjectArgs;
import io.minio.Result;
import io.minio.messages.Item;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@UnitTest
class MinioUploadObjectsTest {

    private static final String UPLOAD_ID = "550e8400-e29b-41d4-a716-446655440000";
    private static final Instant FIXED_NOW = Instant.parse("2026-12-02T05:00:00Z");

    @Mock
    private MinioClient minioClient;

    @Mock
    private MinioClient minioUploadClient;

    private MinioConfig minioConfig;
    private MinioUploadObjects uploadObjects;

    @BeforeEach
    void setUp() {
        minioConfig = new MinioConfig();
        minioConfig.setUrl("http://minio.internal:9000");
        minioConfig.setUploadUrl("https://upload.example.com/");
        minioConfig.setAccessKey("mosadmin");
        minioConfig.setSecretKey("test-secret");
        minioConfig.setBucket("mos-upload");
        minioConfig.setRegion("us-east-1");
        minioConfig.setConnectTimeout(Duration.ofSeconds(10));
        minioConfig.setWriteTimeout(Duration.ofSeconds(60));
        minioConfig.setReadTimeout(Duration.ofSeconds(60));

        Clock fixedClock = Clock.fixed(FIXED_NOW, ZoneOffset.UTC);
        uploadObjects = new MinioUploadObjects(minioClient, minioUploadClient, minioConfig, fixedClock);
    }

    @Test
    void ensureBucketExistsCreatesOnlyWhenMissingAndCachesReadyState() throws Exception {
        when(minioClient.bucketExists(any(BucketExistsArgs.class))).thenReturn(false);

        uploadObjects.ensureBucketExists();
        ArgumentCaptor<MakeBucketArgs> makeCaptor = ArgumentCaptor.forClass(MakeBucketArgs.class);
        verify(minioClient).makeBucket(makeCaptor.capture());
        assertEquals("mos-upload", makeCaptor.getValue().bucket());
        assertEquals("us-east-1", makeCaptor.getValue().region());

        uploadObjects.ensureBucketExists();
        // 命中 bucketReady 缓存后，不再向 MinIO 发送 bucketExists 或 makeBucket 请求
        verify(minioClient).bucketExists(any(BucketExistsArgs.class));
        verify(minioClient).makeBucket(any(MakeBucketArgs.class));
    }

    @Test
    void signChunkBuildsPostPolicyWithNormalizedUrlAndFields() throws Exception {
        when(minioUploadClient.getPresignedPostFormData(any(PostPolicy.class)))
                .thenReturn(Map.of(
                        "policy", "encoded-policy",
                        "x-amz-algorithm", "AWS4-HMAC-SHA256",
                        "x-amz-signature", "sig-123"
                ));

        PresignedChunkUploadVO vo = uploadObjects.signChunk(UPLOAD_ID, 2, 1024L);

        assertEquals(2, vo.chunkIndex());
        assertEquals(1024L, vo.expectedSize());
        assertEquals("https://upload.example.com/mos-upload", vo.url());
        assertEquals("uploads/" + UPLOAD_ID + "/chunks/2", vo.objectKey());
        assertEquals(FIXED_NOW.plus(UploadPolicy.PRESIGN_TTL), vo.expiresAt());
        assertEquals("uploads/" + UPLOAD_ID + "/chunks/2", vo.formFields().get("key"));
        assertEquals("encoded-policy", vo.formFields().get("policy"));
        assertEquals("sig-123", vo.formFields().get("x-amz-signature"));

        ArgumentCaptor<PostPolicy> policyCaptor = ArgumentCaptor.forClass(PostPolicy.class);
        verify(minioUploadClient).getPresignedPostFormData(policyCaptor.capture());
        assertEquals("mos-upload", policyCaptor.getValue().bucket());
    }

    @Test
    void signChunkRejectsInvalidArguments() throws Exception {
        assertParamsError(() -> uploadObjects.signChunk(UPLOAD_ID, 0, 0L));
        assertParamsError(() -> uploadObjects.signChunk(UPLOAD_ID, 0, -1L));
        assertParamsError(() -> uploadObjects.signChunk(UPLOAD_ID, 0, UploadPolicy.CHUNK_SIZE_BYTES + 1));
        assertParamsError(() -> uploadObjects.signChunk(UPLOAD_ID, -1, 1024L));
        assertParamsError(() -> uploadObjects.signChunk("../bad", 0, 1024L));

        verify(minioUploadClient, never()).getPresignedPostFormData(any(PostPolicy.class));
    }

    @Test
    void signChunkBatchComputesExactChunkSizesAndHandlesOffsetBeyondEnd() throws Exception {
        when(minioUploadClient.getPresignedPostFormData(any(PostPolicy.class)))
                .thenReturn(Map.of("policy", "p"));

        long fileSize = UploadPolicy.CHUNK_SIZE_BYTES * 2 + 777L;
        List<PresignedChunkUploadVO> batch = uploadObjects.signChunkBatch(UPLOAD_ID, fileSize, 1, 10);

        assertEquals(2, batch.size());
        assertEquals(1, batch.get(0).chunkIndex());
        assertEquals(UploadPolicy.CHUNK_SIZE_BYTES, batch.get(0).expectedSize());
        assertEquals(2, batch.get(1).chunkIndex());
        assertEquals(777L, batch.get(1).expectedSize());

        List<PresignedChunkUploadVO> empty = uploadObjects.signChunkBatch(UPLOAD_ID, fileSize, 3, 10);
        assertTrue(empty.isEmpty());
    }

    @Test
    void listChunksFiltersInvalidKeysStripsQuotesAndSortsByIndex() throws Exception {
        Result<Item> dirResult = mockResult(mockDirItem());
        Result<Item> badKeyResult = mockResult(mockSkippedItem("uploads/" + UPLOAD_ID + "/chunks/01"));
        Result<Item> chunk2 = mockResult(mockChunkItem("uploads/" + UPLOAD_ID + "/chunks/2", 777L, "\"etag-2\""));
        Result<Item> chunk0 = mockResult(mockChunkItem("uploads/" + UPLOAD_ID + "/chunks/0", UploadPolicy.CHUNK_SIZE_BYTES, "\"etag-0\""));

        when(minioClient.listObjects(any(ListObjectsArgs.class)))
                .thenReturn(List.of(dirResult, badKeyResult, chunk2, chunk0));

        List<UploadedChunkInfo> chunks = uploadObjects.listChunks(UPLOAD_ID);

        assertEquals(2, chunks.size());
        assertEquals(0, chunks.get(0).chunkIndex());
        assertEquals(UploadPolicy.CHUNK_SIZE_BYTES, chunks.get(0).sizeBytes());
        assertEquals("etag-0", chunks.get(0).etag());
        assertEquals(2, chunks.get(1).chunkIndex());
        assertEquals(777L, chunks.get(1).sizeBytes());
        assertEquals("etag-2", chunks.get(1).etag());
    }

    @Test
    void composeBuildsSourcesWithEtagsAndContentType() throws Exception {
        List<UploadedChunkInfo> chunks = List.of(
                new UploadedChunkInfo(0, "uploads/" + UPLOAD_ID + "/chunks/0", UploadPolicy.CHUNK_SIZE_BYTES, "etag-0"),
                new UploadedChunkInfo(1, "uploads/" + UPLOAD_ID + "/chunks/1", 1024L, "etag-1")
        );

        uploadObjects.compose("upload_" + UPLOAD_ID + "_1.mp4", chunks, "video/mp4");

        ArgumentCaptor<ComposeObjectArgs> captor = ArgumentCaptor.forClass(ComposeObjectArgs.class);
        verify(minioClient).composeObject(captor.capture());
        ComposeObjectArgs args = captor.getValue();
        assertEquals("mos-upload", args.bucket());
        assertEquals("upload_" + UPLOAD_ID + "_1.mp4", args.object());
        assertEquals(2, args.sources().size());
        assertEquals("etag-0", args.sources().get(0).matchETag());
        assertEquals("etag-1", args.sources().get(1).matchETag());
        assertEquals(Set.of("video/mp4"), args.headers().get("Content-Type"));
    }

    @Test
    void composeRejectsInvalidArguments() throws Exception {
        List<UploadedChunkInfo> validChunks = List.of(
                new UploadedChunkInfo(0, "uploads/" + UPLOAD_ID + "/chunks/0", 1024L, "etag-0")
        );
        assertParamsError(() -> uploadObjects.compose(" ", validChunks, "video/mp4"));
        assertParamsError(() -> uploadObjects.compose("out.mp4", List.of(), "video/mp4"));
        assertParamsError(() -> uploadObjects.compose("out.mp4", validChunks, " "));
        assertParamsError(() -> uploadObjects.compose("out.mp4",
                List.of(new UploadedChunkInfo(0, " ", 1024L, "etag-0")), "video/mp4"));

        verify(minioClient, never()).composeObject(any(ComposeObjectArgs.class));
    }

    @Test
    void putObjectUploadsSmallObjectWithContentTypeAndValidatesArguments() throws Exception {
        byte[] payload = new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A};

        uploadObjects.putObject("cover_101.png", payload, "image/png");

        ArgumentCaptor<PutObjectArgs> captor = ArgumentCaptor.forClass(PutObjectArgs.class);
        verify(minioClient).putObject(captor.capture());
        PutObjectArgs args = captor.getValue();
        assertEquals("mos-upload", args.bucket());
        assertEquals("cover_101.png", args.object());
        assertEquals(payload.length, args.objectSize());
        assertEquals("image/png", args.contentType());

        assertParamsError(() -> uploadObjects.putObject(" ", payload, "image/png"));
        assertParamsError(() -> uploadObjects.putObject("cover_101.png", new byte[0], "image/png"));
        assertParamsError(() -> uploadObjects.putObject("cover_101.png", payload, " "));
    }

    @Test
    void removeObjectDelegatesAndValidates() throws Exception {
        assertParamsError(() -> uploadObjects.removeObject(" "));

        uploadObjects.removeObject("uploads/" + UPLOAD_ID + "/chunks/0");
        ArgumentCaptor<RemoveObjectArgs> captor = ArgumentCaptor.forClass(RemoveObjectArgs.class);
        verify(minioClient).removeObject(captor.capture());
        assertEquals("mos-upload", captor.getValue().bucket());
        assertEquals("uploads/" + UPLOAD_ID + "/chunks/0", captor.getValue().object());
    }

    @SuppressWarnings("unchecked")
    private Result<Item> mockResult(Item item) throws Exception {
        Result<Item> result = mock(Result.class);
        when(result.get()).thenReturn(item);
        return result;
    }

    private Item mockDirItem() {
        Item item = mock(Item.class);
        when(item.isDir()).thenReturn(true);
        return item;
    }

    private Item mockSkippedItem(String objectName) {
        Item item = mock(Item.class);
        when(item.isDir()).thenReturn(false);
        when(item.objectName()).thenReturn(objectName);
        return item;
    }

    private Item mockChunkItem(String objectName, long size, String etag) {
        Item item = mock(Item.class);
        when(item.isDir()).thenReturn(false);
        when(item.objectName()).thenReturn(objectName);
        when(item.size()).thenReturn(size);
        when(item.etag()).thenReturn(etag);
        return item;
    }

    private void assertParamsError(Runnable action) {
        BusinessException ex = assertThrows(BusinessException.class, action::run);
        assertEquals(ErrorCode.PARAMS_ERROR.getCode(), ex.getCode());
    }
}
