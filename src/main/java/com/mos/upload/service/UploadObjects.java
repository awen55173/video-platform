package com.mos.upload.service;

import com.mos.upload.model.vo.PresignedChunkUploadVO;
import com.mos.upload.model.vo.UploadedChunkInfo;

import java.util.List;

/**
 * 上传对象存储操作接口（分片预签名直传、列举、清理与存储桶检查）
 */
public interface UploadObjects {

    /**
     * 确保存储桶存在，不存在时自动创建
     */
    void ensureBucketExists();

    /**
     * 生成单个分片的 POST Policy 预签名直传信息（精确锁定 key 与分片字节大小）
     */
    PresignedChunkUploadVO signChunk(String uploadId, int chunkIndex, long expectedSize);

    /**
     * 按偏移与批次大小生成一批分片的 POST Policy 预签名直传信息
     */
    List<PresignedChunkUploadVO> signChunkBatch(String uploadId, long fileSizeBytes, int offset, Integer limit);

    /**
     * 列举指定上传会话已成功上传的分片（按分片序号升序）
     */
    List<UploadedChunkInfo> listChunks(String uploadId);

    /**
     * 按分片顺序在对象存储中服务端合并为最终对象（可选 ETag 校验）
     */
    void compose(String targetObjectKey, List<UploadedChunkInfo> chunks, String contentType);

    /**
     * 直接上传小对象（如封面图）到对象存储
     */
    void putObject(String objectKey, byte[] data, String contentType);

    /**
     * 删除对象存储中的指定对象
     */
    void removeObject(String objectKey);
}
