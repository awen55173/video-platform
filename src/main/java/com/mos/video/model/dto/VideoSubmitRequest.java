package com.mos.video.model.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.util.List;

/**
 * 视频投稿请求（multipart/form-data 表单字段）
 */
@Data
public class VideoSubmitRequest {

    @NotBlank(message = "视频文件地址不能为空")
    private String fileUrl;

    @NotBlank(message = "视频标题不能为空")
    private String title;

    @NotNull(message = "分区不能为空")
    @Min(value = 1, message = "分区ID不合法")
    private Integer categoryId;

    private String description;

    private List<String> tags;

    private Integer type;

    private Double duration;
}
