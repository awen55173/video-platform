package com.mos.config;

import com.mos.common.ErrorCode;
import com.mos.common.ThrowUtils;
import com.mos.upload.UploadPolicy;
import com.mos.upload.model.vo.ObjectMetadata;
import com.mos.upload.model.vo.PresignedChunkUploadVO;
import com.mos.upload.model.vo.UploadedChunkInfo;
import com.mos.upload.service.UploadObjects;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * 测试环境内存对象存储替代 Bean（test profile 关闭 MinIO 时使用）
 */
@Configuration
@Profile("test")
public class TestUploadObjectsConfig {

    @Bean
    @ConditionalOnProperty(prefix = "mos.minio", name = "enabled", havingValue = "false")
    public InMemoryUploadObjects inMemoryUploadObjects(Clock clock) {
        return new InMemoryUploadObjects(clock);
    }

    /**
     * 内存版 UploadObjects，供测试写入模拟分片、拦截合并钩子及校验合并产物
     */
    public static class InMemoryUploadObjects implements UploadObjects {

        private final Clock clock;
        private final Map<String, byte[]> objects = new ConcurrentHashMap<>();
        private final Map<String, String> contentTypes = new ConcurrentHashMap<>();
        private volatile Consumer<String> beforeComposeHook;

        public InMemoryUploadObjects(Clock clock) {
            this.clock = clock;
        }

        @Override
        public void ensureBucketExists() {
            // 测试环境无需访问外部 MinIO
        }

        @Override
        public PresignedChunkUploadVO signChunk(String uploadId, int chunkIndex, long expectedSize) {
            ThrowUtils.throwIf(expectedSize < 1 || expectedSize > UploadPolicy.CHUNK_SIZE_BYTES,
                    ErrorCode.PARAMS_ERROR, "分片预期大小非法");
            String objectKey = UploadPolicy.chunkObjectKey(uploadId, chunkIndex);
            Instant expiresAt = clock.instant().plus(UploadPolicy.PRESIGN_TTL);
            Map<String, String> fields = new LinkedHashMap<>();
            fields.put("key", objectKey);
            fields.put("policy", "test-policy-" + chunkIndex + "-" + expectedSize);
            fields.put("x-amz-signature", "test-sig");
            return new PresignedChunkUploadVO(
                    chunkIndex,
                    expectedSize,
                    "http://test-minio.local/mos-upload",
                    objectKey,
                    Map.copyOf(fields),
                    expiresAt
            );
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
            List<UploadedChunkInfo> chunks = new ArrayList<>();
            for (Map.Entry<String, byte[]> entry : objects.entrySet()) {
                String key = entry.getKey();
                if (!key.startsWith(prefix)) {
                    continue;
                }
                OptionalInt index = UploadPolicy.parseChunkIndex(uploadId, key);
                if (index.isEmpty()) {
                    continue;
                }
                byte[] data = entry.getValue();
                chunks.add(new UploadedChunkInfo(index.getAsInt(), key, data.length, md5Hex(data)));
            }
            chunks.sort(Comparator.comparingInt(UploadedChunkInfo::chunkIndex));
            return List.copyOf(chunks);
        }

        @Override
        public List<String> listObjectKeysByPrefix(String prefix) {
            ThrowUtils.throwIf(prefix == null || prefix.isBlank(),
                    ErrorCode.PARAMS_ERROR, "对象前缀不能为空");
            String trimmedPrefix = prefix.trim();
            List<String> keys = new ArrayList<>();
            for (String key : objects.keySet()) {
                if (key.startsWith(trimmedPrefix)) {
                    keys.add(key);
                }
            }
            keys.sort(String::compareTo);
            return List.copyOf(keys);
        }

        @Override
        public void compose(String targetObjectKey, List<UploadedChunkInfo> chunks, String contentType) {
            ThrowUtils.throwIf(targetObjectKey == null || targetObjectKey.isBlank(),
                    ErrorCode.PARAMS_ERROR, "合并目标对象键不能为空");
            ThrowUtils.throwIf(chunks == null || chunks.isEmpty(),
                    ErrorCode.PARAMS_ERROR, "待合并分片列表不能为空");
            ThrowUtils.throwIf(contentType == null || contentType.isBlank(),
                    ErrorCode.PARAMS_ERROR, "目标对象 Content-Type 不能为空");

            Consumer<String> hook = this.beforeComposeHook;
            if (hook != null) {
                hook.accept(targetObjectKey);
            }

            ByteArrayOutputStream out = new ByteArrayOutputStream();
            for (UploadedChunkInfo chunk : chunks) {
                byte[] data = objects.get(chunk.objectKey());
                ThrowUtils.throwIf(data == null, ErrorCode.OPERATION_ERROR, "分片不存在: " + chunk.objectKey());
                if (chunk.etag() != null && !chunk.etag().isBlank()) {
                    ThrowUtils.throwIf(!chunk.etag().equals(md5Hex(data)),
                            ErrorCode.OPERATION_ERROR, "分片 ETag 不匹配: " + chunk.objectKey());
                }
                out.writeBytes(data);
            }
            objects.put(targetObjectKey, out.toByteArray());
            contentTypes.put(targetObjectKey, contentType);
        }

