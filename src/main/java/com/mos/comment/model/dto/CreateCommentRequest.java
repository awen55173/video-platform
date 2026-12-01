package com.mos.comment.model.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 发表评论 / 回复请求参数
 */
@Data
public class CreateCommentRequest {

    @NotNull(message = "视频ID不能为空")
    @Positive(message = "视频ID必须大于 0")
    private Long videoId;

    private Long parentId;

    @NotBlank(message = "评论内容不能为空")
    @Size(max = 2000, message = "评论内容不能超过 2000 字")
    private String content;

    private Long userId;
}
