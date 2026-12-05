package com.mos.search.model.vo;

import com.mos.search.model.doc.VideoDoc;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 视频全文搜索结果视图对象
 */
public record VideoSearchVO(
        Long videoId,
        Long userId,
        String nickname,
        String title,
        String description,
        List<String> tags,
        String coverUrl,
        Double duration,
        Long viewCount,
        Long bulletCount,
        LocalDateTime createTime
) {

    public static VideoSearchVO from(VideoDoc doc) {
        return new VideoSearchVO(
                doc.getId(),
                doc.getUserId(),
                doc.getNickname(),
                doc.getTitle(),
                doc.getDescription(),
                doc.getTags() != null ? doc.getTags() : List.of(),
                doc.getCoverUrl(),
                doc.getDuration() != null ? doc.getDuration() : 0.0,
                doc.getViewCount() != null ? doc.getViewCount() : 0L,
                doc.getBulletCount() != null ? doc.getBulletCount() : 0L,
                doc.getCreateTime()
        );
    }
}
