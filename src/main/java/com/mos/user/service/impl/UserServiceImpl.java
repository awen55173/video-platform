package com.mos.user.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.mos.common.BusinessException;
import com.mos.common.ErrorCode;
import com.mos.common.ThrowUtils;
import com.mos.infra.IdGenerator;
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
import com.mos.user.service.UserPersistenceService;
import com.mos.user.service.UserService;
import com.mos.user.service.VerificationCodeService;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.Locale;

/**
 * 用户注册、认证与资料服务实现
 */
@Service
public class UserServiceImpl implements UserService {

    public static final String LOGIN_FAIL_KEY_PREFIX = "mos:login:fail:";
    private static final int MAX_LOGIN_FAILURES = 5;
    private static final Duration LOGIN_FAIL_WINDOW = Duration.ofMinutes(15);
    private static final String LOGIN_ERROR_MSG = "账号或密码错误";

    private final UserMapper userMapper;
    private final UserStatsMapper userStatsMapper;
    private final UserPersistenceService userPersistenceService;
    private final VerificationCodeService verificationCodeService;
    private final PasswordHasher passwordHasher;
    private final SessionAuthentication sessionAuthentication;
    private final IdGenerator idGenerator;
    private final StringRedisTemplate redisTemplate;

    public UserServiceImpl(
            UserMapper userMapper,
            UserStatsMapper userStatsMapper,
            UserPersistenceService userPersistenceService,
            VerificationCodeService verificationCodeService,
            PasswordHasher passwordHasher,
            SessionAuthentication sessionAuthentication,
            IdGenerator idGenerator,
            StringRedisTemplate redisTemplate) {
        this.userMapper = userMapper;
        this.userStatsMapper = userStatsMapper;
        this.userPersistenceService = userPersistenceService;
        this.verificationCodeService = verificationCodeService;
        this.passwordHasher = passwordHasher;
        this.sessionAuthentication = sessionAuthentication;
        this.idGenerator = idGenerator;
        this.redisTemplate = redisTemplate;
    }

    @Override
    public AuthVO register(RegisterRequest req) {
        String email = normalizeEmail(req.getEmail());
        verificationCodeService.verifyAndConsume(email, req.getCode());

        User existing = findByEmail(email);
        ThrowUtils.throwIf(existing != null, ErrorCode.CONFLICT_ERROR, "该邮箱已注册");

        long userId = idGenerator.nextId();
        User user = new User();
        user.setUserId(userId);
        user.setPhone(null);
        user.setEmail(email);
        user.setPassword(passwordHasher.hash(req.getPassword()));
        user.setNickname(resolveNickname(req.getNickname(), userId));
        user.setAvatar("");
        user.setGender(0);
        user.setDescription("");
        user.setState("normal");
        user.setRole("user");
        user.setIsDelete(0);

        UserStats stats = userPersistenceService.createUserWithStats(user);
        String token = sessionAuthentication.createSession(userId);
        return new AuthVO(token, UserProfileVO.from(user, stats));
    }

    @Override
    public AuthVO loginByPassword(LoginPasswordRequest req) {
        String account = normalizeAccount(req.getAccount());
        String failKey = LOGIN_FAIL_KEY_PREFIX + account;
        checkLoginRateLimit(failKey);

        User user = findByAccount(account);
        if (user == null || !"normal".equals(user.getState())
                || !passwordHasher.matches(req.getPassword(), user.getPassword())) {
            recordLoginFailure(failKey);
            throw new BusinessException(ErrorCode.PARAMS_ERROR, LOGIN_ERROR_MSG);
        }

        redisTemplate.delete(failKey);
        return issueAuthForUser(user);
    }

    @Override
    public AuthVO loginByCode(LoginCodeRequest req) {
        String email = normalizeEmail(req.getEmail());
        verificationCodeService.verifyAndConsume(email, req.getCode());

        User user = findByEmail(email);
        if (user == null || !"normal".equals(user.getState())) {
            throw new BusinessException(ErrorCode.NOT_FOUND_ERROR, "账号不存在或状态异常");
        }
        return issueAuthForUser(user);
    }

