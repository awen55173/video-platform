package com.mos.video.model.enums;

import lombok.Getter;

/**
 * 视频状态枚举
 */
@Getter
public enum VideoStatus {

    OFFLINE(0, "已下架"),
    PENDING_REVIEW(1, "待审核"),
    PUBLISHED(2, "已发布");

    private final int code;
    private final String label;

    VideoStatus(int code, String label) {
        this.code = code;
        this.label = label;
    }

    /**
     * 判断给定状态码是否为已发布状态
     */
    public static boolean isPublished(Integer status) {
        return status != null && status == PUBLISHED.code;
    }
}
