package com.mos.creator.service;

import com.mos.creator.model.dto.CreatorVideoEditRequest;
import com.mos.creator.model.vo.CreatorPageVO;
import com.mos.creator.model.vo.CreatorVideoItemVO;
import com.mos.video.model.entity.Video;

/**
 * 创作者工作台服务接口
 */
public interface CreatorWorkspaceService {

    /**
     * 校验稿件归属并对未删除视频行加排他锁（非本人或不存在统一返回 NOT_FOUND_ERROR）
     */
    Video owned(long actorUserId, long videoId);

    /**
     * 分页查询当前登录创作者的个人稿件列表（按创建时间倒序，含待审核/已发布/已下架）
     */
    CreatorPageVO<CreatorVideoItemVO> listVideos(int page, int pageSize);

    /**
     * 创作者基于期望旧值编辑稿件标题与简介（乐观并发校验；已发布稿件编辑后回退待审核）
     */
    CreatorVideoItemVO editVideo(long videoId, CreatorVideoEditRequest req);
}
