package com.mos.video.service;

import com.mos.video.model.entity.Video;

import java.util.Collection;
import java.util.Set;

/**
 * 只读的视频存在性与状态查询边界，避免互动/弹幕/评论服务直接依赖 VideoService 产生循环依赖
 */
public interface VideoLookup {

    /**
     * 校验视频存在且未被逻辑删除
     */
    Video requireExists(Long videoId);

    /**
     * 校验视频存在、未删除且处于已发布状态
     */
    Video requirePublished(Long videoId);

    /**
     * 在当前事务中锁定并返回未删除且已发布的视频行
     */
    Video lockPublished(Long videoId);

    /**
     * 在当前事务中锁定并返回未删除的视频行（不限状态）
     */
    Video lockExisting(Long videoId);

    /**
     * 批量筛选出未删除且处于已发布状态的视频 ID 集合
     */
    Set<Long> findPublishedIds(Collection<Long> videoIds);
}
