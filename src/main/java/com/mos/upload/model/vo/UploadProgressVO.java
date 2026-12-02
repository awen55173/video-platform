package com.mos.upload.model.vo;

import java.util.List;

/**
 * 断点续传进度响应
 */
public record UploadProgressVO(
        String uploadId,
        String status,
        int chunkCount,
        List<Integer> uploadedChunks,
        String fileUrl
) {
}
