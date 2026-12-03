package com.mos.danmaku.service;

import com.mos.danmaku.model.vo.BulletWindowVO;

/**
 * 历史弹幕窗口读取服务（60 秒分段 + 游标分页 + 版本化缓存）
 */
public interface BulletWindows {

    int WINDOW_SECONDS = 60;
    int DEFAULT_PAGE_SIZE = 500;
    int MAX_PAGE_SIZE = 500;
    int MAX_BUCKET = 100_000;

    /**
     * 按 60 秒分段与游标分页读取指定视频的历史弹幕窗口
     *
     * @param videoId   视频 ID
     * @param bucket    0-based 60 秒分段下标（为空时默认 0，对应 [0, 60)）
     * @param afterTime 游标上一页最后一条弹幕的播放时间（与 afterId 成对传入）
     * @param afterId   游标上一页最后一条弹幕 ID（与 afterTime 成对传入）
     * @param limit     单页最大返回条数（为空默认 500，上限 500）
     * @return 历史弹幕窗口及下一页游标
     */
    BulletWindowVO getWindow(Long videoId, Integer bucket, Double afterTime, Long afterId, Integer limit);

    /**
     * 使用默认每页 500 条读取历史弹幕窗口
     */
    default BulletWindowVO getWindow(Long videoId, Integer bucket, Double afterTime, Long afterId) {
        return getWindow(videoId, bucket, afterTime, afterId, DEFAULT_PAGE_SIZE);
    }
}
