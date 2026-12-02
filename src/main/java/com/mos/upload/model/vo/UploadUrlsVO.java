package com.mos.upload.model.vo;

import java.util.List;

/**
 * 分批预签名直传地址列表响应
 */
public record UploadUrlsVO(
        String uploadId,
        int chunkCount,
        int offset,
        int limit,
        List<PresignedChunkUploadVO> urls
) {
}
