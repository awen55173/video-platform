package com.mos.interaction.service;

import com.mos.interaction.model.dto.CancelVideoActionRequest;
import com.mos.interaction.model.dto.VideoActionRequest;

/**
 * 视频收藏服务接口
 */
public interface FavoriteService {

    /**
     * 收藏已发布视频，返回生成的收藏记录 ID
     */
    Long favoriteVideo(VideoActionRequest request);

    /**
     * 取消收藏（校验记录归属及所属视频一致后物理删除并原子减计数）
     */
    boolean cancelFavoriteVideo(CancelVideoActionRequest request);
}
