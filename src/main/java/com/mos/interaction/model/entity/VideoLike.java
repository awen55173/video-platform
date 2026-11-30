package com.mos.interaction.model.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 视频点赞记录实体（物理删除），对应表 `video_like`
 */
@Data
@TableName("video_like")
public class VideoLike implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @TableId(type = IdType.INPUT)
    private Long likeId;

    private Long userId;

    private Long videoId;

    private LocalDateTime createTime;
}
