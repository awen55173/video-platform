package com.mos.user.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.mos.user.model.entity.User;
import org.apache.ibatis.annotations.Mapper;

/**
 * 用户表 Mapper
 */
@Mapper
public interface UserMapper extends BaseMapper<User> {
}
