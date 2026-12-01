package com.mos.video.model.vo;

import com.mos.user.model.entity.User;
import com.mos.video.model.entity.Category;
import com.mos.video.model.entity.Video;
import com.mos.video.model.entity.VideoStats;
import lombok.Builder;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 视频详情视图对象（含基础统计与当前用户互动状态）
 */
@Data
@Builder
public class VideoDetailVO {

    private Long videoId;
    private Long userId;
    private String authorNickname;
    private String authorAvatar;
    private Integer categoryId;
    private String categoryName;
    private String title;
    private String coverUrl;
    private String fileUrl;
    private Integer type;
    private Double duration;
    private List<String> tags;
    private String description;
    private Integer status;
    private Long viewCount;
    private Long likeCount;
    private Long coinCount;
    private Long favoriteCount;
    private Long commentCount;
    private Long bulletCount;
    private boolean liked;
    private boolean coined;
    private boolean favorited;
    private Long likeId;
    private Long favoriteId;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;

    public static VideoDetailVO from(
            Video video,
            User author,
            Category category,
            VideoStats stats,
            List<String> tags,
            boolean liked,
            boolean coined,
            boolean favorited) {
        return from(video, author, category, stats, tags, liked, coined, favorited, null, null);
    }

    public static VideoDetailVO from(
            Video video,
            User author,
            Category category,
            VideoStats stats,
            List<String> tags,
            boolean liked,
            boolean coined,
            boolean favorited,
            Long likeId,
            Long favoriteId) {
        return VideoDetailVO.builder()
                .videoId(video.getVideoId())
                .userId(video.getUserId())
                .authorNickname(author != null ? author.getNickname() : "")
                .authorAvatar(author != null ? author.getAvatar() : "")
                .categoryId(video.getCategoryId())
                .categoryName(category != null ? category.getCategoryName() : "")
                .title(video.getTitle())
                .coverUrl(video.getCoverUrl())
                .fileUrl(video.getFileUrl())
                .type(video.getType())
                .duration(video.getDuration() != null ? video.getDuration() : 0.0)
                .tags(tags == null ? List.of() : tags)
                .description(video.getDescription())
                .status(video.getStatus())
                .viewCount(stats != null && stats.getViewCount() != null ? stats.getViewCount() : 0L)
                .likeCount(stats != null && stats.getLikeCount() != null ? stats.getLikeCount() : 0L)
                .coinCount(stats != null && stats.getCoinCount() != null ? stats.getCoinCount() : 0L)
                .favoriteCount(stats != null && stats.getFavoriteCount() != null ? stats.getFavoriteCount() : 0L)
                .commentCount(stats != null && stats.getCommentCount() != null ? stats.getCommentCount() : 0L)
                .bulletCount(stats != null && stats.getBulletCount() != null ? stats.getBulletCount() : 0L)
                .liked(liked)
                .coined(coined)
                .favorited(favorited)
                .likeId(likeId)
                .favoriteId(favoriteId)
                .createTime(video.getCreateTime())
                .updateTime(video.getUpdateTime())
                .build();
    }
}
