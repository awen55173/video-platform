package com.mos.interaction.service.impl;

import com.mos.common.BusinessException;
import com.mos.common.ErrorCode;
import com.mos.common.RedisConstants;
import com.mos.common.ThrowUtils;
import com.mos.infra.IdGenerator;
import com.mos.infra.RateLimiter;
import com.mos.interaction.model.dto.VideoActionRequest;
import com.mos.interaction.model.entity.Coin;
import com.mos.interaction.repository.CoinMapper;
import com.mos.interaction.service.CoinService;
import com.mos.security.CurrentUser;
import com.mos.user.repository.UserStatsMapper;
import com.mos.video.repository.VideoStatsMapper;
import com.mos.video.service.VideoLookup;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionOperations;

/**
 * 视频投币服务实现：事务外执行 Redis 限流，事务内通过数据库唯一索引防重 + 条件原子扣减余额保证并发一致性
 */
@Service
public class CoinServiceImpl implements CoinService {

    private static final int COIN_AMOUNT = 1;

    private final CoinMapper coinMapper;
    private final UserStatsMapper userStatsMapper;
    private final VideoStatsMapper videoStatsMapper;
    private final VideoLookup videoLookup;
    private final IdGenerator idGenerator;
    private final RateLimiter rateLimiter;
    private final TransactionOperations transactionOperations;
    private final long coinRateLimitMaxRequests;

    public CoinServiceImpl(
            CoinMapper coinMapper,
            UserStatsMapper userStatsMapper,
            VideoStatsMapper videoStatsMapper,
            VideoLookup videoLookup,
            IdGenerator idGenerator,
            RateLimiter rateLimiter,
            TransactionOperations transactionOperations,
            @Value("${mos.rate-limit.coin-per-minute:10}") long coinRateLimitMaxRequests) {
        this.coinMapper = coinMapper;
        this.userStatsMapper = userStatsMapper;
        this.videoStatsMapper = videoStatsMapper;
        this.videoLookup = videoLookup;
        this.idGenerator = idGenerator;
        this.rateLimiter = rateLimiter;
        this.transactionOperations = transactionOperations;
        this.coinRateLimitMaxRequests = coinRateLimitMaxRequests;
    }

    @Override
    public boolean coinVideo(VideoActionRequest request) {
        ThrowUtils.throwIf(request == null || request.getVideoId() == null || request.getVideoId() <= 0,
                ErrorCode.PARAMS_ERROR, "视频ID不合法");
        long userId = CurrentUser.requireMatchingUser(request.getUserId());
        long videoId = request.getVideoId();

        rateLimiter.checkWindowLimit(
                RedisConstants.COIN_RATE_LIMIT_KEY_PREFIX + userId + ":" + videoId,
                RedisConstants.COIN_RATE_LIMIT_WINDOW,
                RedisConstants.COIN_RATE_LIMIT_TTL,
                coinRateLimitMaxRequests,
                "操作过于频繁，请稍后再试"
        );

        return Boolean.TRUE.equals(transactionOperations.execute(status -> {
            videoLookup.requirePublished(videoId);

            Coin record = new Coin();
            record.setCoinId(idGenerator.nextId());
            record.setUserId(userId);
            record.setVideoId(videoId);
            record.setAmount(COIN_AMOUNT);

            try {
                int inserted = coinMapper.insert(record);
                ThrowUtils.throwIf(inserted != 1, ErrorCode.SYSTEM_ERROR, "保存投币记录失败");
            } catch (DuplicateKeyException ex) {
                throw new BusinessException(ErrorCode.CONFLICT_ERROR, "已对该视频投币");
            }

            int deducted = userStatsMapper.deductCoinCount(userId, COIN_AMOUNT);
            ThrowUtils.throwIf(deducted != 1, ErrorCode.OPERATION_ERROR, "硬币余额不足");

            int updated = videoStatsMapper.incrementCoinCount(videoId, COIN_AMOUNT);
            ThrowUtils.throwIf(updated != 1, ErrorCode.SYSTEM_ERROR, "更新视频投币统计失败");
            return true;
        }));
    }
}
