package com.mos.user.service;

import com.mos.user.model.entity.User;
import com.mos.user.model.entity.UserStats;

/**
 * 用户持久化事务边界接口
 */
public interface UserPersistenceService {

    UserStats createUserWithStats(User user);
}
