package com.mos.infra;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 本地开发默认邮件发送实现：直接通过日志打印验证码，方便本地调试
 */
@Slf4j
@Component
public class ConsoleMailSender implements MailSender {

    @Override
    public void sendVerificationCode(String email, String code, long expireMinutes) {
        log.info("[LOCAL MAIL] to={}, verificationCode={}, expiresIn={}min", email, code, expireMinutes);
    }
}
