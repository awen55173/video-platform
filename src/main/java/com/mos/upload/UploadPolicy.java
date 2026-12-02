package com.mos.upload;

import com.mos.common.ErrorCode;
import com.mos.common.ThrowUtils;

import java.time.Duration;
import java.util.Locale;
import java.util.Map;
import java.util.OptionalInt;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 分片上传与媒体命名纯规则类（无状态、无 I/O）
 */
public final class UploadPolicy {

    public static final long MIN_FILE_SIZE_BYTES = 1L;
    public static final long MAX_FILE_SIZE_BYTES = 3L * 1024 * 1024 * 1024;
    public static final long CHUNK_SIZE_BYTES = 5L * 1024 * 1024;
    public static final int MAX_CHUNK_COUNT =
            (int) ((MAX_FILE_SIZE_BYTES + CHUNK_SIZE_BYTES - 1) / CHUNK_SIZE_BYTES);

    public static final int DEFAULT_URL_BATCH_LIMIT = 32;
    public static final int MAX_URL_BATCH_LIMIT = 32;
    public static final Duration PRESIGN_TTL = Duration.ofMinutes(15);

    public static final int MAX_ACTIVE_SESSIONS_PER_USER = 3;
    public static final Duration SESSION_TTL = Duration.ofHours(24);
    public static final Duration MERGE_LEASE_TTL = Duration.ofMinutes(5);
    public static final Duration CLEANUP_GRACE_PERIOD = Duration.ofMinutes(30);
    public static final int CLEANUP_BATCH_SIZE = 3;

    public static final long MAX_COVER_SIZE_BYTES = 1L * 1024 * 1024;

    private static final Map<String, String> VIDEO_MIME_BY_EXT = Map.of(
            "mp4", "video/mp4",
            "webm", "video/webm",
            "mov", "video/quicktime"
    );

    private static final Map<String, String> VIDEO_EXT_BY_MIME = Map.of(
            "video/mp4", "mp4",
            "video/webm", "webm",
            "video/quicktime", "mov"
    );

    public static final Set<String> ALLOWED_VIDEO_EXTENSIONS = VIDEO_MIME_BY_EXT.keySet();
    public static final Set<String> ALLOWED_COVER_EXTENSIONS = Set.of("jpg", "jpeg", "png", "webp");

    private static final Pattern MD5_HEX_PATTERN = Pattern.compile("^[0-9a-fA-F]{32}$");
    private static final Pattern SAFE_UPLOAD_ID_PATTERN = Pattern.compile("^[A-Za-z0-9_-]+$");

    private UploadPolicy() {
    }

    /**
     * 校验上传文件总大小必须在 [1B, 3GB] 范围内
     */
    public static void validateFileSize(long fileSizeBytes) {
        ThrowUtils.throwIf(fileSizeBytes < MIN_FILE_SIZE_BYTES || fileSizeBytes > MAX_FILE_SIZE_BYTES,
                ErrorCode.PARAMS_ERROR, "文件大小超出允许范围");
    }

    /**
     * 计算给定文件大小对应的总分片数（每片 5MB，向上取整）
     */
    public static int chunkCount(long fileSizeBytes) {
        validateFileSize(fileSizeBytes);
        return (int) ((fileSizeBytes + CHUNK_SIZE_BYTES - 1) / CHUNK_SIZE_BYTES);
    }

    /**
     * 计算指定 0-based 分片的精确预期字节数
     */
    public static long expectedChunkSize(long fileSizeBytes, int chunkIndex) {
        int totalChunks = chunkCount(fileSizeBytes);
        ThrowUtils.throwIf(chunkIndex < 0 || chunkIndex >= totalChunks,
                ErrorCode.PARAMS_ERROR, "分片序号超出范围");
        if (chunkIndex < totalChunks - 1) {
            return CHUNK_SIZE_BYTES;
        }
        long remainder = fileSizeBytes % CHUNK_SIZE_BYTES;
        return remainder == 0 ? CHUNK_SIZE_BYTES : remainder;
    }

    /**
     * 分批签名区间 [startIndex, endExclusive)
     */
    public record ChunkRange(int startIndex, int endExclusive) {

        public int size() {
            return endExclusive - startIndex;
        }

        public boolean isEmpty() {
            return startIndex >= endExclusive;
        }
    }

