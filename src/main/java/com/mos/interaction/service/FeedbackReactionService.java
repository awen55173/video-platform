package com.mos.interaction.service;

import com.mos.interaction.model.dto.FeedbackReactionRequest;
import com.mos.interaction.model.vo.FeedbackReactionVO;

import java.util.List;

/**
 * 评论/弹幕点赞表态服务接口
 */
public interface FeedbackReactionService {

    /**
     * 幂等设置或取消当前用户对评论/弹幕的点赞表态（仅限已发布视频下的目标）
     */
    FeedbackReactionVO setReaction(FeedbackReactionRequest req);

    /**
     * 批量查询指定评论/弹幕的点赞数与当前用户是否已点赞
     */
    List<FeedbackReactionVO> getReactions(String source, List<Long> itemIds);
}
