package com.mos.interaction.model.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import lombok.Data;

/**
 * 取消点赞 / 取消收藏 / 删除评论请求参数
 */
@Data
public class CancelVideoActionRequest {

    @NotNull(message = "记录ID不能为空")
    @Positive(message = "记录ID必须大于 0")
    private Long id;

    @NotNull(message = "视频ID不能为空")
    @Positive(message = "视频ID必须大于 0")
    private Long videoId;
}