    /**
     * 解析预签名批次区间：limit 为空默认 32，最大 32；offset >= chunkCount 时返回空区间
     */
    public static ChunkRange resolveUrlBatchRange(int chunkCount, int offset, Integer limit) {
        ThrowUtils.throwIf(chunkCount < 1 || chunkCount > MAX_CHUNK_COUNT,
                ErrorCode.PARAMS_ERROR, "分片总数非法");
        ThrowUtils.throwIf(offset < 0, ErrorCode.PARAMS_ERROR, "分片偏移量不能为负数");
        int effectiveLimit = limit == null ? DEFAULT_URL_BATCH_LIMIT : limit;
        ThrowUtils.throwIf(effectiveLimit < 1 || effectiveLimit > MAX_URL_BATCH_LIMIT,
                ErrorCode.PARAMS_ERROR, "单批预签名数量必须在 1 到 32 之间");
        if (offset >= chunkCount) {
            return new ChunkRange(chunkCount, chunkCount);
        }
        int endExclusive = (int) Math.min(chunkCount, (long) offset + effectiveLimit);
        return new ChunkRange(offset, endExclusive);
    }

    /**
     * 校验并归一化视频文件类型（支持扩展名、带点扩展名或 MIME，统一输出小写扩展名）
     */
    public static String normalizeAndValidateFileType(String rawFileType) {
        ThrowUtils.throwIf(rawFileType == null || rawFileType.isBlank(),
                ErrorCode.PARAMS_ERROR, "文件类型不能为空");
        String normalized = rawFileType.trim().toLowerCase(Locale.ROOT);
        if (normalized.startsWith(".")) {
            normalized = normalized.substring(1);
        } else if (VIDEO_EXT_BY_MIME.containsKey(normalized)) {
            normalized = VIDEO_EXT_BY_MIME.get(normalized);
        }
        ThrowUtils.throwIf(!VIDEO_MIME_BY_EXT.containsKey(normalized),
                ErrorCode.PARAMS_ERROR, "不支持的视频文件类型");
        return normalized;
    }

    /**
     * 返回视频文件类型对应的标准 Content-Type
     */
    public static String contentTypeFor(String fileType) {
        String normalized = normalizeAndValidateFileType(fileType);
        return VIDEO_MIME_BY_EXT.get(normalized);
    }

    /**
     * 校验 32 位十六进制 MD5 并归一化为小写
     */
    public static String validateFileHash(String rawHash) {
        ThrowUtils.throwIf(rawHash == null || rawHash.isBlank(),
                ErrorCode.PARAMS_ERROR, "文件 MD5 不能为空");
        String trimmed = rawHash.trim();
        ThrowUtils.throwIf(!MD5_HEX_PATTERN.matcher(trimmed).matches(),
                ErrorCode.PARAMS_ERROR, "文件 MD5 格式非法");
        return trimmed.toLowerCase(Locale.ROOT);
    }

    /**
     * 构造会话分片对象前缀
     */
    public static String chunkPrefix(String uploadId) {
        String safeUploadId = validateUploadId(uploadId);
        return "uploads/" + safeUploadId + "/chunks/";
    }

    /**
     * 构造单个分片在对象存储中的 Key
     */
    public static String chunkObjectKey(String uploadId, int chunkIndex) {
        ThrowUtils.throwIf(chunkIndex < 0 || chunkIndex >= MAX_CHUNK_COUNT,
                ErrorCode.PARAMS_ERROR, "分片序号非法");
        return chunkPrefix(uploadId) + chunkIndex;
    }

    /**
     * 从对象存储 Key 中安全解析 0-based 分片序号，非合法分片键返回 empty
     */
    public static OptionalInt parseChunkIndex(String uploadId, String objectKey) {
        if (uploadId == null || objectKey == null || !SAFE_UPLOAD_ID_PATTERN.matcher(uploadId).matches()) {
            return OptionalInt.empty();
        }
        String prefix = "uploads/" + uploadId + "/chunks/";
        if (!objectKey.startsWith(prefix)) {
            return OptionalInt.empty();
        }
        String suffix = objectKey.substring(prefix.length());
        if (suffix.isEmpty() || suffix.length() > 4) {
            return OptionalInt.empty();
        }
        if (suffix.length() > 1 && suffix.charAt(0) == '0') {
            return OptionalInt.empty();
        }
        for (int i = 0; i < suffix.length(); i++) {
            if (!Character.isDigit(suffix.charAt(i))) {
                return OptionalInt.empty();
            }
        }
        int index = Integer.parseInt(suffix);
        if (index < 0 || index >= MAX_CHUNK_COUNT) {
            return OptionalInt.empty();
        }
        return OptionalInt.of(index);
    }

    /**
     * 构造合并输出对象前缀（覆盖全部历史栅栏号产物）
     */
    public static String mergedObjectPrefix(String uploadId) {
        String safeUploadId = validateUploadId(uploadId);
        return "upload_" + safeUploadId + "_";
    }

