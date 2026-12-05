package com.mos.user.controller;

import com.mos.common.BaseResponse;
import com.mos.common.ResultUtils;
import com.mos.user.model.vo.DailyOnlineRewardVO;
import com.mos.user.service.DailyOnlineRewardService;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 每日在线奖励控制器
 */
@RestController
@RequestMapping("/reward")
public class RewardController {

    private final DailyOnlineRewardService dailyOnlineRewardService;

    public RewardController(DailyOnlineRewardService dailyOnlineRewardService) {
        this.dailyOnlineRewardService = dailyOnlineRewardService;
    }

    /**
     * 领取当日在线奖励硬币
     */
    @PostMapping("/online")
    public BaseResponse<DailyOnlineRewardVO> claimDailyOnlineReward() {
        return ResultUtils.success(dailyOnlineRewardService.claimDailyReward());
    }
}
