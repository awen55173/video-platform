package com.mos.infra;

import com.mos.common.RedisConstants;

import java.time.Duration;

/**
 * 原子限流与防刷计数器接口
 */
public interface RateLimiter {

    /**
     * 原子自增并在首次创建或缺少过期时间时设置 TTL
     */
    long incrementAndGet(String key, Duration ttl);

    /**
     * 按固定时间窗口对 keyPrefix 分桶自增计数
     */
    long incrementInWindow(String keyPrefix, Duration window, Duration ttl);

    /**
     * 检查固定时间窗口内的请求次数是否超出上限，超限抛出 TOO_MANY_REQUESTS
     */
    void checkWindowLimit(String keyPrefix, Duration window, Duration ttl, long maxRequests, String message);

    /**
     * 使用默认冗余过期时间（window + RATE_LIMIT_TTL_BUFFER）检查时间窗口限流
     */
    default void checkWindowLimit(String keyPrefix, Duration window, long maxRequests, String message) {
        checkWindowLimit(keyPrefix, window, window == null ? null : window.plus(RedisConstants.RATE_LIMIT_TTL_BUFFER), maxRequests, message);
    }
}
