package com.mos.upload.service.impl;

import com.mos.common.BusinessException;
import com.mos.common.ErrorCode;
import com.mos.common.ThrowUtils;
import com.mos.config.MinioConfig;
import com.mos.upload.UploadPolicy;
import com.mos.upload.model.vo.ObjectMetadata;
import com.mos.upload.model.vo.PresignedChunkUploadVO;
import com.mos.upload.model.vo.UploadedChunkInfo;
import com.mos.upload.service.UploadObjects;
import io.minio.BucketExistsArgs;
import io.minio.ComposeObjectArgs;
import io.minio.ComposeSource;
import io.minio.GetObjectArgs;
import io.minio.ListObjectsArgs;
import io.minio.MakeBucketArgs;
import io.minio.MinioClient;
import io.minio.PostPolicy;
import io.minio.PutObjectArgs;
import io.minio.RemoveObjectArgs;
import io.minio.Result;
import io.minio.StatObjectArgs;
import io.minio.StatObjectResponse;
import io.minio.errors.ErrorResponseException;
import io.minio.messages.Item;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;

/**
 * 基于 MinIO 的上传对象存储实现
 */
@Slf4j
@Service
@ConditionalOnProperty(prefix = "mos.minio", name = "enabled", havingValue = "true", matchIfMissing = true)
public class MinioUploadObjects implements UploadObjects {

    private final MinioClient minioClient;
    private final MinioClient minioUploadClient;
    private final MinioConfig minioConfig;
    private final Clock clock;
    private volatile boolean bucketReady;

    public MinioUploadObjects(
            @Qualifier("minioClient") MinioClient minioClient,
            @Qualifier("minioUploadClient") MinioClient minioUploadClient,
            MinioConfig minioConfig,
            Clock clock) {
        this.minioClient = minioClient;
        this.minioUploadClient = minioUploadClient;
        this.minioConfig = minioConfig;
        this.clock = clock;
    }

    @Override
    public void ensureBucketExists() {
        if (bucketReady) {
            return;
        }
        String bucket = requireBucket();
        try {
            boolean exists = minioClient.bucketExists(BucketExistsArgs.builder().bucket(bucket).build());
            if (!exists) {
                minioClient.makeBucket(MakeBucketArgs.builder()
                        .bucket(bucket)
                        .region(minioConfig.getRegion().trim())
                        .build());
                log.info("Created MinIO bucket {}", bucket);
            }
            bucketReady = true;
        } catch (BusinessException ex) {
            throw ex;
        } catch (Exception ex) {
            log.error("Failed to ensure MinIO bucket {}", bucket, ex);
            throw new BusinessException(ErrorCode.OPERATION_ERROR, "检查或创建对象存储桶失败");
        }
    }

    @Override
    public PresignedChunkUploadVO signChunk(String uploadId, int chunkIndex, long expectedSize) {
        ThrowUtils.throwIf(expectedSize < 1 || expectedSize > UploadPolicy.CHUNK_SIZE_BYTES,
                ErrorCode.PARAMS_ERROR, "分片预期大小非法");
        String objectKey = UploadPolicy.chunkObjectKey(uploadId, chunkIndex);
        String bucket = requireBucket();
        Instant expiresAt = clock.instant().plus(UploadPolicy.PRESIGN_TTL);
        ZonedDateTime expiration = expiresAt.atZone(ZoneOffset.UTC);

        try {
            PostPolicy policy = new PostPolicy(bucket, expiration);
            policy.addEqualsCondition("key", objectKey);
            policy.addContentLengthRangeCondition(expectedSize, expectedSize);

            Map<String, String> signedFields = minioUploadClient.getPresignedPostFormData(policy);
            Map<String, String> formFields = new LinkedHashMap<>();
            formFields.put("key", objectKey);
            if (signedFields != null) {
                formFields.putAll(signedFields);
            }
            formFields.put("key", objectKey);

            String targetUrl = buildUploadTargetUrl(minioConfig.getUploadUrl(), bucket);
            return new PresignedChunkUploadVO(
                    chunkIndex,
                    expectedSize,
                    targetUrl,
                    objectKey,
                    Collections.unmodifiableMap(formFields),
                    expiresAt
            );
        } catch (BusinessException ex) {
            throw ex;
        } catch (Exception ex) {
            log.error("Failed to sign chunk upload policy for uploadId={}, chunkIndex={}", uploadId, chunkIndex, ex);
            throw new BusinessException(ErrorCode.OPERATION_ERROR, "生成分片直传签名失败");
        }
    }

