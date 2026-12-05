package com.mos.user.service;

import com.mos.testsupport.UnitTest;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.mos.common.BusinessException;
import com.mos.common.ErrorCode;
import com.mos.common.PageResult;
import com.mos.common.RedisConstants;
import com.mos.infra.IdGenerator;
import com.mos.infra.RateLimiter;
import com.mos.security.CurrentUser;
import com.mos.user.model.dto.FollowRequest;
import com.mos.user.model.entity.Follow;
import com.mos.user.model.entity.User;
import com.mos.user.model.entity.UserStats;
import com.mos.user.model.vo.UserProfileVO;
import com.mos.user.repository.FollowMapper;
import com.mos.user.repository.UserMapper;
import com.mos.user.repository.UserStatsMapper;
import com.mos.user.service.impl.FollowServiceImpl;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentMatchers;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@UnitTest
class FollowServiceTest {

    @Mock
    private FollowMapper followMapper;

    @Mock
    private UserMapper userMapper;

    @Mock
    private UserStatsMapper userStatsMapper;

    @Mock
    private RateLimiter rateLimiter;

    private TransactionOperations transactionOperations;

    private FollowService followService;

    @BeforeAll
    static void initMybatisPlusLambdaCache() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), Follow.class);
    }

    @BeforeEach
    void setUp() {
        transactionOperations = spy(TransactionOperations.withoutTransaction());
        followService = new FollowServiceImpl(
                followMapper, userMapper, userStatsMapper, new IdGenerator(1, 1), rateLimiter, transactionOperations, 10L);
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setAttribute(CurrentUser.REQUEST_USER_ID_ATTR, 100001L);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

    @AfterEach
    void tearDown() {
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    void followValidatesSelfTargetDuplicateAndUpdatesOrderedStats() {
        FollowRequest selfReq = new FollowRequest();
        selfReq.setFolloweeId(100001L);
        assertEquals(ErrorCode.PARAMS_ERROR.getCode(),
                assertThrows(BusinessException.class, () -> followService.follow(selfReq)).getCode());

        FollowRequest missingReq = new FollowRequest();
        missingReq.setFolloweeId(100099L);
        when(userMapper.selectById(100099L)).thenReturn(null);
        assertEquals(ErrorCode.NOT_FOUND_ERROR.getCode(),
                assertThrows(BusinessException.class, () -> followService.follow(missingReq)).getCode());

        FollowRequest validReq = new FollowRequest();
        validReq.setFolloweeId(100002L);
        when(userMapper.selectById(100002L)).thenReturn(buildUser(100002L, "UP主"));
        when(followMapper.insert(any(Follow.class))).thenReturn(1);
        when(userStatsMapper.incrementFollowingCount(100001L)).thenReturn(1);
        when(userStatsMapper.incrementFollowersCount(100002L)).thenReturn(1);

        assertTrue(followService.follow(validReq));
        verify(rateLimiter).checkWindowLimit(
                RedisConstants.FOLLOW_RATE_LIMIT_KEY_PREFIX + "100001:100002",
                RedisConstants.FOLLOW_RATE_LIMIT_WINDOW,
                RedisConstants.FOLLOW_RATE_LIMIT_TTL,
                10L,
                "操作过于频繁，请稍后再试"
        );

        when(followMapper.insert(any(Follow.class))).thenThrow(new DuplicateKeyException("dup"));
        assertEquals(ErrorCode.CONFLICT_ERROR.getCode(),
                assertThrows(BusinessException.class, () -> followService.follow(validReq)).getCode());
    }

    @Test
    void cancelFollowHandlesMissingRelationRateLimitAndStatsDecrement() {
        FollowRequest req = new FollowRequest();
        req.setFolloweeId(100002L);
        when(followMapper.delete(ArgumentMatchers.<Wrapper<Follow>>any())).thenReturn(0);

        assertEquals(ErrorCode.NOT_FOUND_ERROR.getCode(),
                assertThrows(BusinessException.class, () -> followService.cancelFollow(req)).getCode());
        verify(userStatsMapper, never()).decrementFollowingCount(anyLong());

        when(followMapper.delete(ArgumentMatchers.<Wrapper<Follow>>any())).thenReturn(1);
        when(userStatsMapper.decrementFollowingCount(100001L)).thenReturn(1);
        when(userStatsMapper.decrementFollowersCount(100002L)).thenReturn(1);
        assertTrue(followService.cancelFollow(req));

        doThrow(new BusinessException(ErrorCode.TOO_MANY_REQUESTS, "操作过于频繁"))
                .when(rateLimiter)
                .checkWindowLimit(anyString(), any(), any(), anyLong(), anyString());
        assertEquals(ErrorCode.TOO_MANY_REQUESTS.getCode(),
                assertThrows(BusinessException.class, () -> followService.cancelFollow(req)).getCode());
        verify(transactionOperations, times(2)).execute(any());
    }

    @Test
    void listFocusAndListFansBatchLoadProfilesWithoutNPlusOne() {
        Follow f1 = new Follow();
        f1.setFollowId(1L);
        f1.setFollowerId(100001L);
        f1.setFolloweeId(100002L);
        Page<Follow> focusPage = new Page<>(1, 20, 1);
        focusPage.setRecords(List.of(f1));
        when(followMapper.selectPage(ArgumentMatchers.<Page<Follow>>any(), ArgumentMatchers.<Wrapper<Follow>>any()))
                .thenReturn(focusPage);
        when(userMapper.selectByIds(any())).thenReturn(List.of(buildUser(100002L, "关注对象")));
        UserStats stats = new UserStats();
        stats.setUserId(100002L);
        stats.setFollowers(99L);
        stats.setFollowing(5L);
        stats.setVideoCount(3L);
        when(userStatsMapper.selectByIds(any())).thenReturn(List.of(stats));

        PageResult<UserProfileVO> focusResult = followService.listFocus(100001L, 1, 20);
        assertEquals(1L, focusResult.getTotal());
        assertEquals("关注对象", focusResult.getRecords().get(0).getNickname());
        assertEquals(99L, focusResult.getRecords().get(0).getFollowers());
        verify(userMapper, times(1)).selectByIds(any());
        verify(userStatsMapper, times(1)).selectByIds(any());

        Page<Follow> emptyFans = new Page<>(1, 20, 0);
        emptyFans.setRecords(List.of());
        when(followMapper.selectPage(ArgumentMatchers.<Page<Follow>>any(), ArgumentMatchers.<Wrapper<Follow>>any()))
                .thenReturn(emptyFans);
        PageResult<UserProfileVO> fansResult = followService.listFans(100002L, 1, 20);
        assertTrue(fansResult.getRecords().isEmpty());
        verify(userMapper, times(1)).selectByIds(any());
    }

    private User buildUser(Long userId, String nickname) {
        User user = new User();
        user.setUserId(userId);
        user.setNickname(nickname);
        user.setAvatar("");
        user.setGender(0);
        user.setDescription("");
        user.setRole("user");
        return user;
    }
}
