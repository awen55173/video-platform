package com.mos.user.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.mos.common.BusinessException;
import com.mos.common.ErrorCode;
import com.mos.common.PageResult;
import com.mos.common.RedisConstants;
import com.mos.common.ThrowUtils;
import com.mos.infra.IdGenerator;
import com.mos.infra.RateLimiter;
import com.mos.security.CurrentUser;
import com.mos.user.model.dto.FollowRequest;
import com.mos.user.model.entity.Follow;
import com.mos.user.model.entity.User;
import com.mos.user.model.entity.UserStats;
import com.mos.user.model.vo.UserProfileVO;
import com.mos.user.repository.FollowMapper;
import com.mos.user.repository.UserMapper;
import com.mos.user.repository.UserStatsMapper;
import com.mos.user.service.FollowService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionOperations;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 用户关注服务实现：事务外限流 + 唯一索引防重 + 按 user_id 升序更新双方统计防止互关死锁 + 批量查询避免 N+1
 */
@Service
public class FollowServiceImpl implements FollowService {

    public static final int DEFAULT_PAGE_CURRENT = 1;
    public static final int DEFAULT_PAGE_SIZE = 20;
    public static final int MAX_PAGE_SIZE = 50;

    private final FollowMapper followMapper;
    private final UserMapper userMapper;
    private final UserStatsMapper userStatsMapper;
    private final IdGenerator idGenerator;
    private final RateLimiter rateLimiter;
    private final TransactionOperations transactionOperations;
    private final long followRateLimitMaxRequests;

    public FollowServiceImpl(
            FollowMapper followMapper,
            UserMapper userMapper,
            UserStatsMapper userStatsMapper,
            IdGenerator idGenerator,
            RateLimiter rateLimiter,
            TransactionOperations transactionOperations,
            @Value("${mos.rate-limit.follow-per-minute:10}") long followRateLimitMaxRequests) {
        this.followMapper = followMapper;
        this.userMapper = userMapper;
        this.userStatsMapper = userStatsMapper;
        this.idGenerator = idGenerator;
        this.rateLimiter = rateLimiter;
        this.transactionOperations = transactionOperations;
        this.followRateLimitMaxRequests = followRateLimitMaxRequests;
    }

    @Override
    public boolean follow(FollowRequest request) {
        ThrowUtils.throwIf(request == null || request.getFolloweeId() == null || request.getFolloweeId() <= 0,
                ErrorCode.PARAMS_ERROR, "目标用户ID不合法");
        long followerId = CurrentUser.requireMatchingUser(request.getFollowerId());
        long followeeId = request.getFolloweeId();
        ThrowUtils.throwIf(followerId == followeeId, ErrorCode.PARAMS_ERROR, "不能关注自己");

        checkFollowRateLimit(followerId, followeeId);

        return Boolean.TRUE.equals(transactionOperations.execute(status -> {
            User target = userMapper.selectById(followeeId);
            ThrowUtils.throwIf(target == null, ErrorCode.NOT_FOUND_ERROR, "目标用户不存在");

            Follow record = new Follow();
            record.setFollowId(idGenerator.nextId());
            record.setFollowerId(followerId);
            record.setFolloweeId(followeeId);
            try {
                int inserted = followMapper.insert(record);
                ThrowUtils.throwIf(inserted != 1, ErrorCode.SYSTEM_ERROR, "保存关注关系失败");
            } catch (DuplicateKeyException ex) {
                throw new BusinessException(ErrorCode.CONFLICT_ERROR, "已关注该用户");
            }

            updateFollowStatsOrdered(followerId, followeeId, true);
            return true;
        }));
    }

    @Override
    public boolean cancelFollow(FollowRequest request) {
        ThrowUtils.throwIf(request == null || request.getFolloweeId() == null || request.getFolloweeId() <= 0,
                ErrorCode.PARAMS_ERROR, "目标用户ID不合法");
        long followerId = CurrentUser.requireMatchingUser(request.getFollowerId());
        long followeeId = request.getFolloweeId();
        ThrowUtils.throwIf(followerId == followeeId, ErrorCode.PARAMS_ERROR, "不能对自己执行取消关注");

        checkFollowRateLimit(followerId, followeeId);

        return Boolean.TRUE.equals(transactionOperations.execute(status -> {
            int deleted = followMapper.delete(
                    new LambdaQueryWrapper<Follow>()
                            .eq(Follow::getFollowerId, followerId)
                            .eq(Follow::getFolloweeId, followeeId));
            ThrowUtils.throwIf(deleted != 1, ErrorCode.NOT_FOUND_ERROR, "尚未关注该用户");

            updateFollowStatsOrdered(followerId, followeeId, false);
            return true;
        }));
    }

