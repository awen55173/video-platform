package com.mos.video.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.mos.common.ErrorCode;
import com.mos.common.ThrowUtils;
import com.mos.video.model.entity.Video;
import com.mos.video.model.enums.VideoStatus;
import com.mos.video.repository.VideoMapper;
import com.mos.video.service.VideoLookup;
import org.springframework.stereotype.Service;

import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 只读视频存在性/状态查询边界实现（仅依赖 VideoMapper）
 */
@Service
public class VideoLookupImpl implements VideoLookup {

    private final VideoMapper videoMapper;

    public VideoLookupImpl(VideoMapper videoMapper) {
        this.videoMapper = videoMapper;
    }

    @Override
    public Video requireExists(Long videoId) {
        requireValidVideoId(videoId);
        Video video = videoMapper.selectById(videoId);
        ThrowUtils.throwIf(video == null, ErrorCode.NOT_FOUND_ERROR, "视频不存在");
        return video;
    }

    @Override
    public Video requirePublished(Long videoId) {
        requireValidVideoId(videoId);
        Video video = videoMapper.selectById(videoId);
        ThrowUtils.throwIf(video == null || !VideoStatus.isPublished(video.getStatus()),
                ErrorCode.NOT_FOUND_ERROR, "视频不存在或未发布");
        return video;
    }

    @Override
    public Video lockPublished(Long videoId) {
        requireValidVideoId(videoId);
        Video video = videoMapper.selectByIdAndStatusForUpdate(videoId, VideoStatus.PUBLISHED.getCode());
        ThrowUtils.throwIf(video == null, ErrorCode.NOT_FOUND_ERROR, "视频不存在或未发布");
        return video;
    }

    @Override
    public Video lockExisting(Long videoId) {
        requireValidVideoId(videoId);
        Video video = videoMapper.selectByIdForUpdate(videoId);
        ThrowUtils.throwIf(video == null, ErrorCode.NOT_FOUND_ERROR, "视频不存在");
        return video;
    }

    @Override
    public Set<Long> findPublishedIds(Collection<Long> videoIds) {
        if (videoIds == null || videoIds.isEmpty()) {
            return Set.of();
        }
        List<Long> validIds = videoIds.stream()
                .filter(id -> id != null && id > 0)
                .distinct()
                .toList();
        if (validIds.isEmpty()) {
            return Set.of();
        }
        return videoMapper.selectList(
                        new LambdaQueryWrapper<Video>()
                                .select(Video::getVideoId)
                                .in(Video::getVideoId, validIds)
                                .eq(Video::getStatus, VideoStatus.PUBLISHED.getCode()))
                .stream()
                .map(Video::getVideoId)
                .filter(Objects::nonNull)
                .collect(Collectors.toUnmodifiableSet());
    }

    private void requireValidVideoId(Long videoId) {
        ThrowUtils.throwIf(videoId == null || videoId <= 0, ErrorCode.PARAMS_ERROR, "视频ID不合法");
    }
}
