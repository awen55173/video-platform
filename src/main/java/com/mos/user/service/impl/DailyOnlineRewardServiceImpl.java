package com.mos.user.service.impl;

import com.mos.common.ErrorCode;
import com.mos.common.ThrowUtils;
import com.mos.common.TimeConstants;
import com.mos.security.CurrentUser;
import com.mos.user.model.entity.UserStats;
import com.mos.user.model.vo.DailyOnlineRewardVO;
import com.mos.user.repository.UserStatsMapper;
import com.mos.user.service.DailyOnlineRewardService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;

/**
 * 每日在线奖励服务实现（基于条件 UPDATE 的单语句并发安全控制，按 Asia/Shanghai 判定当天）
 */
@Service
public class DailyOnlineRewardServiceImpl implements DailyOnlineRewardService {

    private static final int DAILY_REWARD_COINS = 1;

    private final UserStatsMapper userStatsMapper;
    private final Clock clock;

    public DailyOnlineRewardServiceImpl(UserStatsMapper userStatsMapper, Clock clock) {
        this.userStatsMapper = userStatsMapper;
        this.clock = clock;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public DailyOnlineRewardVO claimDailyReward() {
        long userId = CurrentUser.requireUserId();
        LocalDate today = LocalDate.now(clock.withZone(TimeConstants.BUSINESS_ZONE));

        int updated = userStatsMapper.claimDailyOnlineReward(userId, today);
        UserStats stats = userStatsMapper.selectById(userId);
        ThrowUtils.throwIf(stats == null, ErrorCode.NOT_FOUND_ERROR, "用户统计信息不存在");

        boolean awarded = updated == 1;
        long totalCoins = stats.getCoinCount() != null ? stats.getCoinCount() : 0L;
        return DailyOnlineRewardVO.builder()
                .awarded(awarded)
                .rewardCoins(awarded ? DAILY_REWARD_COINS : 0)
                .rewardDate(today)
                .coinCount(totalCoins)
                .build();
    }
}
