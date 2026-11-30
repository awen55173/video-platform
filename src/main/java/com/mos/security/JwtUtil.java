package com.mos.security;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.JwtParser;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.Optional;

/**
 * JWT 签发与验签工具（HS256，载荷仅保留 sub=userId、iat、exp）
 */
@Component
public class JwtUtil {

    public static final int MAX_TOKEN_LENGTH = 8192;
    private static final int MIN_SECRET_BYTES = 32;

    private final SecretKey secretKey;
    private final JwtParser jwtParser;
    private final long ttlSeconds;

    public JwtUtil(
            @Value("${mos.jwt.secret-base64}") String secretBase64,
            @Value("${mos.jwt.ttl-seconds:604800}") long ttlSeconds) {
        if (secretBase64 == null || secretBase64.isBlank()) {
            throw new IllegalArgumentException("JWT secret-base64 must not be blank");
        }
        if (ttlSeconds <= 0) {
            throw new IllegalArgumentException("JWT ttlSeconds must be positive");
        }
        byte[] keyBytes = Base64.getDecoder().decode(secretBase64.trim());
        if (keyBytes.length < MIN_SECRET_BYTES) {
            throw new IllegalArgumentException("JWT secret must be at least 256 bits (32 bytes)");
        }
        this.secretKey = Keys.hmacShaKeyFor(keyBytes);
        this.jwtParser = Jwts.parser().verifyWith(this.secretKey).build();
        this.ttlSeconds = ttlSeconds;
    }

    public String generateToken(long userId) {
        if (userId <= 0) {
            throw new IllegalArgumentException("userId must be positive");
        }
        Instant now = Instant.now();
        Instant expiry = now.plusSeconds(ttlSeconds);
        return Jwts.builder()
                .subject(String.valueOf(userId))
                .issuedAt(Date.from(now))
                .expiration(Date.from(expiry))
                .signWith(secretKey, Jwts.SIG.HS256)
                .compact();
    }

    public Optional<Long> parseUserId(String token) {
        if (token == null || token.isBlank() || token.length() > MAX_TOKEN_LENGTH) {
            return Optional.empty();
        }
        try {
            Claims claims = jwtParser.parseSignedClaims(token).getPayload();
            String subject = claims.getSubject();
            if (subject == null || subject.isBlank()) {
                return Optional.empty();
            }
            long userId = Long.parseLong(subject);
            return userId > 0 ? Optional.of(userId) : Optional.empty();
        } catch (JwtException | IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    public long getTtlSeconds() {
        return ttlSeconds;
    }
}
