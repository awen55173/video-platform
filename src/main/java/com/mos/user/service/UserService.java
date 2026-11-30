package com.mos.user.service;

import com.mos.user.model.dto.LoginCodeRequest;
import com.mos.user.model.dto.LoginPasswordRequest;
import com.mos.user.model.dto.RegisterRequest;
import com.mos.user.model.dto.UpdateUserRequest;
import com.mos.user.model.vo.AuthVO;
import com.mos.user.model.vo.UserProfileVO;

/**
 * 用户注册、认证与资料服务接口
 */
public interface UserService {

    AuthVO register(RegisterRequest req);

    AuthVO loginByPassword(LoginPasswordRequest req);

    AuthVO loginByCode(LoginCodeRequest req);

    void logout();

    UserProfileVO getPublicProfile(Long userId);

    UserProfileVO updateProfile(UpdateUserRequest req);
}
