package com.mos.danmaku.model.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 已删除弹幕墓碑实体，对应表 `deleted_bullet`
 */
@Data
@TableName("deleted_bullet")
public class DeletedBullet implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @TableId(type = IdType.INPUT)
    private Long bulletId;

    private Long videoId;

    private Long userId;

    private String payloadHash;

    private LocalDateTime deletedAt;
}
