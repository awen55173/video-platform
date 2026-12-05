package com.mos.user.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.mos.user.model.entity.UserStats;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDate;

/**
 * 用户统计表 Mapper
 */
@Mapper
public interface UserStatsMapper extends BaseMapper<UserStats> {

    /**
     * 条件原子扣减用户硬币余额（余额充足才扣减）
     */
    @Update("UPDATE user_stats SET coin_count = coin_count - #{amount} WHERE user_id = #{userId} AND coin_count >= #{amount} AND is_delete = 0")
    int deductCoinCount(@Param("userId") Long userId, @Param("amount") int amount);

    /**
     * 原子增加用户硬币余额
     */
    @Update("UPDATE user_stats SET coin_count = coin_count + #{amount} WHERE user_id = #{userId} AND is_delete = 0")
    int incrementCoinCount(@Param("userId") Long userId, @Param("amount") int amount);

    /**
     * 原子递增用户关注数
     */
    @Update("UPDATE user_stats SET following = following + 1 WHERE user_id = #{userId} AND is_delete = 0")
    int incrementFollowingCount(@Param("userId") Long userId);

    /**
     * 原子递减用户关注数（防止减为负数）
     */
    @Update("UPDATE user_stats SET following = following - 1 WHERE user_id = #{userId} AND following > 0 AND is_delete = 0")
    int decrementFollowingCount(@Param("userId") Long userId);

    /**
     * 原子递增用户粉丝数
     */
    @Update("UPDATE user_stats SET followers = followers + 1 WHERE user_id = #{userId} AND is_delete = 0")
    int incrementFollowersCount(@Param("userId") Long userId);

    /**
     * 原子递减用户粉丝数（防止减为负数）
     */
    @Update("UPDATE user_stats SET followers = followers - 1 WHERE user_id = #{userId} AND followers > 0 AND is_delete = 0")
    int decrementFollowersCount(@Param("userId") Long userId);

    /**
     * 原子递减用户作品数（防止减为负数，要求原计数 > 0）
     */
    @Update("UPDATE user_stats SET video_count = video_count - 1 WHERE user_id = #{userId} AND video_count > 0 AND is_delete = 0")
    int decrementVideoCount(@Param("userId") Long userId);

    /**
     * 条件原子发放每日在线奖励（仅当日首次领取生效，并发安全且无需锁）
     */
    @Update("""
            UPDATE user_stats
            SET coin_count = coin_count + 1,
                last_online_reward_date = #{today},
                update_time = CURRENT_TIMESTAMP(3)
            WHERE user_id = #{userId}
              AND is_delete = 0
              AND (last_online_reward_date IS NULL OR last_online_reward_date < #{today})
            """)
    int claimDailyOnlineReward(@Param("userId") Long userId, @Param("today") LocalDate today);
}
