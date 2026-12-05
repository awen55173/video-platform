package com.mos.interaction.model.enums;

import com.mos.common.BusinessException;
import com.mos.common.ErrorCode;

import java.util.Locale;

/**
 * 评论/弹幕表态目标来源枚举（映射至数据库约束值 COMMENT / BULLET）
 */
public enum FeedbackReactionSource {

    COMMENT("COMMENT"),
    BULLET("BULLET");

    private final String dbValue;

    FeedbackReactionSource(String dbValue) {
        this.dbValue = dbValue;
    }

    public String dbValue() {
        return dbValue;
    }

    /**
     * 解析表态来源参数（兼容 DANMAKU 别名，其余值直接拒绝）
     */
    public static FeedbackReactionSource parse(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "不支持的表态来源，仅支持 COMMENT 或 BULLET/DANMAKU");
        }
        return switch (raw.trim().toUpperCase(Locale.ROOT)) {
            case "COMMENT" -> COMMENT;
            case "BULLET", "DANMAKU" -> BULLET;
            default -> throw new BusinessException(
                    ErrorCode.PARAMS_ERROR, "不支持的表态来源，仅支持 COMMENT 或 BULLET/DANMAKU");
        };
    }
}
