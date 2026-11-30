package com.mos.interaction.model.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 视频投币记录实体，对应表 `coin`
 */
@Data
@TableName("coin")
public class Coin implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @TableId(type = IdType.INPUT)
    private Long coinId;

    private Long userId;

    private Long videoId;

    private Integer amount;

    private LocalDateTime createTime;
}
