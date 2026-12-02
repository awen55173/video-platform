package com.mos.upload.model.vo;

import java.time.LocalDateTime;

/**
 * 创建或复用上传会话返回结果
 */
public record UploadSessionVO(
        String uploadId,
        String status,
        int chunkCount,
        long chunkSizeBytes,
        long sizeBytes,
        String fileType,
        String fileUrl,
        LocalDateTime expiresAt
) {
}
