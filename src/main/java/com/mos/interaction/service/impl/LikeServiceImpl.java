package com.mos.interaction.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.mos.common.RedisConstants;
import com.mos.infra.IdGenerator;
import com.mos.infra.RateLimiter;
import com.mos.interaction.model.dto.CancelVideoActionRequest;
import com.mos.interaction.model.dto.VideoActionRequest;
import com.mos.interaction.model.entity.VideoLike;
import com.mos.interaction.repository.VideoLikeMapper;
import com.mos.interaction.service.LikeService;
import com.mos.video.repository.VideoStatsMapper;
import com.mos.video.service.VideoLookup;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionOperations;

/**
 * 视频点赞与取消点赞服务实现（依赖 VideoLookup 只读边界，避免与 VideoService 循环依赖）
 */
@Service
public class LikeServiceImpl extends AbstractVideoToggleInteractionService<VideoLike> implements LikeService {

    private final VideoLikeMapper videoLikeMapper;
    private final VideoStatsMapper videoStatsMapper;

    public LikeServiceImpl(
            VideoLikeMapper videoLikeMapper,
            VideoStatsMapper videoStatsMapper,
            VideoLookup videoLookup,
            IdGenerator idGenerator,
            RateLimiter rateLimiter,
            TransactionOperations transactionOperations,
            @Value("${mos.rate-limit.like-per-minute:10}") long likeRateLimitMaxRequests) {
        super(
                videoLookup,
                idGenerator,
                rateLimiter,
                transactionOperations,
                RedisConstants.LIKE_RATE_LIMIT_KEY_PREFIX,
                RedisConstants.LIKE_RATE_LIMIT_WINDOW,
                RedisConstants.LIKE_RATE_LIMIT_TTL,
                likeRateLimitMaxRequests,
                "点赞"
        );
        this.videoLikeMapper = videoLikeMapper;
        this.videoStatsMapper = videoStatsMapper;
    }

    @Override
    public Long likeVideo(VideoActionRequest request) {
        return doAdd(request);
    }

    @Override
    public boolean cancelLikeVideo(CancelVideoActionRequest request) {
        return doCancel(request);
    }

    @Override
    protected VideoLike buildRecord(long id, long userId, long videoId) {
        VideoLike record = new VideoLike();
        record.setLikeId(id);
        record.setUserId(userId);
        record.setVideoId(videoId);
        return record;
    }

    @Override
    protected int insertRecord(VideoLike record) {
        return videoLikeMapper.insert(record);
    }

    @Override
    protected int incrementStats(long videoId) {
        return videoStatsMapper.incrementLikeCount(videoId);
    }

    @Override
    protected VideoLike findById(long id) {
        return videoLikeMapper.selectById(id);
    }

    @Override
    protected Long extractUserId(VideoLike record) {
        return record.getUserId();
    }

    @Override
    protected Long extractVideoId(VideoLike record) {
        return record.getVideoId();
    }

    @Override
    protected int deleteRecord(long id, long userId, long videoId) {
        return videoLikeMapper.delete(
                new LambdaQueryWrapper<VideoLike>()
                        .eq(VideoLike::getLikeId, id)
                        .eq(VideoLike::getUserId, userId)
                        .eq(VideoLike::getVideoId, videoId));
    }

    @Override
    protected int decrementStats(long videoId) {
        return videoStatsMapper.decrementLikeCount(videoId);
    }
}
