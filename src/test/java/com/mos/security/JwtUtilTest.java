package com.mos.security;

import com.mos.testsupport.UnitTest;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.Test;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@UnitTest
class JwtUtilTest {

    private static final String SECRET_A = Base64.getEncoder()
            .encodeToString("0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8));
    private static final String SECRET_B = Base64.getEncoder()
            .encodeToString("fedcba9876543210fedcba9876543210".getBytes(StandardCharsets.UTF_8));

    private final JwtUtil jwtUtil = new JwtUtil(SECRET_A, 3600);

    @Test
    void shouldGenerateAndParseUserIdWithMinimalClaims() {
        String token = jwtUtil.generateToken(100001L);

        Optional<Long> parsed = jwtUtil.parseUserId(token);
        assertEquals(Optional.of(100001L), parsed);

        SecretKey key = Keys.hmacShaKeyFor(Base64.getDecoder().decode(SECRET_A));
        Claims claims = Jwts.parser().verifyWith(key).build().parseSignedClaims(token).getPayload();
        assertEquals(Set.of("sub", "iat", "exp"), claims.keySet());
    }

    @Test
    void shouldRejectTamperedWrongKeyExpiredAndOversizedTokens() {
        String token = jwtUtil.generateToken(100001L);
        int sigIdx = token.lastIndexOf('.') + 2;
        char ch = token.charAt(sigIdx);
        String tampered = token.substring(0, sigIdx) + (ch == 'A' ? 'B' : 'A') + token.substring(sigIdx + 1);

        assertTrue(jwtUtil.parseUserId(tampered).isEmpty());
        assertTrue(jwtUtil.parseUserId(new JwtUtil(SECRET_B, 3600).generateToken(100001L)).isEmpty());
        assertTrue(jwtUtil.parseUserId(null).isEmpty());
        assertTrue(jwtUtil.parseUserId("  ").isEmpty());
        assertTrue(jwtUtil.parseUserId("not-a-jwt").isEmpty());
        assertTrue(jwtUtil.parseUserId("a".repeat(JwtUtil.MAX_TOKEN_LENGTH + 1)).isEmpty());

        SecretKey key = Keys.hmacShaKeyFor(Base64.getDecoder().decode(SECRET_A));
        String expired = Jwts.builder()
                .subject("100001")
                .issuedAt(Date.from(Instant.now().minusSeconds(120)))
                .expiration(Date.from(Instant.now().minusSeconds(60)))
                .signWith(key, Jwts.SIG.HS256)
                .compact();
        assertTrue(jwtUtil.parseUserId(expired).isEmpty());
    }

    @Test
    void shouldRejectNonPositiveSubjectOrInvalidConfig() {
        SecretKey key = Keys.hmacShaKeyFor(Base64.getDecoder().decode(SECRET_A));
        String zeroSub = Jwts.builder()
                .subject("0")
                .issuedAt(Date.from(Instant.now()))
                .expiration(Date.from(Instant.now().plusSeconds(60)))
                .signWith(key, Jwts.SIG.HS256)
                .compact();
        assertTrue(jwtUtil.parseUserId(zeroSub).isEmpty());

        String shortSecret = Base64.getEncoder().encodeToString("too-short".getBytes(StandardCharsets.UTF_8));
        assertThrows(IllegalArgumentException.class, () -> new JwtUtil(shortSecret, 3600));
        assertThrows(IllegalArgumentException.class, () -> new JwtUtil(" ", 3600));
        assertThrows(IllegalArgumentException.class, () -> new JwtUtil(SECRET_A, 0));
        assertThrows(IllegalArgumentException.class, () -> jwtUtil.generateToken(0L));
        assertThrows(IllegalArgumentException.class, () -> jwtUtil.generateToken(-5L));
    }
}
