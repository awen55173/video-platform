package com.mos.upload.service;

/**
 * 过期分片上传会话与孤儿媒体对象清理服务接口
 */
public interface UploadCleanupService {

    /**
     * 清理一批超过宽限期的过期上传会话分片及未被引用的合并产物，返回本次标记完成清理的会话数
     */
    int cleanupExpiredSessions();
}
