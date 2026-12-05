package com.mos.user.service;

import com.mos.user.model.vo.DailyOnlineRewardVO;

/**
 * 每日在线奖励服务接口
 */
public interface DailyOnlineRewardService {

    /**
     * 为当前登录用户领取当日在线硬币奖励（按业务时区每日最多 1 次）
     */
    DailyOnlineRewardVO claimDailyReward();
}
