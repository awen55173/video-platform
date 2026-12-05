package com.mos.creator.controller;

import com.mos.common.BaseResponse;
import com.mos.common.ResultUtils;
import com.mos.creator.model.dto.CreatorVideoEditRequest;
import com.mos.creator.model.dto.CreatorVideoStatusRequest;
import com.mos.creator.model.vo.CreatorFeedbackItemVO;
import com.mos.creator.model.vo.CreatorPageVO;
import com.mos.creator.model.vo.CreatorVideoItemVO;
import com.mos.creator.service.CreatorFeedbackService;
import com.mos.creator.service.CreatorWorkspaceService;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 创作者工作台控制器
 */
@RestController
@RequestMapping("/creator")
public class CreatorWorkspaceController {

    private final CreatorWorkspaceService creatorWorkspaceService;
    private final CreatorFeedbackService creatorFeedbackService;

    public CreatorWorkspaceController(CreatorWorkspaceService creatorWorkspaceService) {
        this(creatorWorkspaceService, null);
    }

    @Autowired
    public CreatorWorkspaceController(
            CreatorWorkspaceService creatorWorkspaceService,
            CreatorFeedbackService creatorFeedbackService) {
        this.creatorWorkspaceService = creatorWorkspaceService;
        this.creatorFeedbackService = creatorFeedbackService;
    }

    /**
     * 分页查询当前创作者的个人稿件列表
     */
    @GetMapping("/videos")
    public BaseResponse<CreatorPageVO<CreatorVideoItemVO>> listVideos(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int pageSize) {
        return ResultUtils.success(creatorWorkspaceService.listVideos(page, pageSize));
    }

    /**
     * 创作者基于期望旧值编辑稿件标题与简介
     */
    @PatchMapping("/videos/{id}")
    public BaseResponse<CreatorVideoItemVO> editVideo(
            @PathVariable("id") long videoId,
            @Valid @RequestBody CreatorVideoEditRequest req) {
        return ResultUtils.success(creatorWorkspaceService.editVideo(videoId, req));
    }

    /**
     * 创作者切换稿件上下架状态（已发布->已下架 或 已下架->待审核）
     */
    @PutMapping("/videos/{id}/status")
    public BaseResponse<CreatorVideoItemVO> updateVideoStatus(
            @PathVariable("id") long videoId,
            @Valid @RequestBody CreatorVideoStatusRequest req) {
        return ResultUtils.success(creatorWorkspaceService.updateVideoStatus(videoId, req));
    }

    /**
     * 创作者逻辑删除个人稿件
     */
    @DeleteMapping("/videos/{id}")
    public BaseResponse<Void> deleteVideo(@PathVariable("id") long videoId) {
        creatorWorkspaceService.deleteVideo(videoId);
        return ResultUtils.success(null);
    }

    /**
     * 分页查询创作者名下视频收到的评论或弹幕
     */
    @GetMapping("/feedback")
    public BaseResponse<CreatorPageVO<CreatorFeedbackItemVO>> listFeedback(
            @RequestParam String source,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int pageSize) {
        return ResultUtils.success(creatorFeedbackService.listFeedback(source, page, pageSize));
    }

    /**
     * 创作者删除名下视频收到的评论或弹幕
     */
    @DeleteMapping("/feedback/{source}/{id}")
    public BaseResponse<Void> deleteFeedback(
            @PathVariable String source,
            @PathVariable("id") long itemId) {
        creatorFeedbackService.deleteFeedback(source, itemId);
        return ResultUtils.success(null);
    }
}
