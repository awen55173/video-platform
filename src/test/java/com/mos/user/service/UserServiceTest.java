package com.mos.user.service;

import com.mos.testsupport.UnitTest;
import com.mos.common.BusinessException;
import com.mos.common.ErrorCode;
import com.mos.common.RedisConstants;
import com.mos.infra.IdGenerator;
import com.mos.infra.RateLimiter;
import com.mos.security.CurrentUser;
import com.mos.security.PasswordHasher;
import com.mos.security.SessionAuthentication;
import com.mos.user.model.dto.LoginCodeRequest;
import com.mos.user.model.dto.LoginPasswordRequest;
import com.mos.user.model.dto.RegisterRequest;
import com.mos.user.model.dto.UpdateUserRequest;
import com.mos.user.model.entity.User;
import com.mos.user.model.entity.UserStats;
import com.mos.user.model.vo.AuthVO;
import com.mos.user.model.vo.UserProfileVO;
import com.mos.user.repository.UserMapper;
import com.mos.user.repository.UserStatsMapper;
import com.mos.user.service.impl.UserServiceImpl;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@UnitTest
class UserServiceTest {

    @Mock
    private UserMapper userMapper;

    @Mock
    private UserStatsMapper userStatsMapper;

    @Mock
    private UserPersistenceService userPersistenceService;

    @Mock
    private VerificationCodeService verificationCodeService;

    @Mock
    private SessionAuthentication sessionAuthentication;

    @Mock
    private StringRedisTemplate redisTemplate;

    @Mock
    private ValueOperations<String, String> valueOperations;

    @Mock
    private RateLimiter rateLimiter;

    private PasswordHasher passwordHasher;
    private IdGenerator idGenerator;
    private UserService userService;

    @BeforeEach
    void setUp() {
        passwordHasher = new PasswordHasher(10_000);
        idGenerator = new IdGenerator(1, 1);
        userService = new UserServiceImpl(
                userMapper,
                userStatsMapper,
                userPersistenceService,
                verificationCodeService,
                passwordHasher,
                sessionAuthentication,
                idGenerator,
                redisTemplate,
                rateLimiter
        );
        lenient().when(redisTemplate.opsForValue()).thenReturn(valueOperations);
    }

