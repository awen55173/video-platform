package com.mos.video.service;

import com.mos.common.PageResult;
import com.mos.video.model.vo.VideoCardVO;
import com.mos.video.model.vo.VideoDetailVO;

/**
 * 视频领域核心服务接口
 */
public interface VideoService {

    /**
     * 分页查询已发布视频列表（可选按分区过滤）
     */
    PageResult<VideoCardVO> listVideos(Integer current, Integer pageSize, Integer categoryId);

    /**
     * 查询已发布视频详情（匿名可访问，已登录用户预留互动状态）
     */
    VideoDetailVO getVideoDetail(Long videoId);

    /**
     * 分页查询指定创作者的已发布投稿列表
     */
    PageResult<VideoCardVO> listSubmittedVideos(Long userId, Integer current, Integer pageSize);
}
