package com.mos.video.service;

import com.mos.video.model.dto.VideoSubmitRequest;
import com.mos.video.model.vo.VideoSubmitVO;
import org.springframework.web.multipart.MultipartFile;

/**
 * 视频投稿服务接口
 */
public interface VideoSubmitService {

    /**
     * 校验上传归属与封面图后提交视频投稿
     */
    VideoSubmitVO submitVideo(VideoSubmitRequest request, MultipartFile cover);
}