    @AfterEach
    void tearDown() {
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    void shouldRegisterUserWithHashedPasswordAndIssueSession() {
        RegisterRequest req = new RegisterRequest();
        req.setEmail("Alice@Mos.Local");
        req.setCode("123456");
        req.setPassword("Secret@123");
        req.setNickname("Alice");

        when(userMapper.selectOne(any())).thenReturn(null);
        when(userPersistenceService.createUserWithStats(any(User.class))).thenAnswer(inv -> {
            User u = inv.getArgument(0);
            UserStats stats = new UserStats();
            stats.setUserId(u.getUserId());
            stats.setFollowers(0L);
            stats.setFollowing(0L);
            stats.setVideoCount(0L);
            return stats;
        });
        when(sessionAuthentication.createSession(any(Long.class))).thenReturn("jwt-token-1");

        AuthVO auth = userService.register(req);

        verify(verificationCodeService).verifyAndConsume("alice@mos.local", "123456");
        ArgumentCaptor<User> userCaptor = ArgumentCaptor.forClass(User.class);
        verify(userPersistenceService).createUserWithStats(userCaptor.capture());
        User saved = userCaptor.getValue();
        assertNull(saved.getPhone());
        assertEquals("alice@mos.local", saved.getEmail());
        assertTrue(saved.getPassword().startsWith("pbkdf2-sha256$"));
        assertTrue(passwordHasher.matches("Secret@123", saved.getPassword()));
        assertEquals("jwt-token-1", auth.getToken());
        assertEquals("Alice", auth.getUser().getNickname());
    }

    @Test
    void shouldRejectDuplicateRegistration() {
        RegisterRequest req = new RegisterRequest();
        req.setEmail("dup@mos.local");
        req.setCode("123456");
        req.setPassword("Secret@123");

        User existing = new User();
        existing.setUserId(100001L);
        when(userMapper.selectOne(any())).thenReturn(existing);

        BusinessException ex = assertThrows(BusinessException.class, () -> userService.register(req));
        assertEquals(ErrorCode.CONFLICT_ERROR.getCode(), ex.getCode());
    }

    @Test
    void shouldUseUniformMessageAndRateLimitOnPasswordLoginFailure() {
        LoginPasswordRequest req = new LoginPasswordRequest();
        req.setAccount("unknown@mos.local");
        req.setPassword("wrong");

        when(valueOperations.get(RedisConstants.LOGIN_FAIL_KEY_PREFIX + "unknown@mos.local")).thenReturn(null);
        when(userMapper.selectOne(any())).thenReturn(null);
        when(rateLimiter.incrementAndGet(RedisConstants.LOGIN_FAIL_KEY_PREFIX + "unknown@mos.local", RedisConstants.LOGIN_FAIL_TTL))
                .thenReturn(1L);

        BusinessException ex = assertThrows(BusinessException.class, () -> userService.loginByPassword(req));
        assertEquals(ErrorCode.PARAMS_ERROR.getCode(), ex.getCode());
        assertEquals("账号或密码错误", ex.getMessage());
        verify(rateLimiter).incrementAndGet(RedisConstants.LOGIN_FAIL_KEY_PREFIX + "unknown@mos.local", RedisConstants.LOGIN_FAIL_TTL);

        when(valueOperations.get(RedisConstants.LOGIN_FAIL_KEY_PREFIX + "unknown@mos.local")).thenReturn("5");
        BusinessException limited = assertThrows(BusinessException.class, () -> userService.loginByPassword(req));
        assertEquals(ErrorCode.TOO_MANY_REQUESTS.getCode(), limited.getCode());
    }

    @Test
    void shouldLoginByPasswordAndCodeAndLogout() {
        User user = new User();
        user.setUserId(100001L);
        user.setEmail("alice@mos.local");
        user.setPassword(passwordHasher.hash("Secret@123"));
        user.setNickname("Alice");
        user.setState("normal");
        user.setRole("user");

        UserStats stats = new UserStats();
        stats.setUserId(100001L);
        stats.setFollowers(3L);
        stats.setFollowing(2L);
        stats.setVideoCount(1L);

        when(userMapper.selectOne(any())).thenReturn(user);
        when(userStatsMapper.selectById(100001L)).thenReturn(stats);
        when(sessionAuthentication.createSession(100001L)).thenReturn("jwt-token-2");

        LoginPasswordRequest pwdReq = new LoginPasswordRequest();
        pwdReq.setAccount("Alice@Mos.Local");
        pwdReq.setPassword("Secret@123");
        AuthVO pwdAuth = userService.loginByPassword(pwdReq);
        assertEquals("jwt-token-2", pwdAuth.getToken());
        verify(redisTemplate).delete(RedisConstants.LOGIN_FAIL_KEY_PREFIX + "alice@mos.local");

        LoginCodeRequest codeReq = new LoginCodeRequest();
        codeReq.setEmail("Alice@Mos.Local");
        codeReq.setCode("654321");
        AuthVO codeAuth = userService.loginByCode(codeReq);
        assertEquals("jwt-token-2", codeAuth.getToken());
        verify(verificationCodeService).verifyAndConsume("alice@mos.local", "654321");

        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setAttribute(CurrentUser.REQUEST_USER_ID_ATTR, 100001L);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        userService.logout();
        verify(sessionAuthentication).invalidateSession(100001L);
    }

    @Test
    void shouldRejectCrossUserUpdateAndAllowSelfUpdate() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setAttribute(CurrentUser.REQUEST_USER_ID_ATTR, 100001L);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));

        UpdateUserRequest mismatchReq = new UpdateUserRequest();
        mismatchReq.setUserId(100002L);
        mismatchReq.setNickname("Hacker");

        BusinessException ex = assertThrows(BusinessException.class, () -> userService.updateProfile(mismatchReq));
        assertEquals(ErrorCode.NO_AUTH_ERROR.getCode(), ex.getCode());

        User user = new User();
        user.setUserId(100001L);
        user.setNickname("NewName");
        user.setAvatar("https://cdn.mos.local/a.png");
        user.setGender(1);
        user.setDescription("bio");
        user.setRole("user");
        when(userMapper.selectById(100001L)).thenReturn(user);

        UpdateUserRequest selfReq = new UpdateUserRequest();
        selfReq.setUserId(100001L);
        selfReq.setNickname("NewName");
        UserProfileVO updated = userService.updateProfile(selfReq);
        assertEquals("NewName", updated.getNickname());
        verify(userMapper).update(any(), any());
    }
}
