package com.mos.upload.model.vo;

/**
 * 服务端合并完成响应
 */
public record MergeUploadVO(
        String uploadId,
        String status,
        String fileUrl,
        long sizeBytes,
        String fileType
) {
}
