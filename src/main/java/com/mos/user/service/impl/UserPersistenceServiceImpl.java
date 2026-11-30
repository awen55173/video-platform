package com.mos.user.service.impl;

import com.mos.common.BusinessException;
import com.mos.common.ErrorCode;
import com.mos.user.model.entity.User;
import com.mos.user.model.entity.UserStats;
import com.mos.user.repository.UserMapper;
import com.mos.user.repository.UserStatsMapper;
import com.mos.user.service.UserPersistenceService;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 用户持久化事务边界实现（仅负责数据库写入，不持有连接做外部 Redis/MQ I/O）
 */
@Service
public class UserPersistenceServiceImpl implements UserPersistenceService {

    private final UserMapper userMapper;
    private final UserStatsMapper userStatsMapper;

    public UserPersistenceServiceImpl(UserMapper userMapper, UserStatsMapper userStatsMapper) {
        this.userMapper = userMapper;
        this.userStatsMapper = userStatsMapper;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public UserStats createUserWithStats(User user) {
        try {
            userMapper.insert(user);
        } catch (DuplicateKeyException e) {
            throw new BusinessException(ErrorCode.CONFLICT_ERROR, "该邮箱已注册");
        }
        UserStats stats = new UserStats();
        stats.setUserId(user.getUserId());
        stats.setFollowers(0L);
        stats.setFollowing(0L);
        stats.setVideoCount(0L);
        stats.setCoinCount(0L);
        stats.setIsDelete(0);
        userStatsMapper.insert(stats);
        return stats;
    }
}
