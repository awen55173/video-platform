package com.mos.media;

import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 媒体代理与安全缩略图纯规则类（白名单校验、MIME 映射、HTTP Range 解析）
 */
public final class MediaPolicy {

    public static final Set<Integer> ALLOWED_THUMBNAIL_WIDTHS = Set.of(160, 320, 640);
    public static final long MAX_SOURCE_IMAGE_BYTES = 10L * 1024 * 1024;
    public static final int MAX_DECODE_DIMENSION = 4096;
    public static final long MAX_DECODE_PIXELS = 16_777_216L;
    public static final int THUMBNAIL_CACHE_MAX_ENTRIES = 256;

    private static final Pattern SAFE_OBJECT_NAME_PATTERN =
            Pattern.compile("^[A-Za-z0-9_-]+\\.(mp4|webm|mov|jpg|jpeg|png|webp)$");

    private static final Map<String, String> CONTENT_TYPES = Map.of(
            "mp4", "video/mp4",
            "webm", "video/webm",
            "mov", "video/quicktime",
            "jpg", "image/jpeg",
            "jpeg", "image/jpeg",
            "png", "image/png",
            "webp", "image/webp"
    );

    private static final Set<String> VIDEO_EXTENSIONS = Set.of("mp4", "webm", "mov");
    private static final Set<String> IMAGE_EXTENSIONS = Set.of("jpg", "jpeg", "png", "webp");

    private MediaPolicy() {
    }

    /**
     * 校验对象名是否符合安全白名单（仅允许 [A-Za-z0-9_-] + 已知媒体扩展名）
     */
    public static boolean isValidObjectName(String objectName) {
        return objectName != null && SAFE_OBJECT_NAME_PATTERN.matcher(objectName).matches();
    }

    /**
     * 判断对象名是否为视频格式
     */
    public static boolean isVideo(String objectName) {
        return isValidObjectName(objectName) && VIDEO_EXTENSIONS.contains(extractExtension(objectName));
    }

    /**
     * 判断对象名是否为图片格式
     */
    public static boolean isImage(String objectName) {
        return isValidObjectName(objectName) && IMAGE_EXTENSIONS.contains(extractExtension(objectName));
    }

    /**
     * 返回合法对象名对应的标准 Content-Type
     */
    public static String contentTypeFor(String objectName) {
        if (!isValidObjectName(objectName)) {
            return "application/octet-stream";
        }
        return CONTENT_TYPES.getOrDefault(extractExtension(objectName), "application/octet-stream");
    }

    /**
     * 判断缩略图目标宽度是否在白名单集合 {160, 320, 640} 中
     */
    public static boolean isAllowedThumbnailWidth(int width) {
        return ALLOWED_THUMBNAIL_WIDTHS.contains(width);
    }

    /**
     * 单个合法 HTTP 字节区间 [start, end]（闭区间）
     */
    public record ByteRange(long start, long end) {

        public long length() {
            return end - start + 1;
        }

        public String contentRangeHeader(long totalLength) {
            return "bytes " + start + "-" + end + "/" + totalLength;
        }
    }

    /**
     * 解析单段 HTTP Range 请求头（支持 bytes=start-end、bytes=start-、bytes=-suffix）
     */
    public static Optional<ByteRange> parseSingleRange(String rangeHeader, long totalLength) {
        if (totalLength <= 0 || rangeHeader == null || rangeHeader.isBlank()) {
            return Optional.empty();
        }
        String trimmed = rangeHeader.trim();
        if (trimmed.length() <= 6 || !trimmed.regionMatches(true, 0, "bytes=", 0, 6)) {
            return Optional.empty();
        }
        String spec = trimmed.substring(6).trim();
        if (spec.isEmpty() || spec.contains(",")) {
            return Optional.empty();
        }
        int dashIdx = spec.indexOf('-');
        if (dashIdx < 0) {
            return Optional.empty();
        }

        String startPart = spec.substring(0, dashIdx).trim();
        String endPart = spec.substring(dashIdx + 1).trim();

        if (startPart.isEmpty()) {
            long suffix = parseNonNegativeLong(endPart);
            if (suffix <= 0) {
                return Optional.empty();
            }
            long start = Math.max(0L, totalLength - suffix);
            return Optional.of(new ByteRange(start, totalLength - 1));
        }

        long start = parseNonNegativeLong(startPart);
        if (start < 0 || start >= totalLength) {
            return Optional.empty();
        }

        if (endPart.isEmpty()) {
            return Optional.of(new ByteRange(start, totalLength - 1));
        }

        long end = parseNonNegativeLong(endPart);
        if (end < start) {
            return Optional.empty();
        }
        long clampedEnd = Math.min(end, totalLength - 1);
        return Optional.of(new ByteRange(start, clampedEnd));
    }

    private static String extractExtension(String objectName) {
        int dot = objectName.lastIndexOf('.');
        return dot >= 0 ? objectName.substring(dot + 1) : "";
    }

    private static long parseNonNegativeLong(String raw) {
        if (raw == null || raw.isEmpty()) {
            return -1L;
        }
        for (int i = 0; i < raw.length(); i++) {
            if (!Character.isDigit(raw.charAt(i))) {
                return -1L;
            }
        }
        try {
            return Long.parseLong(raw);
        } catch (NumberFormatException ex) {
            return -1L;
        }
    }
}
