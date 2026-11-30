package com.mos.user.service;

/**
 * 邮箱验证码生成、限频与一次性校验服务接口
 */
public interface VerificationCodeService {

    void sendCode(String rawEmail);

    void verifyAndConsume(String rawEmail, String rawCode);
}
