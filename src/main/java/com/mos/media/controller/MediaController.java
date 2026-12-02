package com.mos.media.controller;

import com.mos.common.BusinessException;
import com.mos.common.ErrorCode;
import com.mos.media.MediaPolicy;
import com.mos.media.service.MediaReferenceService;
import com.mos.media.service.MediaThumbnails;
import com.mos.upload.model.vo.ObjectMetadata;
import com.mos.upload.service.UploadObjects;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import java.io.InputStream;
import java.util.Optional;

/**
 * 媒体代理控制器：对象名白名单、数据库引用鉴权、图片安全缩略图与视频 HTTP Range 流式输出。
 * 使用独立的异常处理器返回标准 HTTP 状态码（而非统一 JSON），错误响应禁止缓存。
 */
@Slf4j
@RestController
@RequestMapping("/media")
public class MediaController {

    private static final String CACHE_PUBLIC_IMMUTABLE = "public, max-age=86400, immutable";
    private static final String CACHE_NO_STORE = "no-store";

    private final UploadObjects uploadObjects;
    private final MediaReferenceService mediaReferenceService;
    private final MediaThumbnails mediaThumbnails;

    public MediaController(
            UploadObjects uploadObjects,
            MediaReferenceService mediaReferenceService,
            MediaThumbnails mediaThumbnails) {
        this.uploadObjects = uploadObjects;
        this.mediaReferenceService = mediaReferenceService;
        this.mediaThumbnails = mediaThumbnails;
    }

    /**
     * 代理访问已引用图片（可选缩略宽度 ?w=160|320|640）或视频（支持 HTTP Range）
     */
    @GetMapping("/{objectName}")
    public ResponseEntity<StreamingResponseBody> getMedia(
            @PathVariable String objectName,
            @RequestParam(value = "w", required = false) Integer width,
            @RequestHeader(value = HttpHeaders.RANGE, required = false) String rangeHeader) {
        if (!MediaPolicy.isValidObjectName(objectName) || !mediaReferenceService.isReferenced(objectName)) {
            return noStoreStatus(HttpStatus.NOT_FOUND);
        }

        Optional<ObjectMetadata> metadataOpt = uploadObjects.statObject(objectName);
        if (metadataOpt.isEmpty()) {
            return noStoreStatus(HttpStatus.NOT_FOUND);
        }

        ObjectMetadata metadata = metadataOpt.get();
        String contentType = MediaPolicy.contentTypeFor(objectName);

        if (MediaPolicy.isImage(objectName)) {
            return serveImage(objectName, metadata, contentType, width);
        }
        return serveVideo(objectName, metadata, contentType, width, rangeHeader);
    }

    /**
     * 兜底拦截多级路径或非法访问，统一返回 404 + no-store
     */
    @GetMapping("/**")
    public ResponseEntity<StreamingResponseBody> notFoundFallback() {
        return noStoreStatus(HttpStatus.NOT_FOUND);
    }

