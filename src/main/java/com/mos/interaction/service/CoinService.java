package com.mos.interaction.service;

import com.mos.interaction.model.dto.VideoActionRequest;

/**
 * 视频投币服务接口
 */
public interface CoinService {

    /**
     * 对已发布视频投币（同一事务内记录投币、条件扣减用户硬币余额并累加视频投币数）
     */
    boolean coinVideo(VideoActionRequest request);
}
