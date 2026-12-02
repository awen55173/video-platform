package com.mos.upload.model.vo;

/**
 * 对象存储中已上传分片的元数据
 */
public record UploadedChunkInfo(
        int chunkIndex,
        String objectKey,
        long sizeBytes,
        String etag
) {
}
