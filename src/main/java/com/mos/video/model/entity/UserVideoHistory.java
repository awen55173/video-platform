package com.mos.video.model.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 用户观看历史实体（联合主键 userId + videoId，物理删除），对应表 `user_video_history`
 */
@Data
@TableName("user_video_history")
public class UserVideoHistory implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Long userId;

    private Long videoId;

    private Double positionSeconds;

    private LocalDateTime watchedAt;
}