    @Override
    public void logout() {
        long userId = CurrentUser.requireUserId();
        sessionAuthentication.invalidateSession(userId);
    }

    @Override
    public UserProfileVO getPublicProfile(Long userId) {
        ThrowUtils.throwIf(userId == null || userId <= 0, ErrorCode.PARAMS_ERROR, "无效的用户 ID");
        User user = userMapper.selectById(userId);
        ThrowUtils.throwIf(user == null, ErrorCode.NOT_FOUND_ERROR, "用户不存在");
        UserStats stats = userStatsMapper.selectById(userId);
        return UserProfileVO.from(user, stats);
    }

    @Override
    public UserProfileVO updateProfile(UpdateUserRequest req) {
        long userId = CurrentUser.requireMatchingUser(req.getUserId());
        User existing = userMapper.selectById(userId);
        ThrowUtils.throwIf(existing == null, ErrorCode.NOT_FOUND_ERROR, "用户不存在");

        boolean hasUpdates = req.getNickname() != null || req.getAvatar() != null
                || req.getGender() != null || req.getDescription() != null;
        if (hasUpdates) {
            LambdaUpdateWrapper<User> update = new LambdaUpdateWrapper<User>()
                    .eq(User::getUserId, userId);
            if (req.getNickname() != null) {
                String trimmed = req.getNickname().trim();
                ThrowUtils.throwIf(trimmed.isEmpty(), ErrorCode.PARAMS_ERROR, "昵称不能为空白");
                update.set(User::getNickname, trimmed);
            }
            if (req.getAvatar() != null) {
                update.set(User::getAvatar, req.getAvatar().trim());
            }
            if (req.getGender() != null) {
                update.set(User::getGender, req.getGender());
            }
            if (req.getDescription() != null) {
                update.set(User::getDescription, req.getDescription().trim());
            }
            userMapper.update(null, update);
        }
        return getPublicProfile(userId);
    }

    private AuthVO issueAuthForUser(User user) {
        String token = sessionAuthentication.createSession(user.getUserId());
        UserStats stats = userStatsMapper.selectById(user.getUserId());
        return new AuthVO(token, UserProfileVO.from(user, stats));
    }

    private User findByEmail(String email) {
        return userMapper.selectOne(new LambdaQueryWrapper<User>()
                .eq(User::getEmail, email)
                .last("LIMIT 1"));
    }

    private User findByAccount(String account) {
        if (account.contains("@")) {
            return findByEmail(account);
        }
        return userMapper.selectOne(new LambdaQueryWrapper<User>()
                .eq(User::getPhone, account)
                .last("LIMIT 1"));
    }

    private void checkLoginRateLimit(String failKey) {
        String failStr = redisTemplate.opsForValue().get(failKey);
        if (failStr == null) {
            return;
        }
        try {
            if (Integer.parseInt(failStr) >= MAX_LOGIN_FAILURES) {
                throw new BusinessException(ErrorCode.TOO_MANY_REQUESTS, "登录失败次数过多，请 15 分钟后再试");
            }
        } catch (NumberFormatException ignored) {
            redisTemplate.delete(failKey);
        }
    }

    private void recordLoginFailure(String failKey) {
        Long count = redisTemplate.opsForValue().increment(failKey);
        if (count != null && count == 1L) {
            redisTemplate.expire(failKey, LOGIN_FAIL_WINDOW);
        }
    }

    private String normalizeEmail(String rawEmail) {
        return rawEmail.trim().toLowerCase(Locale.ROOT);
    }

    private String normalizeAccount(String rawAccount) {
        String trimmed = rawAccount.trim();
        return trimmed.contains("@") ? trimmed.toLowerCase(Locale.ROOT) : trimmed;
    }

    private String resolveNickname(String suppliedNickname, long userId) {
        if (suppliedNickname != null && !suppliedNickname.isBlank()) {
            return suppliedNickname.trim();
        }
        return "Mos_" + Math.floorMod(userId, 100_000L);
    }
}
