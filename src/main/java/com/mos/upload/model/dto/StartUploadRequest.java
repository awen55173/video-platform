package com.mos.upload.model.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

/**
 * 创建或复用分片上传会话请求
 */
@Data
public class StartUploadRequest {

    @NotBlank(message = "文件 MD5 不能为空")
    private String fileHash;

    @NotNull(message = "文件大小不能为空")
    @Min(value = 1, message = "文件大小必须大于 0")
    private Long sizeBytes;

    @NotBlank(message = "文件类型不能为空")
    private String fileType;
}
