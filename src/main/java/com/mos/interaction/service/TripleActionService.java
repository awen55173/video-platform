package com.mos.interaction.service;

import com.mos.interaction.model.dto.VideoActionRequest;
import com.mos.interaction.model.vo.TripleActionVO;

/**
 * 一键三连服务接口
 */
public interface TripleActionService {

    /**
     * 对已发布视频执行点赞 + 收藏 + 投币（幂等跳过已完成项，余额不足时保留点赞与收藏）
     */
    TripleActionVO tripleAction(VideoActionRequest request);
}
