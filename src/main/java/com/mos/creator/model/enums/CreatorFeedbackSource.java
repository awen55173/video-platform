package com.mos.creator.model.enums;

import com.mos.common.BusinessException;
import com.mos.common.ErrorCode;

import java.util.Locale;

/**
 * 创作者反馈管理来源枚举（严格白名单映射，绝不将用户输入拼接至 SQL）
 */
public enum CreatorFeedbackSource {

    COMMENT,
    DANMAKU;

    /**
     * 解析并校验反馈来源参数，仅允许 COMMENT 或 DANMAKU
     */
    public static CreatorFeedbackSource parse(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "不支持的反馈来源，仅支持 COMMENT 或 DANMAKU");
        }
        String normalized = raw.trim().toUpperCase(Locale.ROOT);
        for (CreatorFeedbackSource value : values()) {
            if (value.name().equals(normalized)) {
                return value;
            }
        }
        throw new BusinessException(ErrorCode.PARAMS_ERROR, "不支持的反馈来源，仅支持 COMMENT 或 DANMAKU");
    }
}
