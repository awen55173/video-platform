package com.mos.upload.model.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 分片上传会话实体，对应表 `upload_session`
 */
@Data
@TableName("upload_session")
public class UploadSession implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @TableId(type = IdType.INPUT)
    private String uploadId;

    private Long ownerId;

    private String fileHash;

    private Long sizeBytes;

    private String fileType;

    private String status;

    private Long fence;

    private LocalDateTime leaseUntil;

    private String fileUrl;

    private LocalDateTime createTime;

    private LocalDateTime updateTime;

    private LocalDateTime expiresAt;

    private LocalDateTime cleanedAt;
}
