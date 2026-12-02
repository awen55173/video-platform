package com.mos.video.model.vo;

import java.time.LocalDateTime;

/**
 * 视频投稿成功返回结果
 */
public record VideoSubmitVO(
        Long videoId,
        String title,
        String fileUrl,
        String coverUrl,
        Integer status,
        LocalDateTime createTime
) {
}
