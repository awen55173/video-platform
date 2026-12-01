package com.mos.video.model.vo;

import com.mos.user.model.entity.User;
import com.mos.video.model.entity.Video;
import com.mos.video.model.entity.VideoStats;
import lombok.Builder;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 视频列表卡片视图对象（轻量字段，用于首页与投稿列表）
 */
@Data
@Builder
public class VideoCardVO {

    private Long videoId;
    private Long userId;
    private String authorNickname;
    private String authorAvatar;
    private Integer categoryId;
    private String title;
    private String coverUrl;
    private Double duration;
    private Long viewCount;
    private Long likeCount;
    private Long bulletCount;
    private LocalDateTime createTime;

    public static VideoCardVO from(Video video, User author, VideoStats stats) {
        return VideoCardVO.builder()
                .videoId(video.getVideoId())
                .userId(video.getUserId())
                .authorNickname(author != null ? author.getNickname() : "")
                .authorAvatar(author != null ? author.getAvatar() : "")
                .categoryId(video.getCategoryId())
                .title(video.getTitle())
                .coverUrl(video.getCoverUrl())
                .duration(video.getDuration() != null ? video.getDuration() : 0.0)
                .viewCount(stats != null && stats.getViewCount() != null ? stats.getViewCount() : 0L)
                .likeCount(stats != null && stats.getLikeCount() != null ? stats.getLikeCount() : 0L)
                .bulletCount(stats != null && stats.getBulletCount() != null ? stats.getBulletCount() : 0L)
                .createTime(video.getCreateTime())
                .build();
    }
}
