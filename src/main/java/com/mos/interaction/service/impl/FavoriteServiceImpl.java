package com.mos.interaction.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.mos.common.RedisConstants;
import com.mos.infra.IdGenerator;
import com.mos.infra.RateLimiter;
import com.mos.interaction.model.dto.CancelVideoActionRequest;
import com.mos.interaction.model.dto.VideoActionRequest;
import com.mos.interaction.model.entity.Favorite;
import com.mos.interaction.repository.FavoriteMapper;
import com.mos.interaction.service.FavoriteService;
import com.mos.video.repository.VideoStatsMapper;
import com.mos.video.service.VideoLookup;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionOperations;

/**
 * 视频收藏与取消收藏服务实现（依赖 VideoLookup 只读边界，避免与 VideoService 循环依赖）
 */
@Service
public class FavoriteServiceImpl extends AbstractVideoToggleInteractionService<Favorite> implements FavoriteService {

    private final FavoriteMapper favoriteMapper;
    private final VideoStatsMapper videoStatsMapper;

    public FavoriteServiceImpl(
            FavoriteMapper favoriteMapper,
            VideoStatsMapper videoStatsMapper,
            VideoLookup videoLookup,
            IdGenerator idGenerator,
            RateLimiter rateLimiter,
            TransactionOperations transactionOperations,
            @Value("${mos.rate-limit.favorite-per-minute:10}") long favoriteRateLimitMaxRequests) {
        super(
                videoLookup,
                idGenerator,
                rateLimiter,
                transactionOperations,
                RedisConstants.FAVORITE_RATE_LIMIT_KEY_PREFIX,
                RedisConstants.FAVORITE_RATE_LIMIT_WINDOW,
                RedisConstants.FAVORITE_RATE_LIMIT_TTL,
                favoriteRateLimitMaxRequests,
                "收藏"
        );
        this.favoriteMapper = favoriteMapper;
        this.videoStatsMapper = videoStatsMapper;
    }

    @Override
    public Long favoriteVideo(VideoActionRequest request) {
        return doAdd(request);
    }

    @Override
    public boolean cancelFavoriteVideo(CancelVideoActionRequest request) {
        return doCancel(request);
    }

    @Override
    protected Favorite buildRecord(long id, long userId, long videoId) {
        Favorite record = new Favorite();
        record.setFavoriteId(id);
        record.setUserId(userId);
        record.setVideoId(videoId);
        return record;
    }

    @Override
    protected int insertRecord(Favorite record) {
        return favoriteMapper.insert(record);
    }

    @Override
    protected int incrementStats(long videoId) {
        return videoStatsMapper.incrementFavoriteCount(videoId);
    }

    @Override
    protected Favorite findById(long id) {
        return favoriteMapper.selectById(id);
    }

    @Override
    protected Long extractUserId(Favorite record) {
        return record.getUserId();
    }

    @Override
    protected Long extractVideoId(Favorite record) {
        return record.getVideoId();
    }

    @Override
    protected int deleteRecord(long id, long userId, long videoId) {
        return favoriteMapper.delete(
                new LambdaQueryWrapper<Favorite>()
                        .eq(Favorite::getFavoriteId, id)
                        .eq(Favorite::getUserId, userId)
                        .eq(Favorite::getVideoId, videoId));
    }

    @Override
    protected int decrementStats(long videoId) {
        return videoStatsMapper.decrementFavoriteCount(videoId);
    }
}
