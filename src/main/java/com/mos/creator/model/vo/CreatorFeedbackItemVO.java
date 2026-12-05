package com.mos.creator.model.vo;

import lombok.Builder;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 创作者工作台评论/弹幕反馈管理视图对象
 */
@Data
@Builder
public class CreatorFeedbackItemVO {

    private String source;
    private Long itemId;
    private Long videoId;
    private String videoTitle;
    private Long userId;
    private String authorNickname;
    private String authorAvatar;
    private String content;
    private Long likeCount;
    private Long parentId;
    private Double playbackTime;
    private String color;
    private LocalDateTime createTime;
}
