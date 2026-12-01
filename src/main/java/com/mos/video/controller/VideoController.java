package com.mos.video.controller;

import com.mos.common.BaseResponse;
import com.mos.common.PageResult;
import com.mos.common.ResultUtils;
import com.mos.video.model.dto.VideoDetailRequest;
import com.mos.video.model.vo.VideoCardVO;
import com.mos.video.model.vo.VideoDetailVO;
import com.mos.video.service.VideoService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 视频列表、详情与投稿查询控制器
 */
@RestController
@RequestMapping("/video")
public class VideoController {

    private final VideoService videoService;

    public VideoController(VideoService videoService) {
        this.videoService = videoService;
    }

    /**
     * 首页/分区已发布视频分页列表
     */
    @GetMapping("/list")
    public BaseResponse<PageResult<VideoCardVO>> listVideos(
            @RequestParam(defaultValue = "1") Integer current,
            @RequestParam(defaultValue = "20") Integer pageSize,
            @RequestParam(required = false) Integer categoryId) {
        return ResultUtils.success(videoService.listVideos(current, pageSize, categoryId));
    }

    /**
     * 获取已发布视频详情
     */
    @PostMapping("/detail")
    public BaseResponse<VideoDetailVO> getVideoDetail(@Valid @RequestBody VideoDetailRequest req) {
        return ResultUtils.success(videoService.getVideoDetail(req.getVideoId()));
    }

    /**
     * 获取指定创作者的已发布投稿列表
     */
    @GetMapping("/submit/list")
    public BaseResponse<PageResult<VideoCardVO>> listSubmittedVideos(
            @RequestParam Long userId,
            @RequestParam(defaultValue = "1") Integer current,
            @RequestParam(defaultValue = "20") Integer pageSize) {
        return ResultUtils.success(videoService.listSubmittedVideos(userId, current, pageSize));
    }
}
