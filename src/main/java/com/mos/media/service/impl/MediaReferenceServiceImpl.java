package com.mos.media.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.mos.media.MediaPolicy;
import com.mos.media.service.MediaReferenceService;
import com.mos.upload.UploadPolicy;
import com.mos.user.model.entity.User;
import com.mos.user.repository.UserMapper;
import com.mos.video.model.entity.Video;
import com.mos.video.model.enums.VideoStatus;
import com.mos.video.repository.VideoMapper;
import org.springframework.stereotype.Service;

/**
 * 基于 MyBatis-Plus 的媒体引用鉴权实现：仅允许访问已发布视频或有效用户头像引用的对象
 */
@Service
public class MediaReferenceServiceImpl implements MediaReferenceService {

    private final VideoMapper videoMapper;
    private final UserMapper userMapper;

    public MediaReferenceServiceImpl(VideoMapper videoMapper, UserMapper userMapper) {
        this.videoMapper = videoMapper;
        this.userMapper = userMapper;
    }

    @Override
    public boolean isReferenced(String objectName) {
        if (!MediaPolicy.isValidObjectName(objectName)) {
            return false;
        }
        String mediaPath = UploadPolicy.mediaUrl(objectName);
        boolean referencedByVideo = videoMapper.exists(
                new LambdaQueryWrapper<Video>()
                        .eq(Video::getStatus, VideoStatus.PUBLISHED.getCode())
                        .and(w -> w.eq(Video::getFileUrl, mediaPath).or().eq(Video::getCoverUrl, mediaPath))
        );
        if (referencedByVideo) {
            return true;
        }
        if (MediaPolicy.isImage(objectName)) {
            return userMapper.exists(
                    new LambdaQueryWrapper<User>()
                            .eq(User::getAvatar, mediaPath)
            );
        }
        return false;
    }
}
