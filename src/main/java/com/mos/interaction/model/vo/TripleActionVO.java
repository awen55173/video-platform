package com.mos.interaction.model.vo;

import lombok.Builder;
import lombok.Data;

/**
 * 一键三连最终状态视图对象
 */
@Data
@Builder
public class TripleActionVO {

    private Long videoId;
    private boolean liked;
    private boolean coined;
    private boolean favorited;
    private Long likeId;
    private Long favoriteId;
    private String message;
}
