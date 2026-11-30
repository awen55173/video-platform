package com.mos.interaction.model.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 评论/弹幕点赞表态实体（物理删除），对应表 `feedback_reaction`
 */
@Data
@TableName("feedback_reaction")
public class FeedbackReaction implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @TableId(type = IdType.INPUT)
    private Long reactionId;

    private String source;

    private Long itemId;

    private Long userId;

    private Integer reactionType;

    private LocalDateTime createTime;
}