    /**
     * 构造带栅栏号的合并输出对象名
     */
    public static String mergedObjectName(String uploadId, long fence, String fileType) {
        ThrowUtils.throwIf(fence < 1, ErrorCode.PARAMS_ERROR, "合并栅栏号必须大于等于 1");
        String normalizedType = normalizeAndValidateFileType(fileType);
        return mergedObjectPrefix(uploadId) + fence + "." + normalizedType;
    }

    /**
     * 校验后识别出的真实图片类型
     */
    public record DetectedImageType(String extension, String contentType) {
    }

    /**
     * 校验封面大小并按文件头魔数识别真实图片类型（仅支持 JPG、PNG、WebP）
     */
    public static DetectedImageType detectAndValidateCoverImage(byte[] bytes) {
        ThrowUtils.throwIf(bytes == null || bytes.length == 0,
                ErrorCode.PARAMS_ERROR, "封面图片不能为空");
        ThrowUtils.throwIf(bytes.length > MAX_COVER_SIZE_BYTES,
                ErrorCode.PARAMS_ERROR, "封面图片大小不能超过 1MB");

        if (isJpeg(bytes)) {
            return new DetectedImageType("jpg", "image/jpeg");
        }
        if (isPng(bytes)) {
            return new DetectedImageType("png", "image/png");
        }
        if (isWebp(bytes)) {
            return new DetectedImageType("webp", "image/webp");
        }
        throw new com.mos.common.BusinessException(ErrorCode.PARAMS_ERROR, "不支持的封面图片格式，仅支持 JPG、PNG、WebP");
    }

    /**
     * 构造封面对象名
     */
    public static String coverObjectName(String coverId, String extension) {
        String safeCoverId = validateSafeId(coverId, "封面 ID");
        ThrowUtils.throwIf(extension == null || extension.isBlank(),
                ErrorCode.PARAMS_ERROR, "封面扩展名不能为空");
        String normalizedExt = extension.trim().toLowerCase(Locale.ROOT);
        if (normalizedExt.startsWith(".")) {
            normalizedExt = normalizedExt.substring(1);
        }
        ThrowUtils.throwIf(!ALLOWED_COVER_EXTENSIONS.contains(normalizedExt),
                ErrorCode.PARAMS_ERROR, "不支持的封面扩展名");
        return "cover_" + safeCoverId + "." + normalizedExt;
    }

    /**
     * 构造媒体代理访问路径
     */
    public static String mediaUrl(String objectName) {
        ThrowUtils.throwIf(objectName == null || objectName.isBlank(),
                ErrorCode.PARAMS_ERROR, "媒体对象名不能为空");
        String trimmed = objectName.trim();
        ThrowUtils.throwIf(trimmed.contains("/") || trimmed.contains("\\") || trimmed.contains(".."),
                ErrorCode.PARAMS_ERROR, "媒体对象名格式非法");
        return "/media/" + trimmed;
    }

    private static String validateUploadId(String uploadId) {
        return validateSafeId(uploadId, "上传会话 ID");
    }

    private static String validateSafeId(String rawId, String label) {
        ThrowUtils.throwIf(rawId == null || rawId.isBlank(),
                ErrorCode.PARAMS_ERROR, label + "不能为空");
        String trimmed = rawId.trim();
        ThrowUtils.throwIf(!SAFE_UPLOAD_ID_PATTERN.matcher(trimmed).matches(),
                ErrorCode.PARAMS_ERROR, label + "格式非法");
        return trimmed;
    }

    private static boolean isJpeg(byte[] bytes) {
        return bytes.length >= 3
                && (bytes[0] & 0xFF) == 0xFF
                && (bytes[1] & 0xFF) == 0xD8
                && (bytes[2] & 0xFF) == 0xFF;
    }

    private static boolean isPng(byte[] bytes) {
        return bytes.length >= 8
                && (bytes[0] & 0xFF) == 0x89
                && bytes[1] == 0x50
                && bytes[2] == 0x4E
                && bytes[3] == 0x47
                && bytes[4] == 0x0D
                && bytes[5] == 0x0A
                && bytes[6] == 0x1A
                && bytes[7] == 0x0A;
    }

    private static boolean isWebp(byte[] bytes) {
        return bytes.length >= 12
                && bytes[0] == 'R' && bytes[1] == 'I' && bytes[2] == 'F' && bytes[3] == 'F'
                && bytes[8] == 'W' && bytes[9] == 'E' && bytes[10] == 'B' && bytes[11] == 'P';
    }
}
