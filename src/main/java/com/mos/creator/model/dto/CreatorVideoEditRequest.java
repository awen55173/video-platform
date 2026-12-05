package com.mos.creator.model.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

/**
 * 创作者编辑稿件标题/简介请求（基于期望旧值的乐观并发控制）
 */
@Data
public class CreatorVideoEditRequest {

    @NotBlank(message = "视频标题不能为空")
    private String title;

    private String description;

    @NotNull(message = "缺少期望标题")
    private String expectedTitle;

    @NotNull(message = "缺少期望简介")
    private String expectedDescription;
}