    @ExceptionHandler(BusinessException.class)
    public ResponseEntity<Void> handleBusinessException(BusinessException ex) {
        HttpStatus status;
        if (ex.getCode() == ErrorCode.NOT_FOUND_ERROR.getCode()) {
            status = HttpStatus.NOT_FOUND;
        } else if (ex.getCode() == ErrorCode.PARAMS_ERROR.getCode()) {
            status = HttpStatus.BAD_REQUEST;
        } else if (ex.getCode() == ErrorCode.NO_AUTH_ERROR.getCode()
                || ex.getCode() == ErrorCode.FORBIDDEN_ERROR.getCode()) {
            status = HttpStatus.FORBIDDEN;
        } else {
            status = HttpStatus.INTERNAL_SERVER_ERROR;
        }
        log.warn("Media request rejected: code={}, status={}, message={}", ex.getCode(), status, ex.getMessage());
        return ResponseEntity.status(status)
                .header(HttpHeaders.CACHE_CONTROL, CACHE_NO_STORE)
                .build();
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<Void> handleTypeMismatch(MethodArgumentTypeMismatchException ex) {
        log.warn("Invalid media query parameter: {}", ex.getMessage());
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .header(HttpHeaders.CACHE_CONTROL, CACHE_NO_STORE)
                .build();
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<Void> handleUnexpectedException(Exception ex) {
        log.error("Unexpected error serving media", ex);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .header(HttpHeaders.CACHE_CONTROL, CACHE_NO_STORE)
                .build();
    }

    private ResponseEntity<StreamingResponseBody> serveImage(
            String objectName, ObjectMetadata metadata, String contentType, Integer width) {
        if (width != null) {
            if (!MediaPolicy.isAllowedThumbnailWidth(width)) {
                return noStoreStatus(HttpStatus.BAD_REQUEST);
            }
            if ("image/webp".equalsIgnoreCase(contentType)) {
                return streamObject(HttpStatus.OK, objectName, contentType, 0L, metadata.sizeBytes(), null, false);
            }
            MediaThumbnails.ThumbnailData thumb = mediaThumbnails.getOrCreateThumbnail(
                    objectName, metadata.etag(), width);
            byte[] bytes = thumb.bytes();
            StreamingResponseBody body = outputStream -> outputStream.write(bytes);
            return ResponseEntity.ok()
                    .contentType(MediaType.parseMediaType(thumb.contentType()))
                    .contentLength(bytes.length)
                    .header(HttpHeaders.CACHE_CONTROL, CACHE_PUBLIC_IMMUTABLE)
                    .body(body);
        }

        return streamObject(HttpStatus.OK, objectName, contentType, 0L, metadata.sizeBytes(), null, false);
    }

    private ResponseEntity<StreamingResponseBody> serveVideo(
            String objectName, ObjectMetadata metadata, String contentType, Integer width, String rangeHeader) {
        if (width != null) {
            return noStoreStatus(HttpStatus.BAD_REQUEST);
        }

        long totalLength = metadata.sizeBytes();
        if (rangeHeader == null || rangeHeader.isBlank()) {
            return streamObject(HttpStatus.OK, objectName, contentType, 0L, totalLength, null, true);
        }

        Optional<MediaPolicy.ByteRange> parsedRange = MediaPolicy.parseSingleRange(rangeHeader, totalLength);
        if (parsedRange.isEmpty()) {
            return ResponseEntity.status(HttpStatus.REQUESTED_RANGE_NOT_SATISFIABLE)
                    .header(HttpHeaders.CACHE_CONTROL, CACHE_NO_STORE)
                    .header(HttpHeaders.CONTENT_RANGE, "bytes */" + totalLength)
                    .build();
        }

        MediaPolicy.ByteRange range = parsedRange.get();
        return streamObject(
                HttpStatus.PARTIAL_CONTENT,
                objectName,
                contentType,
                range.start(),
                range.length(),
                range.contentRangeHeader(totalLength),
                true
        );
    }

    private ResponseEntity<StreamingResponseBody> streamObject(
            HttpStatus status,
            String objectName,
            String contentType,
            long offset,
            long length,
            String contentRange,
            boolean acceptRanges) {
        StreamingResponseBody body = outputStream -> {
            try (InputStream in = uploadObjects.openObjectStream(objectName, offset, length)) {
                in.transferTo(outputStream);
            }
        };

        ResponseEntity.BodyBuilder builder = ResponseEntity.status(status)
                .contentType(MediaType.parseMediaType(contentType))
                .contentLength(length)
                .header(HttpHeaders.CACHE_CONTROL, CACHE_PUBLIC_IMMUTABLE);
        if (acceptRanges) {
            builder.header(HttpHeaders.ACCEPT_RANGES, "bytes");
        }
        if (contentRange != null) {
            builder.header(HttpHeaders.CONTENT_RANGE, contentRange);
        }
        return builder.body(body);
    }

    private ResponseEntity<StreamingResponseBody> noStoreStatus(HttpStatus status) {
        return ResponseEntity.status(status)
                .header(HttpHeaders.CACHE_CONTROL, CACHE_NO_STORE)
                .build();
    }
}
