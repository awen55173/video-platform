package com.mos.security;

import com.mos.testsupport.UnitTest;
import com.mos.common.RedisConstants;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@UnitTest
class SessionAuthenticationTest {

    private static final String TEST_SECRET = Base64.getEncoder()
            .encodeToString("0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8));

    @Mock
    private StringRedisTemplate redisTemplate;

    @Mock
    private ValueOperations<String, String> valueOperations;

    private JwtUtil jwtUtil;
    private SessionAuthentication sessionAuthentication;

    @BeforeEach
    void setUp() {
        jwtUtil = new JwtUtil(TEST_SECRET, 3600);
        sessionAuthentication = new SessionAuthentication(jwtUtil, redisTemplate);
    }

    @Test
    void shouldCreateSessionAndAuthenticateBearerHeader() {
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        String token = sessionAuthentication.createSession(100001L);

        verify(valueOperations).set(RedisConstants.SESSION_USER_KEY_PREFIX + "100001", token, Duration.ofSeconds(3600));

        when(valueOperations.get(RedisConstants.SESSION_USER_KEY_PREFIX + "100001")).thenReturn(token);
        assertEquals(Optional.of(100001L), sessionAuthentication.authenticate("Bearer " + token));
        assertEquals(Optional.of(100001L), sessionAuthentication.authenticate("bearer " + token));
    }

    @Test
    void shouldRejectLoggedOutOrReplacedToken() {
        String oldToken = jwtUtil.generateToken(100001L);
        String newToken = jwtUtil.generateToken(100001L) + ".different";

        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.get("mos:session:user:100001")).thenReturn(null);
        assertTrue(sessionAuthentication.authenticate("Bearer " + oldToken).isEmpty());

        when(valueOperations.get("mos:session:user:100001")).thenReturn(newToken);
        assertTrue(sessionAuthentication.authenticate("Bearer " + oldToken).isEmpty());
    }

    @Test
    void shouldRejectInvalidHeaderOrForgedTokenWithoutTouchingRedis() {
        String token = jwtUtil.generateToken(100001L);
        int sigIdx = token.lastIndexOf('.') + 2;
        char ch = token.charAt(sigIdx);
        String forged = token.substring(0, sigIdx) + (ch == 'A' ? 'B' : 'A') + token.substring(sigIdx + 1);

        assertTrue(sessionAuthentication.authenticate(null).isEmpty());
        assertTrue(sessionAuthentication.authenticate(" ").isEmpty());
        assertTrue(sessionAuthentication.authenticate(token).isEmpty());
        assertTrue(sessionAuthentication.authenticate("Basic " + token).isEmpty());
        assertTrue(sessionAuthentication.authenticate("Bearer " + "a".repeat(JwtUtil.MAX_TOKEN_LENGTH + 1)).isEmpty());
        assertTrue(sessionAuthentication.authenticate("Bearer " + forged).isEmpty());

        verifyNoInteractions(redisTemplate);
    }

    @Test
    void shouldDeleteRedisKeyOnInvalidateSession() {
        sessionAuthentication.invalidateSession(100001L);
        verify(redisTemplate).delete("mos:session:user:100001");

        sessionAuthentication.invalidateSession(0L);
        verifyNoInteractions(valueOperations);
    }
}