    @Override
    public PageResult<UserProfileVO> listFocus(Long userId, Integer current, Integer pageSize) {
        return queryFollowUsers(userId, current, pageSize, true);
    }

    @Override
    public PageResult<UserProfileVO> listFans(Long userId, Integer current, Integer pageSize) {
        return queryFollowUsers(userId, current, pageSize, false);
    }

    private PageResult<UserProfileVO> queryFollowUsers(
            Long userId, Integer rawCurrent, Integer rawPageSize, boolean queryFocus) {
        ThrowUtils.throwIf(userId == null || userId <= 0, ErrorCode.PARAMS_ERROR, "用户ID不合法");
        int current = rawCurrent == null ? DEFAULT_PAGE_CURRENT : rawCurrent;
        int pageSize = rawPageSize == null ? DEFAULT_PAGE_SIZE : rawPageSize;
        ThrowUtils.throwIf(current < 1, ErrorCode.PARAMS_ERROR, "页码必须大于等于 1");
        ThrowUtils.throwIf(pageSize < 1 || pageSize > MAX_PAGE_SIZE,
                ErrorCode.PARAMS_ERROR, "每页条数必须在 1 到 " + MAX_PAGE_SIZE + " 之间");

        LambdaQueryWrapper<Follow> wrapper = new LambdaQueryWrapper<Follow>()
                .orderByDesc(Follow::getCreateTime)
                .orderByDesc(Follow::getFollowId);
        if (queryFocus) {
            wrapper.eq(Follow::getFollowerId, userId);
        } else {
            wrapper.eq(Follow::getFolloweeId, userId);
        }

        Page<Follow> followPage = followMapper.selectPage(new Page<>(current, pageSize), wrapper);
        List<Follow> rows = followPage.getRecords();
        if (rows == null || rows.isEmpty()) {
            return PageResult.<UserProfileVO>builder()
                    .current(current)
                    .pageSize(pageSize)
                    .total(followPage.getTotal())
                    .records(List.of())
                    .build();
        }

        List<Long> targetUserIds = rows.stream()
                .map(row -> queryFocus ? row.getFolloweeId() : row.getFollowerId())
                .filter(Objects::nonNull)
                .distinct()
                .toList();

        Map<Long, User> userMap = targetUserIds.isEmpty()
                ? Collections.emptyMap()
                : userMapper.selectByIds(targetUserIds).stream()
                        .collect(Collectors.toMap(User::getUserId, Function.identity(), (a, b) -> a));
        Map<Long, UserStats> statsMap = targetUserIds.isEmpty()
                ? Collections.emptyMap()
                : userStatsMapper.selectByIds(targetUserIds).stream()
                        .collect(Collectors.toMap(UserStats::getUserId, Function.identity(), (a, b) -> a));

        List<UserProfileVO> profiles = rows.stream()
                .map(row -> queryFocus ? row.getFolloweeId() : row.getFollowerId())
                .map(userMap::get)
                .filter(Objects::nonNull)
                .map(user -> UserProfileVO.from(user, statsMap.get(user.getUserId())))
                .toList();

        return PageResult.<UserProfileVO>builder()
                .current(current)
                .pageSize(pageSize)
                .total(followPage.getTotal())
                .records(profiles)
                .build();
    }

    /**
     * 按 user_id 升序加锁/更新双方统计，避免双向互关并发导致死锁
     */
    private void updateFollowStatsOrdered(long followerId, long followeeId, boolean increment) {
        if (followerId < followeeId) {
            updateFollowing(followerId, increment);
            updateFollowers(followeeId, increment);
        } else {
            updateFollowers(followeeId, increment);
            updateFollowing(followerId, increment);
        }
    }

    private void updateFollowing(long userId, boolean increment) {
        int updated = increment
                ? userStatsMapper.incrementFollowingCount(userId)
                : userStatsMapper.decrementFollowingCount(userId);
        ThrowUtils.throwIf(updated != 1, ErrorCode.SYSTEM_ERROR, "更新关注统计失败");
    }

    private void updateFollowers(long userId, boolean increment) {
        int updated = increment
                ? userStatsMapper.incrementFollowersCount(userId)
                : userStatsMapper.decrementFollowersCount(userId);
        ThrowUtils.throwIf(updated != 1, ErrorCode.SYSTEM_ERROR, "更新粉丝统计失败");
    }

    private void checkFollowRateLimit(long followerId, long followeeId) {
        rateLimiter.checkWindowLimit(
                RedisConstants.FOLLOW_RATE_LIMIT_KEY_PREFIX + followerId + ":" + followeeId,
                RedisConstants.FOLLOW_RATE_LIMIT_WINDOW,
                RedisConstants.FOLLOW_RATE_LIMIT_TTL,
                followRateLimitMaxRequests,
                "操作过于频繁，请稍后再试"
        );
    }
}
