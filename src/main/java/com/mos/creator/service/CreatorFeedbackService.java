package com.mos.creator.service;

import com.mos.creator.model.vo.CreatorFeedbackItemVO;
import com.mos.creator.model.vo.CreatorPageVO;

/**
 * 创作者工作台评论/弹幕反馈管理服务接口
 */
public interface CreatorFeedbackService {

    /**
     * 分页查询当前创作者名下未删除视频收到的评论或弹幕
     */
    CreatorPageVO<CreatorFeedbackItemVO> listFeedback(String source, int page, int pageSize);

    /**
     * 校验归属并删除名下视频的一条评论或弹幕（弹幕同步写墓碑并递增 bullet_revision）
     */
    void deleteFeedback(String source, long itemId);
}
