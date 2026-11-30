package com.mos.video.model.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 视频统计实体，对应表 `video_stats`
 */
@Data
@TableName("video_stats")
public class VideoStats implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @TableId(type = IdType.INPUT)
    private Long videoId;

    private Long viewCount;

    private Long likeCount;

    private Long coinCount;

    private Long favoriteCount;

    private Long commentCount;

    private Long bulletCount;

    private Long bulletRevision;

    private LocalDateTime createTime;

    private LocalDateTime updateTime;

    @TableLogic
    private Integer isDelete;
}
