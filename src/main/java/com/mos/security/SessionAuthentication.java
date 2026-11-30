package com.mos.security;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.Optional;

/**
 * HTTP 与 WebSocket 共用的统一会话认证组件（JWT 验签 + Redis 白名单校验）
 */
@Component
public class SessionAuthentication {

    public static final String SESSION_KEY_PREFIX = "mos:session:user:";
    private static final String BEARER_PREFIX = "Bearer ";
    private static final int MAX_HEADER_LENGTH = JwtUtil.MAX_TOKEN_LENGTH + BEARER_PREFIX.length() + 16;

    private final JwtUtil jwtUtil;
    private final StringRedisTemplate redisTemplate;

    public SessionAuthentication(JwtUtil jwtUtil, StringRedisTemplate redisTemplate) {
        this.jwtUtil = jwtUtil;
        this.redisTemplate = redisTemplate;
    }

    public String createSession(long userId) {
        String token = jwtUtil.generateToken(userId);
        redisTemplate.opsForValue().set(
                sessionKey(userId),
                token,
                Duration.ofSeconds(jwtUtil.getTtlSeconds())
        );
        return token;
    }

    public void invalidateSession(long userId) {
        if (userId <= 0) {
            return;
        }
        redisTemplate.delete(sessionKey(userId));
    }

    public Optional<Long> authenticate(String authorizationHeader) {
        if (authorizationHeader == null || authorizationHeader.isBlank()
                || authorizationHeader.length() > MAX_HEADER_LENGTH) {
            return Optional.empty();
        }
        String trimmed = authorizationHeader.trim();
        if (!trimmed.regionMatches(true, 0, BEARER_PREFIX, 0, BEARER_PREFIX.length())) {
            return Optional.empty();
        }
        String rawToken = trimmed.substring(BEARER_PREFIX.length()).trim();
        return authenticateToken(rawToken);
    }

    public Optional<Long> authenticateToken(String rawToken) {
        if (rawToken == null || rawToken.isBlank() || rawToken.length() > JwtUtil.MAX_TOKEN_LENGTH) {
            return Optional.empty();
        }
        Optional<Long> parsedUserId = jwtUtil.parseUserId(rawToken);
        if (parsedUserId.isEmpty()) {
            return Optional.empty();
        }
        long userId = parsedUserId.get();
        String activeToken = redisTemplate.opsForValue().get(sessionKey(userId));
        if (activeToken == null) {
            return Optional.empty();
        }
        boolean matched = MessageDigest.isEqual(
                activeToken.getBytes(StandardCharsets.UTF_8),
                rawToken.getBytes(StandardCharsets.UTF_8)
        );
        return matched ? Optional.of(userId) : Optional.empty();
    }

    private String sessionKey(long userId) {
        return SESSION_KEY_PREFIX + userId;
    }
}
