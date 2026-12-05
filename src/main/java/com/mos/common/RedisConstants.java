package com.mos.common;

import java.time.Duration;

/**
 * 全局 Redis 键前缀与过期时间常量
 */
public final class RedisConstants {

    // ===== 会话认证 =====
    public static final String SESSION_USER_KEY_PREFIX = "mos:session:user:";
    public static final Duration SESSION_DEFAULT_TTL = Duration.ofDays(7);

    // ===== 邮箱验证码与防刷 =====
    public static final String VERIFY_CODE_KEY_PREFIX = "mos:code:";
    public static final String VERIFY_CODE_COOLDOWN_KEY_PREFIX = "mos:code:cooldown:";
    public static final String VERIFY_CODE_DAILY_KEY_PREFIX = "mos:code:daily:";
    public static final String VERIFY_CODE_FAIL_KEY_PREFIX = "mos:code:fail:";
    public static final Duration VERIFY_CODE_TTL = Duration.ofMinutes(5);
    public static final Duration VERIFY_CODE_COOLDOWN_TTL = Duration.ofSeconds(60);
    public static final Duration VERIFY_CODE_DAILY_TTL = Duration.ofDays(1);

    // ===== 登录限流 =====
    public static final String LOGIN_FAIL_KEY_PREFIX = "mos:login:fail:";
    public static final Duration LOGIN_FAIL_TTL = Duration.ofMinutes(15);

    // ===== 通用限流器 =====
    public static final Duration RATE_LIMIT_TTL_BUFFER = Duration.ofSeconds(20);

    // ===== 互动防刷限流 =====
    public static final String LIKE_RATE_LIMIT_KEY_PREFIX = "mos:rate:like:";
    public static final Duration LIKE_RATE_LIMIT_WINDOW = Duration.ofMinutes(1);
    public static final Duration LIKE_RATE_LIMIT_TTL = Duration.ofSeconds(80);
    public static final String FAVORITE_RATE_LIMIT_KEY_PREFIX = "mos:rate:favorite:";
    public static final Duration FAVORITE_RATE_LIMIT_WINDOW = Duration.ofMinutes(1);
    public static final Duration FAVORITE_RATE_LIMIT_TTL = Duration.ofSeconds(80);
    public static final String COIN_RATE_LIMIT_KEY_PREFIX = "mos:rate:coin:";
    public static final Duration COIN_RATE_LIMIT_WINDOW = Duration.ofMinutes(1);
    public static final Duration COIN_RATE_LIMIT_TTL = Duration.ofSeconds(80);
    public static final String TRIPLE_RATE_LIMIT_KEY_PREFIX = "mos:rate:triple:";
    public static final Duration TRIPLE_RATE_LIMIT_WINDOW = Duration.ofMinutes(1);
    public static final Duration TRIPLE_RATE_LIMIT_TTL = Duration.ofSeconds(80);
    public static final String COMMENT_RATE_LIMIT_KEY_PREFIX = "mos:rate:comment:";
    public static final Duration COMMENT_RATE_LIMIT_WINDOW = Duration.ofMinutes(1);
    public static final Duration COMMENT_RATE_LIMIT_TTL = Duration.ofSeconds(80);
    public static final String FOLLOW_RATE_LIMIT_KEY_PREFIX = "mos:rate:follow:";
    public static final Duration FOLLOW_RATE_LIMIT_WINDOW = Duration.ofMinutes(1);
    public static final Duration FOLLOW_RATE_LIMIT_TTL = Duration.ofSeconds(80);

    // ===== 弹幕历史窗口缓存 =====
    public static final Duration BULLET_WINDOW_CACHE_TTL = Duration.ofMinutes(10);

    public static String bulletWindowKey(long videoId, int bucket) {
        return "video:" + videoId + ":bullets:window:" + bucket;
    }

    // ===== 视频详情缓存 =====
    public static final Duration VIDEO_DETAIL_CACHE_TTL = Duration.ofDays(3);

    public static String videoDetailKey(long videoId) {
        return "video:detail:" + videoId;
    }

    private RedisConstants() {
    }
}
