package com.mos.user.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.mos.user.model.entity.User;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * 用户表 Mapper
 */
@Mapper
public interface UserMapper extends BaseMapper<User> {

    /**
     * 对未删除的用户行加排他锁（用于上传会话创建等用户级串行化控制，需在事务内调用）
     */
    @Select("""
            SELECT user_id
            FROM `user`
            WHERE user_id = #{userId} AND is_delete = 0
            FOR UPDATE
            """)
    Long selectIdForUpdate(@Param("userId") Long userId);
}