        @Override
        public void putObject(String objectKey, byte[] data, String contentType) {
            ThrowUtils.throwIf(objectKey == null || objectKey.isBlank(),
                    ErrorCode.PARAMS_ERROR, "对象键不能为空");
            ThrowUtils.throwIf(data == null || data.length == 0,
                    ErrorCode.PARAMS_ERROR, "对象内容不能为空");
            ThrowUtils.throwIf(contentType == null || contentType.isBlank(),
                    ErrorCode.PARAMS_ERROR, "对象 Content-Type 不能为空");
            objects.put(objectKey.trim(), data.clone());
            contentTypes.put(objectKey.trim(), contentType.trim());
        }

        @Override
        public Optional<ObjectMetadata> statObject(String objectKey) {
            ThrowUtils.throwIf(objectKey == null || objectKey.isBlank(),
                    ErrorCode.PARAMS_ERROR, "对象键不能为空");
            String trimmedKey = objectKey.trim();
            byte[] data = objects.get(trimmedKey);
            if (data == null) {
                return Optional.empty();
            }
            String contentType = contentTypes.getOrDefault(trimmedKey, "application/octet-stream");
            return Optional.of(new ObjectMetadata(trimmedKey, data.length, contentType, md5Hex(data)));
        }

        @Override
        public InputStream openObjectStream(String objectKey, long offset, Long length) {
            ThrowUtils.throwIf(objectKey == null || objectKey.isBlank(),
                    ErrorCode.PARAMS_ERROR, "对象键不能为空");
            ThrowUtils.throwIf(offset < 0, ErrorCode.PARAMS_ERROR, "读取偏移量不能为负数");
            ThrowUtils.throwIf(length != null && length < 0, ErrorCode.PARAMS_ERROR, "读取长度不能为负数");
            String trimmedKey = objectKey.trim();
            byte[] data = objects.get(trimmedKey);
            ThrowUtils.throwIf(data == null, ErrorCode.NOT_FOUND_ERROR, "存储对象不存在");
            if (offset >= data.length) {
                return new ByteArrayInputStream(new byte[0]);
            }
            int start = Math.toIntExact(offset);
            int available = data.length - start;
            int len = length == null ? available : (int) Math.min(available, length);
            return new ByteArrayInputStream(data, start, len);
        }

        @Override
        public void removeObject(String objectKey) {
            ThrowUtils.throwIf(objectKey == null || objectKey.isBlank(),
                    ErrorCode.PARAMS_ERROR, "对象键不能为空");
            objects.remove(objectKey.trim());
            contentTypes.remove(objectKey.trim());
        }

        public void putChunk(String uploadId, int chunkIndex, byte[] data) {
            objects.put(UploadPolicy.chunkObjectKey(uploadId, chunkIndex), data);
        }

        public void putChunk(String uploadId, int chunkIndex, String text) {
            putChunk(uploadId, chunkIndex, text.getBytes(StandardCharsets.UTF_8));
        }

        public boolean hasObject(String objectKey) {
            return objects.containsKey(objectKey);
        }

        public int objectCount() {
            return objects.size();
        }

        public byte[] getObjectBytes(String objectKey) {
            return objects.get(objectKey);
        }

        public String getContentType(String objectKey) {
            return contentTypes.get(objectKey);
        }

        public void setBeforeComposeHook(Consumer<String> beforeComposeHook) {
            this.beforeComposeHook = beforeComposeHook;
        }

        public void clear() {
            objects.clear();
            contentTypes.clear();
            beforeComposeHook = null;
        }

        private String md5Hex(byte[] data) {
            try {
                byte[] digest = MessageDigest.getInstance("MD5").digest(data);
                return HexFormat.of().formatHex(digest);
            } catch (Exception ex) {
                return "";
            }
        }
    }
}
