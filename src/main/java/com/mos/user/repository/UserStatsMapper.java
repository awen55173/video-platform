package com.mos.user.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.mos.user.model.entity.UserStats;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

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
}
