package com.mos.interaction.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.mos.common.ErrorCode;
import com.mos.common.RedisConstants;
import com.mos.common.ThrowUtils;
import com.mos.infra.IdGenerator;
import com.mos.infra.RateLimiter;
import com.mos.interaction.model.dto.VideoActionRequest;
import com.mos.interaction.model.entity.Coin;
import com.mos.interaction.model.entity.Favorite;
import com.mos.interaction.model.entity.VideoLike;
import com.mos.interaction.model.vo.TripleActionVO;
import com.mos.interaction.repository.CoinMapper;
import com.mos.interaction.repository.FavoriteMapper;
import com.mos.interaction.repository.VideoLikeMapper;
import com.mos.interaction.service.TripleActionService;
import com.mos.security.CurrentUser;
import com.mos.user.repository.UserStatsMapper;
import com.mos.video.repository.VideoStatsMapper;
import com.mos.video.service.VideoLookup;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionOperations;

import java.util.function.IntSupplier;
import java.util.function.LongFunction;
import java.util.function.Supplier;
import java.util.function.ToIntFunction;
import java.util.function.ToLongFunction;

/**
 * 一键三连服务实现：事务外限流；事务内幂等补齐点赞、收藏、投币，冲突回查走当前读（FOR SHARE）规避 REPEATABLE READ 快照读与 S 锁升级死锁，
 * 投币采用“先插 coin + Savepoint 回滚”避免余额不足或冲突路径锁热点 user_stats 行
 */
@Service
public class TripleActionServiceImpl implements TripleActionService {

    private static final int COIN_AMOUNT = 1;

    private final VideoLikeMapper videoLikeMapper;
    private final FavoriteMapper favoriteMapper;
    private final CoinMapper coinMapper;
    private final VideoStatsMapper videoStatsMapper;
    private final UserStatsMapper userStatsMapper;
    private final VideoLookup videoLookup;
    private final IdGenerator idGenerator;
    private final RateLimiter rateLimiter;
    private final TransactionOperations transactionOperations;
    private final long tripleRateLimitMaxRequests;

    public TripleActionServiceImpl(
            VideoLikeMapper videoLikeMapper,
            FavoriteMapper favoriteMapper,
            CoinMapper coinMapper,
            VideoStatsMapper videoStatsMapper,
            UserStatsMapper userStatsMapper,
            VideoLookup videoLookup,
            IdGenerator idGenerator,
            RateLimiter rateLimiter,
            TransactionOperations transactionOperations,
            @Value("${mos.rate-limit.triple-per-minute:10}") long tripleRateLimitMaxRequests) {
        this.videoLikeMapper = videoLikeMapper;
        this.favoriteMapper = favoriteMapper;
        this.coinMapper = coinMapper;
        this.videoStatsMapper = videoStatsMapper;
        this.userStatsMapper = userStatsMapper;
        this.videoLookup = videoLookup;
        this.idGenerator = idGenerator;
        this.rateLimiter = rateLimiter;
        this.transactionOperations = transactionOperations;
        this.tripleRateLimitMaxRequests = tripleRateLimitMaxRequests;
    }

    @Override
    public TripleActionVO tripleAction(VideoActionRequest request) {
        ThrowUtils.throwIf(request == null || request.getVideoId() == null || request.getVideoId() <= 0,
                ErrorCode.PARAMS_ERROR, "视频ID不合法");
        long userId = CurrentUser.requireMatchingUser(request.getUserId());
        long videoId = request.getVideoId();

        rateLimiter.checkWindowLimit(
                RedisConstants.TRIPLE_RATE_LIMIT_KEY_PREFIX + userId + ":" + videoId,
                RedisConstants.TRIPLE_RATE_LIMIT_WINDOW,
                RedisConstants.TRIPLE_RATE_LIMIT_TTL,
                tripleRateLimitMaxRequests,
                "操作过于频繁，请稍后再试"
        );

        return transactionOperations.execute(txStatus -> {
            videoLookup.requirePublished(videoId);

            long likeId = ensureLike(userId, videoId);
            long favoriteId = ensureFavorite(userId, videoId);
            boolean coined = ensureCoin(txStatus, userId, videoId);

            return TripleActionVO.builder()
                    .videoId(videoId)
                    .liked(true)
                    .favorited(true)
                    .coined(coined)
                    .likeId(likeId)
                    .favoriteId(favoriteId)
                    .message(coined ? "一键三连成功" : "硬币余额不足，已完成点赞和收藏")
                    .build();
        });
    }

