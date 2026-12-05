package com.mos.creator.model.vo;

import com.mos.video.model.entity.Video;
import com.mos.video.model.entity.VideoStats;
import com.mos.video.model.enums.VideoStatus;
import lombok.Builder;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 创作者工作台稿件列表项视图对象
 */
@Data
@Builder
public class CreatorVideoItemVO {

    private Long videoId;
    private Integer categoryId;
    private String title;
    private String description;
    private String coverUrl;
    private Double duration;
    private Integer status;
    private String statusLabel;
    private Long viewCount;
    private Long likeCount;
    private Long coinCount;
    private Long favoriteCount;
    private Long commentCount;
    private Long bulletCount;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;

    /**
     * 由视频实体与统计实体组装创作者工作台稿件视图
     */
    public static CreatorVideoItemVO from(Video video, VideoStats stats) {
        return CreatorVideoItemVO.builder()
                .videoId(video.getVideoId())
                .categoryId(video.getCategoryId())
                .title(video.getTitle())
                .description(video.getDescription())
                .coverUrl(video.getCoverUrl())
                .duration(video.getDuration() != null ? video.getDuration() : 0.0)
                .status(video.getStatus())
                .statusLabel(resolveStatusLabel(video.getStatus()))
                .viewCount(statOrZero(stats != null ? stats.getViewCount() : null))
                .likeCount(statOrZero(stats != null ? stats.getLikeCount() : null))
                .coinCount(statOrZero(stats != null ? stats.getCoinCount() : null))
                .favoriteCount(statOrZero(stats != null ? stats.getFavoriteCount() : null))
                .commentCount(statOrZero(stats != null ? stats.getCommentCount() : null))
                .bulletCount(statOrZero(stats != null ? stats.getBulletCount() : null))
                .createTime(video.getCreateTime())
                .updateTime(video.getUpdateTime())
                .build();
    }

    private static long statOrZero(Long value) {
        return value != null ? value : 0L;
    }

    private static String resolveStatusLabel(Integer code) {
        if (code == null) {
            return "未知状态";
        }
        for (VideoStatus value : VideoStatus.values()) {
            if (value.getCode() == code) {
                return value.getLabel();
            }
        }
        return "未知状态";
    }
}
