package com.mos.interaction.model.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

/**
 * 评论/弹幕点赞表态设置请求（幂等写入或取消）
 */
@Data
public class FeedbackReactionRequest {

    @NotBlank(message = "表态来源不能为空")
    private String source;

    @NotNull(message = "目标ID不能为空")
    private Long itemId;

    @NotNull(message = "表态状态不能为空")
    private Boolean liked;
}
