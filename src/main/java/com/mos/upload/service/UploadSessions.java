package com.mos.upload.service;

import com.mos.upload.model.dto.StartUploadRequest;
import com.mos.upload.model.vo.MergeUploadVO;
import com.mos.upload.model.vo.UploadProgressVO;
import com.mos.upload.model.vo.UploadSessionVO;
import com.mos.upload.model.vo.UploadUrlsVO;

/**
 * 分片上传会话状态机服务接口
 */
public interface UploadSessions {

    /**
     * 创建或复用分片上传会话
     */
    UploadSessionVO start(StartUploadRequest request);

    /**
     * 分批获取分片的预签名直传地址（每批上限 32）
     */
    UploadUrlsVO getPresignedUrls(String uploadId, int offset, Integer limit);

    /**
     * 查询会话已上传成功的分片序号（断点续传）
     */
    UploadProgressVO getProgress(String uploadId);

    /**
     * 服务端三段式合并分片并落库文件记录
     */
    MergeUploadVO merge(String uploadId);
}
