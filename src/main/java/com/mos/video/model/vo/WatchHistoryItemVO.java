package com.mos.video.model.vo;

import lombok.Builder;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 观看历史列表项视图对象
 */
@Data
@Builder
public class WatchHistoryItemVO {

    private Long videoId;
    private Long userId;
    private String authorNickname;
    private String authorAvatar;
    private Integer categoryId;
    private String title;
    private String coverUrl;
    private Double duration;
    private Double positionSeconds;
    private Long viewCount;
    private LocalDateTime watchedAt;
}
