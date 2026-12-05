package com.mos.interaction.model.vo;

import lombok.Builder;
import lombok.Data;

/**
 * 评论/弹幕点赞表态聚合视图（包含总点赞数与当前用户是否已点赞）
 */
@Data
@Builder
public class FeedbackReactionVO {

    private String source;
    private Long itemId;
    private long likeCount;
    private boolean liked;
}
