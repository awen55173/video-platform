package com.mos.video.model.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import lombok.Data;

/**
 * 视频详情查询请求
 */
@Data
public class VideoDetailRequest {

    @NotNull(message = "视频ID不能为空")
    @Positive(message = "视频ID必须大于 0")
    private Long videoId;
}
