package com.mos.upload.model.enums;

/**
 * 分片上传会话状态枚举（对应 upload_session.status）
 */
public enum UploadStatus {
    UPLOADING,
    MERGING,
    COMPLETE
}
