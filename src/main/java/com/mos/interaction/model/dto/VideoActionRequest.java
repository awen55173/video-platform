package com.mos.interaction.model.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import lombok.Data;

/**
 * 视频点赞 / 投币 / 收藏 / 三连通用请求参数
 */
@Data
public class VideoActionRequest {

    @NotNull(message = "视频ID不能为空")
    @Positive(message = "视频ID必须大于 0")
    private Long videoId;

    private Long userId;
}
