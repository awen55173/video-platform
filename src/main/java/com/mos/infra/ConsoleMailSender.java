package com.mos.infra;

import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * 本地与测试环境默认邮件发送实现：直接通过日志打印验证码，避免生产环境缺失邮件配置时静默泄露验证码
 */
@Slf4j
@Component
@Profile({"local", "test"})
public class ConsoleMailSender implements MailSender {

    @Override
    public void sendVerificationCode(String email, String code, long expireMinutes) {
        log.info("[LOCAL MAIL] to={}, verificationCode={}, expiresIn={}min", email, code, expireMinutes);
    }
}
