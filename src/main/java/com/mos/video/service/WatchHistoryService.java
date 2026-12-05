package com.mos.video.service;

import com.mos.video.model.dto.WatchHistoryReportRequest;
import com.mos.video.model.vo.WatchHistoryPageVO;

/**
 * 用户观看历史服务接口
 */
public interface WatchHistoryService {

    /**
     * 上报或更新当前用户的视频播放进度（基于 UPSERT）
     */
    void reportProgress(WatchHistoryReportRequest req);

    /**
     * 按最近观看时间倒序分页查询当前用户的观看历史（仅展示已发布视频）
     */
    WatchHistoryPageVO listHistory(int page, int pageSize);

    /**
     * 删除当前用户指定视频的一条观看历史
     */
    void deleteHistoryItem(long videoId);

    /**
     * 清空当前用户的全部观看历史
     */
    void clearHistory();
}
