package com.mos.user.service;

import com.mos.common.PageResult;
import com.mos.user.model.dto.FollowRequest;
import com.mos.user.model.vo.UserProfileVO;

/**
 * 用户关注服务接口
 */
public interface FollowService {

    /**
     * 关注指定用户
     */
    boolean follow(FollowRequest request);

    /**
     * 取消关注指定用户
     */
    boolean cancelFollow(FollowRequest request);

    /**
     * 分页查询用户的关注列表
     */
    PageResult<UserProfileVO> listFocus(Long userId, Integer current, Integer pageSize);

    /**
     * 分页查询用户的粉丝列表
     */
    PageResult<UserProfileVO> listFans(Long userId, Integer current, Integer pageSize);
}
