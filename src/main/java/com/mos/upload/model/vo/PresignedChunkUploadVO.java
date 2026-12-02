package com.mos.upload.model.vo;

import java.time.Instant;
import java.util.Map;

/**
 * 单个分片的 POST Policy 预签名直传信息
 */
public record PresignedChunkUploadVO(
        int chunkIndex,
        long expectedSize,
        String url,
        String objectKey,
        Map<String, String> formFields,
        Instant expiresAt
) {
}