    @Override
    public List<PresignedChunkUploadVO> signChunkBatch(String uploadId, long fileSizeBytes, int offset, Integer limit) {
        int totalChunks = UploadPolicy.chunkCount(fileSizeBytes);
        UploadPolicy.ChunkRange range = UploadPolicy.resolveUrlBatchRange(totalChunks, offset, limit);
        if (range.isEmpty()) {
            return List.of();
        }
        List<PresignedChunkUploadVO> result = new ArrayList<>(range.size());
        for (int index = range.startIndex(); index < range.endExclusive(); index++) {
            long expectedSize = UploadPolicy.expectedChunkSize(fileSizeBytes, index);
            result.add(signChunk(uploadId, index, expectedSize));
        }
        return List.copyOf(result);
    }

    @Override
    public List<UploadedChunkInfo> listChunks(String uploadId) {
        String prefix = UploadPolicy.chunkPrefix(uploadId);
        String bucket = requireBucket();
        List<UploadedChunkInfo> chunks = new ArrayList<>();
        try {
            Iterable<Result<Item>> results = minioClient.listObjects(
                    ListObjectsArgs.builder()
                            .bucket(bucket)
                            .prefix(prefix)
                            .recursive(true)
                            .build()
            );
            for (Result<Item> result : results) {
                Item item = result.get();
                if (item == null || item.isDir()) {
                    continue;
                }
                OptionalInt chunkIndex = UploadPolicy.parseChunkIndex(uploadId, item.objectName());
                if (chunkIndex.isEmpty()) {
                    continue;
                }
                chunks.add(new UploadedChunkInfo(
                        chunkIndex.getAsInt(),
                        item.objectName(),
                        item.size(),
                        stripQuotes(item.etag())
                ));
            }
            chunks.sort(Comparator.comparingInt(UploadedChunkInfo::chunkIndex));
            return List.copyOf(chunks);
        } catch (BusinessException ex) {
            throw ex;
        } catch (Exception ex) {
            log.error("Failed to list uploaded chunks for uploadId={}", uploadId, ex);
            throw new BusinessException(ErrorCode.OPERATION_ERROR, "查询已上传分片失败");
        }
    }

    @Override
    public List<String> listObjectKeysByPrefix(String prefix) {
        ThrowUtils.throwIf(prefix == null || prefix.isBlank(),
                ErrorCode.PARAMS_ERROR, "对象前缀不能为空");
        String trimmedPrefix = prefix.trim();
        String bucket = requireBucket();
        List<String> keys = new ArrayList<>();
        try {
            Iterable<Result<Item>> results = minioClient.listObjects(
                    ListObjectsArgs.builder()
                            .bucket(bucket)
                            .prefix(trimmedPrefix)
                            .recursive(true)
                            .build()
            );
            for (Result<Item> result : results) {
                Item item = result.get();
                if (item != null && !item.isDir() && item.objectName() != null) {
                    keys.add(item.objectName());
                }
            }
            return List.copyOf(keys);
        } catch (BusinessException ex) {
            throw ex;
        } catch (Exception ex) {
            log.error("Failed to list objects by prefix={}", trimmedPrefix, ex);
            throw new BusinessException(ErrorCode.OPERATION_ERROR, "列举存储对象失败");
        }
    }

