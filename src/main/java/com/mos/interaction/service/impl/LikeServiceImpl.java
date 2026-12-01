package com.mos.interaction.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.mos.common.BusinessException;
import com.mos.common.ErrorCode;
import com.mos.common.RedisConstants;
import com.mos.common.ThrowUtils;
import com.mos.infra.IdGenerator;
import com.mos.infra.RateLimiter;
import com.mos.interaction.model.dto.CancelVideoActionRequest;
import com.mos.interaction.model.dto.VideoActionRequest;
import com.mos.interaction.model.entity.VideoLike;
import com.mos.interaction.repository.VideoLikeMapper;
import com.mos.interaction.service.LikeService;
import com.mos.security.CurrentUser;
import com.mos.video.repository.VideoStatsMapper;
import com.mos.video.service.VideoLookup;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Objects;

/**
 * 视频点赞与取消点赞服务实现（依赖 VideoLookup 只读边界，避免与 VideoService 循环依赖）
 */
@Service
public class LikeServiceImpl implements LikeService {

    private final VideoLikeMapper videoLikeMapper;
    private final VideoStatsMapper videoStatsMapper;
    private final VideoLookup videoLookup;
    private final IdGenerator idGenerator;
    private final RateLimiter rateLimiter;
    private final long likeRateLimitMaxRequests;

    public LikeServiceImpl(
            VideoLikeMapper videoLikeMapper,
            VideoStatsMapper videoStatsMapper,
            VideoLookup videoLookup,
            IdGenerator idGenerator,
            RateLimiter rateLimiter,
            @Value("${mos.rate-limit.like-per-minute:10}") long likeRateLimitMaxRequests) {
        this.videoLikeMapper = videoLikeMapper;
        this.videoStatsMapper = videoStatsMapper;
        this.videoLookup = videoLookup;
        this.idGenerator = idGenerator;
        this.rateLimiter = rateLimiter;
        this.likeRateLimitMaxRequests = likeRateLimitMaxRequests;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Long likeVideo(VideoActionRequest request) {
        ThrowUtils.throwIf(request == null || request.getVideoId() == null || request.getVideoId() <= 0,
                ErrorCode.PARAMS_ERROR, "视频ID不合法");
        long userId = CurrentUser.requireMatchingUser(request.getUserId());
        long videoId = request.getVideoId();

        checkLikeRateLimit(userId, videoId);
        videoLookup.requirePublished(videoId);

        long likeId = idGenerator.nextId();
        VideoLike record = new VideoLike();
        record.setLikeId(likeId);
        record.setUserId(userId);
        record.setVideoId(videoId);

        try {
            int inserted = videoLikeMapper.insert(record);
            ThrowUtils.throwIf(inserted != 1, ErrorCode.SYSTEM_ERROR, "保存点赞记录失败");
        } catch (DuplicateKeyException ex) {
            throw new BusinessException(ErrorCode.CONFLICT_ERROR, "已点赞该视频");
        }

        int updated = videoStatsMapper.incrementLikeCount(videoId);
        ThrowUtils.throwIf(updated != 1, ErrorCode.SYSTEM_ERROR, "更新视频点赞统计失败");
        return likeId;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean cancelLikeVideo(CancelVideoActionRequest request) {
        long userId = CurrentUser.requireUserId();
        ThrowUtils.throwIf(request == null
                        || request.getId() == null || request.getId() <= 0
                        || request.getVideoId() == null || request.getVideoId() <= 0,
                ErrorCode.PARAMS_ERROR, "取消点赞参数不合法");

        long likeId = request.getId();
        long videoId = request.getVideoId();
        checkLikeRateLimit(userId, videoId);

        VideoLike existing = videoLikeMapper.selectById(likeId);
        ThrowUtils.throwIf(existing == null, ErrorCode.NOT_FOUND_ERROR, "点赞记录不存在");
        ThrowUtils.throwIf(!Objects.equals(existing.getUserId(), userId), ErrorCode.NO_AUTH_ERROR, "无权取消他人点赞");
        ThrowUtils.throwIf(!Objects.equals(existing.getVideoId(), videoId), ErrorCode.PARAMS_ERROR, "点赞记录与视频不匹配");

        int deleted = videoLikeMapper.delete(
                new LambdaQueryWrapper<VideoLike>()
                        .eq(VideoLike::getLikeId, likeId)
                        .eq(VideoLike::getUserId, userId)
                        .eq(VideoLike::getVideoId, videoId));
        ThrowUtils.throwIf(deleted != 1, ErrorCode.NOT_FOUND_ERROR, "点赞记录不存在或已取消");

        int updated = videoStatsMapper.decrementLikeCount(videoId);
        ThrowUtils.throwIf(updated != 1, ErrorCode.SYSTEM_ERROR, "更新视频点赞统计失败");
        return true;
    }

    private void checkLikeRateLimit(long userId, long videoId) {
        rateLimiter.checkWindowLimit(
                RedisConstants.LIKE_RATE_LIMIT_KEY_PREFIX + userId + ":" + videoId,
                RedisConstants.LIKE_RATE_LIMIT_WINDOW,
                RedisConstants.LIKE_RATE_LIMIT_TTL,
                likeRateLimitMaxRequests,
                "操作过于频繁，请稍后再试"
        );
    }
}
