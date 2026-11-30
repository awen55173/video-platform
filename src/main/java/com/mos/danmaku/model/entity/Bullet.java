package com.mos.danmaku.model.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 弹幕实体（物理删除 + 墓碑表防复活），对应表 `bullet`
 */
@Data
@TableName("bullet")
public class Bullet implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @TableId(type = IdType.INPUT)
    private Long bulletId;

    private Long videoId;

    private Long userId;

    private String content;

    private String color;

    private Double playbackTime;

    private Long likeCount;

    private LocalDateTime createTime;
}
