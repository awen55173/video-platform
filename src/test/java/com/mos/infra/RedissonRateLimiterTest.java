package com.mos.infra;

import com.mos.testsupport.UnitTest;
import com.mos.common.BusinessException;
import com.mos.common.ErrorCode;
import com.mos.common.TimeConstants;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.redisson.api.RScript;
import org.redisson.api.RedissonClient;
import org.redisson.client.codec.StringCodec;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Collections;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@UnitTest
class RedissonRateLimiterTest {

    @Mock
    private RedissonClient redissonClient;

    @Mock
    private RScript rScript;

    private MutableClock clock;
    private RedissonRateLimiter rateLimiter;

    @BeforeEach
    void setUp() {
        clock = new MutableClock(Instant.ofEpochSecond(120));
        rateLimiter = new RedissonRateLimiter(redissonClient, clock);
        lenient().when(redissonClient.getScript(StringCodec.INSTANCE)).thenReturn(rScript);
    }

    @Test
    void incrementAndGetEvaluatesAtomicLuaScript() {
        when(rScript.eval(
                eq(RScript.Mode.READ_WRITE),
                eq(RedissonRateLimiter.ATOMIC_INCR_WITH_EXPIRE_LUA),
                eq(RScript.ReturnType.INTEGER),
                eq(Collections.singletonList("mos:rate:like:1001:2001")),
                eq("80")))
                .thenReturn(1L);

        long count = rateLimiter.incrementAndGet("mos:rate:like:1001:2001", Duration.ofSeconds(80));

        assertEquals(1L, count);
        verify(rScript).eval(
                RScript.Mode.READ_WRITE,
                RedissonRateLimiter.ATOMIC_INCR_WITH_EXPIRE_LUA,
                RScript.ReturnType.INTEGER,
                Collections.singletonList("mos:rate:like:1001:2001"),
                "80"
        );
    }

    @Test
    void incrementInWindowCalculatesTimeBucketsAndRollsOver() {
        when(rScript.eval(
                eq(RScript.Mode.READ_WRITE),
                eq(RedissonRateLimiter.ATOMIC_INCR_WITH_EXPIRE_LUA),
                eq(RScript.ReturnType.INTEGER),
                eq(Collections.singletonList("mos:like:1001:2001:2")),
                eq("80")))
                .thenReturn(1L);

        assertEquals(1L, rateLimiter.incrementInWindow("mos:like:1001:2001", Duration.ofMinutes(1), Duration.ofSeconds(80)));

        clock.setInstant(Instant.ofEpochSecond(180));
        when(rScript.eval(
                eq(RScript.Mode.READ_WRITE),
                eq(RedissonRateLimiter.ATOMIC_INCR_WITH_EXPIRE_LUA),
                eq(RScript.ReturnType.INTEGER),
                eq(Collections.singletonList("mos:like:1001:2001:3")),
                eq("80")))
                .thenReturn(1L);

        assertEquals(1L, rateLimiter.incrementInWindow("mos:like:1001:2001", Duration.ofMinutes(1), Duration.ofSeconds(80)));
    }

    @Test
    void checkWindowLimitAllowsWithinThresholdAndRejectsWhenExceeded() {
        when(rScript.eval(
                eq(RScript.Mode.READ_WRITE),
                eq(RedissonRateLimiter.ATOMIC_INCR_WITH_EXPIRE_LUA),
                eq(RScript.ReturnType.INTEGER),
                eq(Collections.singletonList("mos:like:1001:2001:2")),
                eq("80")))
                .thenReturn(3L, 4L);

        assertDoesNotThrow(() -> rateLimiter.checkWindowLimit(
                "mos:like:1001:2001", Duration.ofMinutes(1), 3, "操作过于频繁，请稍后再试"));

        BusinessException ex = assertThrows(BusinessException.class, () -> rateLimiter.checkWindowLimit(
                "mos:like:1001:2001", Duration.ofMinutes(1), 3, "操作过于频繁，请稍后再试"));
        assertEquals(ErrorCode.TOO_MANY_REQUESTS.getCode(), ex.getCode());
        assertEquals("操作过于频繁，请稍后再试", ex.getMessage());
    }

    @Test
    void rejectsInvalidParameters() {
        assertEquals(ErrorCode.PARAMS_ERROR.getCode(),
                assertThrows(BusinessException.class,
                        () -> rateLimiter.incrementAndGet(" ", Duration.ofSeconds(10))).getCode());
        assertEquals(ErrorCode.PARAMS_ERROR.getCode(),
                assertThrows(BusinessException.class,
                        () -> rateLimiter.incrementAndGet("key", Duration.ZERO)).getCode());
        assertEquals(ErrorCode.PARAMS_ERROR.getCode(),
                assertThrows(BusinessException.class,
                        () -> rateLimiter.incrementInWindow("prefix", Duration.ofMillis(500), Duration.ofSeconds(10))).getCode());
        assertEquals(ErrorCode.PARAMS_ERROR.getCode(),
                assertThrows(BusinessException.class,
                        () -> rateLimiter.checkWindowLimit("prefix", Duration.ofSeconds(10), 0, "msg")).getCode());
    }

    private static final class MutableClock extends Clock {
        private final AtomicReference<Instant> current;

        private MutableClock(Instant initial) {
            this.current = new AtomicReference<>(initial);
        }

        void setInstant(Instant instant) {
            current.set(instant);
        }

        @Override
        public ZoneId getZone() {
            return TimeConstants.BUSINESS_ZONE;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return current.get();
        }
    }
}
