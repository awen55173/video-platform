package com.mos.interaction.controller;

import com.mos.common.BaseResponse;
import com.mos.common.ResultUtils;
import com.mos.interaction.model.dto.FeedbackReactionRequest;
import com.mos.interaction.model.vo.FeedbackReactionVO;
import com.mos.interaction.service.FeedbackReactionService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 评论/弹幕点赞表态控制器
 */
@RestController
@RequestMapping("/feedback/reactions")
public class FeedbackReactionController {

    private final FeedbackReactionService feedbackReactionService;

    public FeedbackReactionController(FeedbackReactionService feedbackReactionService) {
        this.feedbackReactionService = feedbackReactionService;
    }

    /**
     * 幂等设置或取消评论/弹幕点赞表态
     */
    @PutMapping
    public BaseResponse<FeedbackReactionVO> setReaction(@Valid @RequestBody FeedbackReactionRequest req) {
        return ResultUtils.success(feedbackReactionService.setReaction(req));
    }

    /**
     * 批量读取评论/弹幕点赞数与当前用户是否点赞
     */
    @GetMapping
    public BaseResponse<List<FeedbackReactionVO>> getReactions(
            @RequestParam String source,
            @RequestParam List<Long> itemIds) {
        return ResultUtils.success(feedbackReactionService.getReactions(source, itemIds));
    }
}