    @Override
    public void compose(String targetObjectKey, List<UploadedChunkInfo> chunks, String contentType) {
        ThrowUtils.throwIf(targetObjectKey == null || targetObjectKey.isBlank(),
                ErrorCode.PARAMS_ERROR, "合并目标对象键不能为空");
        ThrowUtils.throwIf(chunks == null || chunks.isEmpty(),
                ErrorCode.PARAMS_ERROR, "待合并分片列表不能为空");
        ThrowUtils.throwIf(contentType == null || contentType.isBlank(),
                ErrorCode.PARAMS_ERROR, "目标对象 Content-Type 不能为空");

        String trimmedTarget = targetObjectKey.trim();
        String trimmedContentType = contentType.trim();
        String bucket = requireBucket();

        List<ComposeSource> sources = new ArrayList<>(chunks.size());
        for (UploadedChunkInfo chunk : chunks) {
            ThrowUtils.throwIf(chunk == null || chunk.objectKey() == null || chunk.objectKey().isBlank(),
                    ErrorCode.PARAMS_ERROR, "待合并分片对象键不能为空");
            ComposeSource.Builder sourceBuilder = ComposeSource.builder()
                    .bucket(bucket)
                    .object(chunk.objectKey().trim());
            if (chunk.etag() != null && !chunk.etag().isBlank()) {
                sourceBuilder.matchETag(chunk.etag().trim());
            }
            sources.add(sourceBuilder.build());
        }

        try {
            minioClient.composeObject(
                    ComposeObjectArgs.builder()
                            .bucket(bucket)
                            .object(trimmedTarget)
                            .sources(sources)
                            .headers(Map.of("Content-Type", trimmedContentType))
                            .build()
            );
        } catch (BusinessException ex) {
            throw ex;
        } catch (Exception ex) {
            log.error("Failed to compose object {} from {} chunks", trimmedTarget, chunks.size(), ex);
            throw new BusinessException(ErrorCode.OPERATION_ERROR, "服务端合并分片失败");
        }
    }

    @Override
    public void putObject(String objectKey, byte[] data, String contentType) {
        ThrowUtils.throwIf(objectKey == null || objectKey.isBlank(),
                ErrorCode.PARAMS_ERROR, "对象键不能为空");
        ThrowUtils.throwIf(data == null || data.length == 0,
                ErrorCode.PARAMS_ERROR, "对象内容不能为空");
        ThrowUtils.throwIf(contentType == null || contentType.isBlank(),
                ErrorCode.PARAMS_ERROR, "对象 Content-Type 不能为空");

        String trimmedKey = objectKey.trim();
        String trimmedContentType = contentType.trim();
        String bucket = requireBucket();
        try (ByteArrayInputStream stream = new ByteArrayInputStream(data)) {
            minioClient.putObject(
                    PutObjectArgs.builder()
                            .bucket(bucket)
                            .object(trimmedKey)
                            .stream(stream, data.length, -1)
                            .contentType(trimmedContentType)
                            .build()
            );
        } catch (BusinessException ex) {
            throw ex;
        } catch (Exception ex) {
            log.error("Failed to put object {}", trimmedKey, ex);
            throw new BusinessException(ErrorCode.OPERATION_ERROR, "上传对象到存储失败");
        }
    }

    @Override
    public Optional<ObjectMetadata> statObject(String objectKey) {
        ThrowUtils.throwIf(objectKey == null || objectKey.isBlank(),
                ErrorCode.PARAMS_ERROR, "对象键不能为空");
        String trimmedKey = objectKey.trim();
        String bucket = requireBucket();
        try {
            StatObjectResponse stat = minioClient.statObject(
                    StatObjectArgs.builder()
                            .bucket(bucket)
                            .object(trimmedKey)
                            .build()
            );
            return Optional.of(new ObjectMetadata(
                    trimmedKey,
                    stat.size(),
                    stat.contentType(),
                    stripQuotes(stat.etag())
            ));
        } catch (ErrorResponseException ex) {
            String code = ex.errorResponse() != null ? ex.errorResponse().code() : null;
            int httpStatus = ex.response() != null ? ex.response().code() : 0;
            if ("NoSuchKey".equals(code) || "NoSuchObject".equals(code)
                    || "NoSuchBucket".equals(code) || httpStatus == 404) {
                return Optional.empty();
            }
            log.error("Failed to stat object {}", trimmedKey, ex);
            throw new BusinessException(ErrorCode.OPERATION_ERROR, "读取存储对象元数据失败");
        } catch (BusinessException ex) {
            throw ex;
        } catch (Exception ex) {
            log.error("Failed to stat object {}", trimmedKey, ex);
            throw new BusinessException(ErrorCode.OPERATION_ERROR, "读取存储对象元数据失败");
        }
    }

