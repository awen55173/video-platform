package com.mos.user.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.mos.user.model.entity.Follow;
import org.apache.ibatis.annotations.Mapper;

/**
 * 用户关注关系表 Mapper
 */
@Mapper
public interface FollowMapper extends BaseMapper<Follow> {
}
