package com.mos.video.controller;

import com.mos.common.BaseResponse;
import com.mos.common.ResultUtils;
import com.mos.video.model.dto.VideoSubmitRequest;
import com.mos.video.model.vo.VideoSubmitVO;
import com.mos.video.service.VideoSubmitService;
import jakarta.validation.Valid;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * 视频投稿控制器（multipart 表单 + 可选封面上传，需登录访问）
 */
@RestController
@RequestMapping("/video")
public class VideoSubmitController {

    private final VideoSubmitService videoSubmitService;

    public VideoSubmitController(VideoSubmitService videoSubmitService) {
        this.videoSubmitService = videoSubmitService;
    }

    /**
     * 提交视频投稿
     */
    @PostMapping(value = "/submit", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public BaseResponse<VideoSubmitVO> submitVideo(
            @Valid @ModelAttribute VideoSubmitRequest request,
            @RequestPart(value = "cover", required = false) MultipartFile cover) {
        return ResultUtils.success(videoSubmitService.submitVideo(request, cover));
    }
}
