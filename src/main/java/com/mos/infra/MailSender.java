package com.mos.infra;

/**
 * 邮件发送抽象接口
 */
public interface MailSender {

    /**
     * 发送邮箱验证码
     *
     * @param email         收件人邮箱
     * @param code          6 位数字验证码
     * @param expireMinutes 有效时长（分钟）
     */
    void sendVerificationCode(String email, String code, long expireMinutes);
}
