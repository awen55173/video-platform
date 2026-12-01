package com.mos.interaction.service;

import com.mos.interaction.model.dto.CancelVideoActionRequest;
import com.mos.interaction.model.dto.VideoActionRequest;

/**
 * 视频点赞服务接口
 */
public interface LikeService {

    /**
     * 点赞已发布视频，返回生成的点赞记录 ID
     */
    Long likeVideo(VideoActionRequest request);

    /**
     * 取消点赞（校验记录归属及所属视频一致后物理删除并原子减计数）
     */
    boolean cancelLikeVideo(CancelVideoActionRequest request);
}
