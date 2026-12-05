package com.mos.user.model.vo;

import lombok.Builder;
import lombok.Data;

import java.time.LocalDate;

/**
 * 每日在线奖励领取响应
 */
@Data
@Builder
public class DailyOnlineRewardVO {

    private boolean awarded;
    private int rewardCoins;
    private LocalDate rewardDate;
    private long coinCount;
}
