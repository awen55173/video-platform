package com.mos.infra;

import com.mos.common.ErrorCode;
import com.mos.common.ThrowUtils;
import org.redisson.api.RScript;
import org.redisson.api.RedissonClient;
import org.redisson.client.codec.StringCodec;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.util.Collections;

/**
 * 基于 Redisson RScript Lua 的原子计数与时间窗口限流器
 */
@Component
@ConditionalOnProperty(prefix = "mos.redisson", name = "enabled", havingValue = "true", matchIfMissing = true)
public class RedissonRateLimiter implements RateLimiter {

    public static final String ATOMIC_INCR_WITH_EXPIRE_LUA = """
            local current = redis.call('INCR', KEYS[1])
            if current == 1 or redis.call('TTL', KEYS[1]) < 0 then
                redis.call('EXPIRE', KEYS[1], tonumber(ARGV[1]))
            end
            return current
            """;

    private final RedissonClient redissonClient;
    private final Clock clock;

    public RedissonRateLimiter(RedissonClient redissonClient, Clock clock) {
        this.redissonClient = redissonClient;
        this.clock = clock;
    }

    @Override
    public long incrementAndGet(String key, Duration ttl) {
        ThrowUtils.throwIf(key == null || key.isBlank(), ErrorCode.PARAMS_ERROR, "限流键不能为空");
        long ttlSeconds = requireValidSeconds(ttl, "限流过期时间必须至少为 1 秒");
        RScript script = redissonClient.getScript(StringCodec.INSTANCE);
        Long count = script.eval(
                RScript.Mode.READ_WRITE,
                ATOMIC_INCR_WITH_EXPIRE_LUA,
                RScript.ReturnType.INTEGER,
                Collections.singletonList(key),
                String.valueOf(ttlSeconds)
        );
        ThrowUtils.throwIf(count == null, ErrorCode.SYSTEM_ERROR, "限流计数器执行失败");
        return count;
    }

    @Override
    public long incrementInWindow(String keyPrefix, Duration window, Duration ttl) {
        ThrowUtils.throwIf(keyPrefix == null || keyPrefix.isBlank(), ErrorCode.PARAMS_ERROR, "限流键前缀不能为空");
        long windowSeconds = requireValidSeconds(window, "限流窗口大小必须至少为 1 秒");
        requireValidSeconds(ttl, "限流过期时间必须至少为 1 秒");
        long windowIndex = clock.instant().getEpochSecond() / windowSeconds;
        return incrementAndGet(keyPrefix + ":" + windowIndex, ttl);
    }

    @Override
    public void checkWindowLimit(String keyPrefix, Duration window, Duration ttl, long maxRequests, String message) {
        ThrowUtils.throwIf(maxRequests < 1, ErrorCode.PARAMS_ERROR, "限流阈值必须大于等于 1");
        long count = incrementInWindow(keyPrefix, window, ttl);
        String errorMessage = (message == null || message.isBlank())
                ? ErrorCode.TOO_MANY_REQUESTS.getMessage()
                : message;
        ThrowUtils.throwIf(count > maxRequests, ErrorCode.TOO_MANY_REQUESTS, errorMessage);
    }

    private long requireValidSeconds(Duration duration, String message) {
        ThrowUtils.throwIf(duration == null || duration.isNegative() || duration.toSeconds() < 1,
                ErrorCode.PARAMS_ERROR, message);
        return duration.toSeconds();
    }
}
