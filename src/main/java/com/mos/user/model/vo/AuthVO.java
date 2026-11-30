package com.mos.user.model.vo;

import lombok.AllArgsConstructor;
import lombok.Data;

/**
 * 登录/注册成功认证响应
 */
@Data
@AllArgsConstructor
public class AuthVO {

    private String token;
    private UserProfileVO user;
}
