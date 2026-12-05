package com.mos.video.model.dto;

import jakarta.validation.constraints.NotNull;
import lombok.Data;

/**
 * 上报视频观看进度请求
 */
@Data
public class WatchHistoryReportRequest {

    @NotNull(message = "视频ID不能为空")
    private Long videoId;

    @NotNull(message = "播放进度不能为空")
    private Double positionSeconds;
}
