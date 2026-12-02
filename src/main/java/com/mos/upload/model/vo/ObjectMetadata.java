package com.mos.upload.model.vo;

/**
 * 对象存储对象元数据
 */
public record ObjectMetadata(
        String objectKey,
        long sizeBytes,
        String contentType,
        String etag
) {
}
