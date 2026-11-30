package com.mos.user.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.mos.user.model.entity.UserStats;
import org.apache.ibatis.annotations.Mapper;

/**
 * 用户统计表 Mapper
 */
@Mapper
public interface UserStatsMapper extends BaseMapper<UserStats> {
}
