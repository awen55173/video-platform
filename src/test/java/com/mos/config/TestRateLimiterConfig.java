package com.mos.config;

import com.mos.common.ErrorCode;
import com.mos.common.ThrowUtils;
import com.mos.infra.RateLimiter;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 测试环境内存限流器替代 Bean（test profile 关闭 Redisson 时使用）
 */
@Configuration
@Profile("test")
public class TestRateLimiterConfig {

    @Bean
    @ConditionalOnProperty(prefix = "mos.redisson", name = "enabled", havingValue = "false")
    public RateLimiter inMemoryRateLimiter(Clock clock) {
        return new RateLimiter() {
            private final ConcurrentHashMap<String, AtomicLong> counters = new ConcurrentHashMap<>();

            @Override
            public long incrementAndGet(String key, Duration ttl) {
                ThrowUtils.throwIf(key == null || key.isBlank(), ErrorCode.PARAMS_ERROR, "限流键不能为空");
                ThrowUtils.throwIf(ttl == null || ttl.toSeconds() < 1, ErrorCode.PARAMS_ERROR, "限流过期时间必须至少为 1 秒");
                return counters.computeIfAbsent(key, ignored -> new AtomicLong(0)).incrementAndGet();
            }

            @Override
            public long incrementInWindow(String keyPrefix, Duration window, Duration ttl) {
                ThrowUtils.throwIf(keyPrefix == null || keyPrefix.isBlank(), ErrorCode.PARAMS_ERROR, "限流键前缀不能为空");
                ThrowUtils.throwIf(window == null || window.toSeconds() < 1, ErrorCode.PARAMS_ERROR, "限流窗口大小必须至少为 1 秒");
                long windowIndex = clock.instant().getEpochSecond() / window.toSeconds();
                return incrementAndGet(keyPrefix + ":" + windowIndex, ttl);
            }

            @Override
            public void checkWindowLimit(String keyPrefix, Duration window, Duration ttl, long maxRequests, String message) {
                ThrowUtils.throwIf(maxRequests < 1, ErrorCode.PARAMS_ERROR, "限流阈值必须大于等于 1");
                long count = incrementInWindow(keyPrefix, window, ttl);
                ThrowUtils.throwIf(count > maxRequests, ErrorCode.TOO_MANY_REQUESTS,
                        (message == null || message.isBlank()) ? ErrorCode.TOO_MANY_REQUESTS.getMessage() : message);
            }
        };
    }
}
