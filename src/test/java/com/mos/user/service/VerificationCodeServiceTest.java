package com.mos.user.service;

import com.mos.testsupport.UnitTest;
import com.mos.common.BusinessException;
import com.mos.common.ErrorCode;
import com.mos.common.RedisConstants;
import com.mos.common.TimeConstants;
import com.mos.infra.MailSender;
import com.mos.infra.RateLimiter;
import com.mos.user.service.impl.VerificationCodeServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@UnitTest
class VerificationCodeServiceTest {

    @Mock
    private StringRedisTemplate redisTemplate;

    @Mock
    private ValueOperations<String, String> valueOperations;

    @Mock
    private MailSender mailSender;

    @Mock
    private RateLimiter rateLimiter;

    private AtomicReference<Instant> currentInstant;
    private Clock clock;
    private VerificationCodeService verificationCodeService;
    private Map<String, String> store;

    @BeforeEach
    void setUp() {
        store = new HashMap<>();
        currentInstant = new AtomicReference<>(Instant.parse("2026-12-01T12:00:00Z"));
        clock = new Clock() {
            @Override
            public ZoneId getZone() {
                return TimeConstants.BUSINESS_ZONE;
            }

            @Override
            public Clock withZone(ZoneId zone) {
                return Clock.fixed(currentInstant.get(), zone);
            }

            @Override
            public Instant instant() {
                return currentInstant.get();
            }
        };
        verificationCodeService = new VerificationCodeServiceImpl(redisTemplate, mailSender, rateLimiter, clock);
        lenient().when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        lenient().when(valueOperations.setIfAbsent(anyString(), anyString(), any(Duration.class)))
                .thenAnswer(inv -> {
                    String key = inv.getArgument(0);
                    String val = inv.getArgument(1);
                    if (store.containsKey(key)) {
                        return false;
                    }
                    store.put(key, val);
                    return true;
                });
        lenient().when(rateLimiter.incrementAndGet(anyString(), any(Duration.class)))
                .thenAnswer(inv -> {
                    String key = inv.getArgument(0);
                    long next = Long.parseLong(store.getOrDefault(key, "0")) + 1L;
                    store.put(key, String.valueOf(next));
                    return next;
                });
        lenient().doAnswer(inv -> {
            store.put(inv.getArgument(0), inv.getArgument(1));
            return null;
        }).when(valueOperations).set(anyString(), anyString(), any(Duration.class));
        lenient().when(valueOperations.get(anyString()))
                .thenAnswer(inv -> store.get(inv.<String>getArgument(0)));
        lenient().when(redisTemplate.delete(anyString()))
                .thenAnswer(inv -> store.remove(inv.<String>getArgument(0)) != null);
    }

    @Test
    void shouldSendAndConsumeCodeOnce() {
        verificationCodeService.sendCode("Test@Mos.Local");

        ArgumentCaptor<String> codeCaptor = ArgumentCaptor.forClass(String.class);
        verify(mailSender).sendVerificationCode(anyString(), codeCaptor.capture(), any(Long.class));
        String code = codeCaptor.getValue();
        assertTrue(code.matches("\\d{6}"));

        verificationCodeService.verifyAndConsume("test@mos.local", code);
        assertThrows(BusinessException.class,
                () -> verificationCodeService.verifyAndConsume("test@mos.local", code));
    }

    @Test
    void shouldRejectRepeatSendWithinCooldown() {
        verificationCodeService.sendCode("user@mos.local");
        BusinessException ex = assertThrows(
                BusinessException.class,
                () -> verificationCodeService.sendCode("user@mos.local")
        );
        assertEquals(ErrorCode.TOO_MANY_REQUESTS.getCode(), ex.getCode());
    }

    @Test
    void shouldRejectWhenDailyLimitExceeded() {
        when(valueOperations.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenReturn(true);
        when(rateLimiter.incrementAndGet(anyString(), any(Duration.class))).thenReturn(21L);

        BusinessException ex = assertThrows(
                BusinessException.class,
                () -> verificationCodeService.sendCode("limit@mos.local")
        );
        assertEquals(ErrorCode.TOO_MANY_REQUESTS.getCode(), ex.getCode());
    }

    @Test
    void shouldInvalidateCodeAfterFiveFailedAttempts() {
        verificationCodeService.sendCode("brute@mos.local");
        String codeKey = RedisConstants.VERIFY_CODE_KEY_PREFIX + "brute@mos.local";
        String realCode = store.get(codeKey);
        String wrongCode = "000000".equals(realCode) ? "111111" : "000000";

        for (int i = 1; i <= 4; i++) {
            BusinessException ex = assertThrows(
                    BusinessException.class,
                    () -> verificationCodeService.verifyAndConsume("brute@mos.local", wrongCode)
            );
            assertEquals("验证码错误", ex.getMessage());
        }

        BusinessException fifth = assertThrows(
                BusinessException.class,
                () -> verificationCodeService.verifyAndConsume("brute@mos.local", wrongCode)
        );
        assertEquals("验证码错误次数过多，请重新获取", fifth.getMessage());
        assertThrows(BusinessException.class,
                () -> verificationCodeService.verifyAndConsume("brute@mos.local", realCode));
    }

    @Test
    void shouldRejectConcurrentReplayWhenCodeAlreadyConsumedBetweenGetAndDelete() {
        String codeKey = RedisConstants.VERIFY_CODE_KEY_PREFIX + "race@mos.local";
        when(valueOperations.get(codeKey)).thenReturn("123456");
        when(redisTemplate.delete(codeKey)).thenReturn(false);

        BusinessException ex = assertThrows(
                BusinessException.class,
                () -> verificationCodeService.verifyAndConsume("race@mos.local", "123456")
        );
        assertEquals(ErrorCode.PARAMS_ERROR.getCode(), ex.getCode());
        assertEquals("验证码已过期或已使用", ex.getMessage());
    }

    @Test
    void shouldRollOverDailyQuotaAtShanghaiMidnight() {
        currentInstant.set(Instant.parse("2026-12-01T15:59:59Z"));
        verificationCodeService.sendCode("tz@mos.local");
        verify(rateLimiter).incrementAndGet(
                eq(RedisConstants.VERIFY_CODE_DAILY_KEY_PREFIX + "20261201:tz@mos.local"),
                eq(RedisConstants.VERIFY_CODE_DAILY_TTL)
        );

        store.remove(RedisConstants.VERIFY_CODE_COOLDOWN_KEY_PREFIX + "tz@mos.local");
        currentInstant.set(Instant.parse("2026-12-01T16:00:00Z"));
        verificationCodeService.sendCode("tz@mos.local");
        verify(rateLimiter).incrementAndGet(
                eq(RedisConstants.VERIFY_CODE_DAILY_KEY_PREFIX + "20261202:tz@mos.local"),
                eq(RedisConstants.VERIFY_CODE_DAILY_TTL)
        );
    }
}