    private long ensureLike(long userId, long videoId) {
        return ensureToggleRecord(
                () -> videoLikeMapper.selectOne(new LambdaQueryWrapper<VideoLike>()
                        .eq(VideoLike::getUserId, userId)
                        .eq(VideoLike::getVideoId, videoId)),
                () -> videoLikeMapper.selectByUserAndVideoForShare(userId, videoId),
                id -> {
                    VideoLike like = new VideoLike();
                    like.setLikeId(id);
                    like.setUserId(userId);
                    like.setVideoId(videoId);
                    return like;
                },
                VideoLike::getLikeId,
                videoLikeMapper::insert,
                () -> videoStatsMapper.incrementLikeCount(videoId),
                "点赞"
        );
    }

    private long ensureFavorite(long userId, long videoId) {
        return ensureToggleRecord(
                () -> favoriteMapper.selectOne(new LambdaQueryWrapper<Favorite>()
                        .eq(Favorite::getUserId, userId)
                        .eq(Favorite::getVideoId, videoId)),
                () -> favoriteMapper.selectByUserAndVideoForShare(userId, videoId),
                id -> {
                    Favorite favorite = new Favorite();
                    favorite.setFavoriteId(id);
                    favorite.setUserId(userId);
                    favorite.setVideoId(videoId);
                    return favorite;
                },
                Favorite::getFavoriteId,
                favoriteMapper::insert,
                () -> videoStatsMapper.incrementFavoriteCount(videoId),
                "收藏"
        );
    }

    private <T> long ensureToggleRecord(
            Supplier<T> snapshotFinder,
            Supplier<T> currentReadFinder,
            LongFunction<T> recordFactory,
            ToLongFunction<T> idExtractor,
            ToIntFunction<T> inserter,
            IntSupplier statsIncrementer,
            String actionLabel) {
        T existing = snapshotFinder.get();
        if (existing != null) {
            return idExtractor.applyAsLong(existing);
        }

        long newId = idGenerator.nextId();
        T newRecord = recordFactory.apply(newId);
        try {
            int inserted = inserter.applyAsInt(newRecord);
            ThrowUtils.throwIf(inserted != 1, ErrorCode.SYSTEM_ERROR, "保存" + actionLabel + "记录失败");
        } catch (DuplicateKeyException ex) {
            // MySQL REPEATABLE READ 下普通 SELECT 仍见旧 ReadView，必须走当前读（FOR SHARE）读取并发已提交记录，同时避免 S 锁升级 X 锁死锁
            T raced = currentReadFinder.get();
            ThrowUtils.throwIf(raced == null, ErrorCode.SYSTEM_ERROR, "查询并发" + actionLabel + "记录失败");
            return idExtractor.applyAsLong(raced);
        }

        int updated = statsIncrementer.getAsInt();
        ThrowUtils.throwIf(updated != 1, ErrorCode.SYSTEM_ERROR, "更新视频" + actionLabel + "统计失败");
        return newId;
    }

    private boolean ensureCoin(TransactionStatus txStatus, long userId, long videoId) {
        Coin existing = coinMapper.selectOne(new LambdaQueryWrapper<Coin>()
                .eq(Coin::getUserId, userId)
                .eq(Coin::getVideoId, videoId));
        if (existing != null) {
            return true;
        }

        Coin coin = new Coin();
        coin.setCoinId(idGenerator.nextId());
        coin.setUserId(userId);
        coin.setVideoId(videoId);
        coin.setAmount(COIN_AMOUNT);

        Object savepoint = txStatus.createSavepoint();
        try {
            int inserted = coinMapper.insert(coin);
            ThrowUtils.throwIf(inserted != 1, ErrorCode.SYSTEM_ERROR, "保存投币记录失败");
        } catch (DuplicateKeyException ex) {
            txStatus.rollbackToSavepoint(savepoint);
            txStatus.releaseSavepoint(savepoint);
            return true;
        }

        int deducted = userStatsMapper.deductCoinCount(userId, COIN_AMOUNT);
        if (deducted != 1) {
            txStatus.rollbackToSavepoint(savepoint);
            txStatus.releaseSavepoint(savepoint);
            return false;
        }
        txStatus.releaseSavepoint(savepoint);

        int updated = videoStatsMapper.incrementCoinCount(videoId, COIN_AMOUNT);
        ThrowUtils.throwIf(updated != 1, ErrorCode.SYSTEM_ERROR, "更新视频投币统计失败");
        return true;
    }
}
