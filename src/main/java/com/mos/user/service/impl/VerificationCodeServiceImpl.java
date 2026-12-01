package com.mos.user.service.impl;

import com.mos.common.BusinessException;
import com.mos.common.ErrorCode;
import com.mos.common.ThrowUtils;
import com.mos.common.TimeConstants;
import com.mos.infra.MailSender;
import com.mos.infra.RateLimiter;
import com.mos.user.service.VerificationCodeService;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/**
 * 邮箱验证码生成、限频与一次性校验服务实现
 */
@Service
public class VerificationCodeServiceImpl implements VerificationCodeService {

    public static final String CODE_KEY_PREFIX = "mos:code:";
    public static final String COOLDOWN_KEY_PREFIX = "mos:code:cooldown:";
    public static final String DAILY_KEY_PREFIX = "mos:code:daily:";
    public static final String FAIL_KEY_PREFIX = "mos:code:fail:";

    private static final Duration CODE_TTL = Duration.ofMinutes(5);
    private static final Duration COOLDOWN_TTL = Duration.ofSeconds(60);
    private static final Duration DAILY_TTL = Duration.ofDays(1);
    private static final int DAILY_SEND_LIMIT = 20;
    private static final int MAX_VERIFY_FAILURES = 5;
    private static final DateTimeFormatter DAY_FORMATTER = DateTimeFormatter.BASIC_ISO_DATE;

    private final SecureRandom secureRandom = new SecureRandom();
    private final StringRedisTemplate redisTemplate;
    private final MailSender mailSender;
    private final RateLimiter rateLimiter;
    private final Clock clock;

    public VerificationCodeServiceImpl(
            StringRedisTemplate redisTemplate,
            MailSender mailSender,
            RateLimiter rateLimiter,
            Clock clock) {
        this.redisTemplate = redisTemplate;
        this.mailSender = mailSender;
        this.rateLimiter = rateLimiter;
        this.clock = clock;
    }

    @Override
    public void sendCode(String rawEmail) {
        String email = normalizeEmail(rawEmail);
        String cooldownKey = COOLDOWN_KEY_PREFIX + email;
        Boolean acquired = redisTemplate.opsForValue().setIfAbsent(cooldownKey, "1", COOLDOWN_TTL);
        ThrowUtils.throwIf(!Boolean.TRUE.equals(acquired), ErrorCode.TOO_MANY_REQUESTS, "请求过于频繁，请 60 秒后再试");

        String dailyKey = DAILY_KEY_PREFIX + LocalDate.now(clock.withZone(TimeConstants.BUSINESS_ZONE)).format(DAY_FORMATTER)
                + ":" + email;
        long dailyCount = rateLimiter.incrementAndGet(dailyKey, DAILY_TTL);
        ThrowUtils.throwIf(dailyCount > DAILY_SEND_LIMIT,
                ErrorCode.TOO_MANY_REQUESTS, "今日发送验证码次数已达上限");

        String code = String.format("%06d", secureRandom.nextInt(1_000_000));
        redisTemplate.opsForValue().set(CODE_KEY_PREFIX + email, code, CODE_TTL);
        redisTemplate.delete(FAIL_KEY_PREFIX + email);
        mailSender.sendVerificationCode(email, code, CODE_TTL.toMinutes());
    }

    @Override
    public void verifyAndConsume(String rawEmail, String rawCode) {
        String email = normalizeEmail(rawEmail);
        String code = rawCode == null ? "" : rawCode.trim();
        ThrowUtils.throwIf(code.isEmpty(), ErrorCode.PARAMS_ERROR, "验证码不能为空");

        String codeKey = CODE_KEY_PREFIX + email;
        String failKey = FAIL_KEY_PREFIX + email;
        String expected = redisTemplate.opsForValue().get(codeKey);
        ThrowUtils.throwIf(expected == null, ErrorCode.PARAMS_ERROR, "验证码已过期或不存在");

        boolean matched = MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8),
                code.getBytes(StandardCharsets.UTF_8)
        );
        if (matched) {
            Boolean consumed = redisTemplate.delete(codeKey);
            ThrowUtils.throwIf(!Boolean.TRUE.equals(consumed), ErrorCode.PARAMS_ERROR, "验证码已过期或已使用");
            redisTemplate.delete(failKey);
            return;
        }

        long fails = rateLimiter.incrementAndGet(failKey, CODE_TTL);
        if (fails >= MAX_VERIFY_FAILURES) {
            redisTemplate.delete(codeKey);
            redisTemplate.delete(failKey);
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "验证码错误次数过多，请重新获取");
        }
        throw new BusinessException(ErrorCode.PARAMS_ERROR, "验证码错误");
    }

    private String normalizeEmail(String rawEmail) {
        ThrowUtils.throwIf(rawEmail == null || rawEmail.isBlank(), ErrorCode.PARAMS_ERROR, "邮箱不能为空");
        return rawEmail.trim().toLowerCase(Locale.ROOT);
    }
}
