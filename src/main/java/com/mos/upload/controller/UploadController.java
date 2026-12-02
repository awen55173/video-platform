package com.mos.upload.controller;

import com.mos.common.BaseResponse;
import com.mos.common.ResultUtils;
import com.mos.upload.model.dto.StartUploadRequest;
import com.mos.upload.model.vo.MergeUploadVO;
import com.mos.upload.model.vo.UploadProgressVO;
import com.mos.upload.model.vo.UploadSessionVO;
import com.mos.upload.model.vo.UploadUrlsVO;
import com.mos.upload.service.UploadSessions;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 分片上传控制器（创建/复用会话、分批获取预签名地址、查询续传进度、服务端合并）
 */
@RestController
@RequestMapping("/file/uploads")
public class UploadController {

    private final UploadSessions uploadSessions;

    public UploadController(UploadSessions uploadSessions) {
        this.uploadSessions = uploadSessions;
    }

    /**
     * 创建或复用分片上传会话
     */
    @PostMapping
    public BaseResponse<UploadSessionVO> startUpload(@Valid @RequestBody StartUploadRequest request) {
        return ResultUtils.success(uploadSessions.start(request));
    }

    /**
     * 分批获取分片预签名直传地址
     */
    @GetMapping("/{uploadId}/urls")
    public BaseResponse<UploadUrlsVO> getPresignedUrls(
            @PathVariable String uploadId,
            @RequestParam(defaultValue = "0") int offset,
            @RequestParam(required = false) Integer limit) {
        return ResultUtils.success(uploadSessions.getPresignedUrls(uploadId, offset, limit));
    }

    /**
     * 查询已上传成功的分片序号（断点续传）
     */
    @GetMapping("/{uploadId}/progress")
    public BaseResponse<UploadProgressVO> getProgress(@PathVariable String uploadId) {
        return ResultUtils.success(uploadSessions.getProgress(uploadId));
    }

    /**
     * 请求服务端合并分片
     */
    @PostMapping("/{uploadId}/merge")
    public BaseResponse<MergeUploadVO> mergeUpload(@PathVariable String uploadId) {
        return ResultUtils.success(uploadSessions.merge(uploadId));
    }
}