    @Override
    public InputStream openObjectStream(String objectKey, long offset, Long length) {
        ThrowUtils.throwIf(objectKey == null || objectKey.isBlank(),
                ErrorCode.PARAMS_ERROR, "对象键不能为空");
        ThrowUtils.throwIf(offset < 0, ErrorCode.PARAMS_ERROR, "读取偏移量不能为负数");
        ThrowUtils.throwIf(length != null && length < 0, ErrorCode.PARAMS_ERROR, "读取长度不能为负数");

        String trimmedKey = objectKey.trim();
        String bucket = requireBucket();
        try {
            GetObjectArgs.Builder builder = GetObjectArgs.builder()
                    .bucket(bucket)
                    .object(trimmedKey)
                    .offset(offset);
            if (length != null) {
                builder.length(length);
            }
            return minioClient.getObject(builder.build());
        } catch (ErrorResponseException ex) {
            String code = ex.errorResponse() != null ? ex.errorResponse().code() : null;
            int httpStatus = ex.response() != null ? ex.response().code() : 0;
            if ("NoSuchKey".equals(code) || "NoSuchObject".equals(code)
                    || "NoSuchBucket".equals(code) || httpStatus == 404) {
                throw new BusinessException(ErrorCode.NOT_FOUND_ERROR, "存储对象不存在");
            }
            log.error("Failed to open stream for object {}", trimmedKey, ex);
            throw new BusinessException(ErrorCode.OPERATION_ERROR, "读取存储对象流失败");
        } catch (BusinessException ex) {
            throw ex;
        } catch (Exception ex) {
            log.error("Failed to open stream for object {}", trimmedKey, ex);
            throw new BusinessException(ErrorCode.OPERATION_ERROR, "读取存储对象流失败");
        }
    }

    @Override
    public void removeObject(String objectKey) {
        ThrowUtils.throwIf(objectKey == null || objectKey.isBlank(),
                ErrorCode.PARAMS_ERROR, "对象键不能为空");
        String trimmedKey = objectKey.trim();
        String bucket = requireBucket();
        try {
            minioClient.removeObject(
                    RemoveObjectArgs.builder()
                            .bucket(bucket)
                            .object(trimmedKey)
                            .build()
            );
        } catch (BusinessException ex) {
            throw ex;
        } catch (Exception ex) {
            log.error("Failed to remove object {}", trimmedKey, ex);
            throw new BusinessException(ErrorCode.OPERATION_ERROR, "删除存储对象失败");
        }
    }

    private String requireBucket() {
        String bucket = minioConfig.getBucket();
        ThrowUtils.throwIf(bucket == null || bucket.isBlank(), ErrorCode.PARAMS_ERROR, "MinIO Bucket 未配置");
        return bucket.trim();
    }

    private String buildUploadTargetUrl(String uploadUrl, String bucket) {
        ThrowUtils.throwIf(uploadUrl == null || uploadUrl.isBlank(), ErrorCode.PARAMS_ERROR, "MinIO 直传地址未配置");
        String base = uploadUrl.trim();
        while (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        return base + "/" + bucket;
    }

    private String stripQuotes(String etag) {
        if (etag == null) {
            return "";
        }
        String trimmed = etag.trim();
        if (trimmed.length() >= 2 && trimmed.startsWith("\"") && trimmed.endsWith("\"")) {
            return trimmed.substring(1, trimmed.length() - 1);
        }
        return trimmed;
    }
}
