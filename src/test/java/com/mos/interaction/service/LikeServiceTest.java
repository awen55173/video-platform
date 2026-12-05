package com.mos.interaction.service;

import com.mos.testsupport.UnitTest;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.mos.common.BusinessException;
import com.mos.common.ErrorCode;
import com.mos.common.RedisConstants;
import com.mos.infra.IdGenerator;
import com.mos.infra.RateLimiter;
import com.mos.interaction.model.dto.CancelVideoActionRequest;
import com.mos.interaction.model.dto.VideoActionRequest;
import com.mos.interaction.model.entity.VideoLike;
import com.mos.interaction.repository.VideoLikeMapper;
import com.mos.interaction.service.impl.LikeServiceImpl;
import com.mos.security.CurrentUser;
import com.mos.video.model.entity.Video;
import com.mos.video.repository.VideoStatsMapper;
import com.mos.video.service.VideoLookup;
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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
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
class LikeServiceTest {

    @Mock
    private VideoLikeMapper videoLikeMapper;

    @Mock
    private VideoStatsMapper videoStatsMapper;

    @Mock
    private VideoLookup videoLookup;

    @Mock
    private RateLimiter rateLimiter;

    private TransactionOperations transactionOperations;

    private LikeService likeService;

    @BeforeAll
    static void initMybatisPlusLambdaCache() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), VideoLike.class);
    }

    @BeforeEach
    void setUp() {
        transactionOperations = spy(TransactionOperations.withoutTransaction());
        likeService = new LikeServiceImpl(
                videoLikeMapper, videoStatsMapper, videoLookup, new IdGenerator(1, 1), rateLimiter, transactionOperations, 10L);
        bindCurrentUser(100001L);
    }

    @AfterEach
    void tearDown() {
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    void likeVideoInsertsRecordAndIncrementsStats() {
        Video published = new Video();
        published.setVideoId(200001L);
        when(videoLookup.requirePublished(200001L)).thenReturn(published);
        when(videoLikeMapper.insert(any(VideoLike.class))).thenReturn(1);
        when(videoStatsMapper.incrementLikeCount(200001L)).thenReturn(1);

        Long likeId = likeService.likeVideo(actionRequest(200001L, 100001L));

        assertNotNull(likeId);
        assertTrue(likeId > 0);
        verify(rateLimiter).checkWindowLimit(
                RedisConstants.LIKE_RATE_LIMIT_KEY_PREFIX + "100001:200001",
                RedisConstants.LIKE_RATE_LIMIT_WINDOW,
                RedisConstants.LIKE_RATE_LIMIT_TTL,
                10L,
                "操作过于频繁，请稍后再试"
        );
        verify(videoStatsMapper).incrementLikeCount(200001L);
    }

    @Test
    void likeVideoMapsDuplicateKeyToConflictErrorWithoutTouchingStats() {
        when(videoLikeMapper.insert(any(VideoLike.class))).thenThrow(new DuplicateKeyException("duplicate"));

        BusinessException ex = assertThrows(BusinessException.class,
                () -> likeService.likeVideo(actionRequest(200001L, null)));

        assertEquals(ErrorCode.CONFLICT_ERROR.getCode(), ex.getCode());
        verify(videoStatsMapper, never()).incrementLikeCount(anyLong());
    }

    @Test
    void likeVideoFailsWhenStatsRowIsMissingAndPropagatesRateLimit() {
        when(videoLikeMapper.insert(any(VideoLike.class))).thenReturn(1);
        when(videoStatsMapper.incrementLikeCount(200001L)).thenReturn(0);

        BusinessException missingStats = assertThrows(BusinessException.class,
                () -> likeService.likeVideo(actionRequest(200001L, null)));
        assertEquals(ErrorCode.SYSTEM_ERROR.getCode(), missingStats.getCode());

        doThrow(new BusinessException(ErrorCode.TOO_MANY_REQUESTS, "操作过于频繁"))
                .when(rateLimiter)
                .checkWindowLimit(anyString(), any(), any(), anyLong(), anyString());

        BusinessException limited = assertThrows(BusinessException.class,
                () -> likeService.likeVideo(actionRequest(200001L, null)));
        assertEquals(ErrorCode.TOO_MANY_REQUESTS.getCode(), limited.getCode());
        verify(transactionOperations, times(1)).execute(any());
    }

    @Test
    void cancelLikeVideoValidatesOwnershipVideoMatchAndAtomicDelete() {
        when(videoLikeMapper.selectById(9001L)).thenReturn(null);
        assertEquals(ErrorCode.NOT_FOUND_ERROR.getCode(),
                assertThrows(BusinessException.class,
                        () -> likeService.cancelLikeVideo(cancelRequest(9001L, 200001L))).getCode());

        VideoLike otherUserLike = buildLike(9002L, 100002L, 200001L);
        when(videoLikeMapper.selectById(9002L)).thenReturn(otherUserLike);
        assertEquals(ErrorCode.NO_AUTH_ERROR.getCode(),
                assertThrows(BusinessException.class,
                        () -> likeService.cancelLikeVideo(cancelRequest(9002L, 200001L))).getCode());

        VideoLike ownOtherVideo = buildLike(9003L, 100001L, 200002L);
        when(videoLikeMapper.selectById(9003L)).thenReturn(ownOtherVideo);
        assertEquals(ErrorCode.PARAMS_ERROR.getCode(),
                assertThrows(BusinessException.class,
                        () -> likeService.cancelLikeVideo(cancelRequest(9003L, 200001L))).getCode());

        VideoLike ownLike = buildLike(9004L, 100001L, 200001L);
        when(videoLikeMapper.selectById(9004L)).thenReturn(ownLike);
        when(videoLikeMapper.delete(ArgumentMatchers.<Wrapper<VideoLike>>any())).thenReturn(0);
        assertEquals(ErrorCode.NOT_FOUND_ERROR.getCode(),
                assertThrows(BusinessException.class,
                        () -> likeService.cancelLikeVideo(cancelRequest(9004L, 200001L))).getCode());
        verify(videoStatsMapper, never()).decrementLikeCount(anyLong());

        when(videoLikeMapper.delete(ArgumentMatchers.<Wrapper<VideoLike>>any())).thenReturn(1);
        when(videoStatsMapper.decrementLikeCount(200001L)).thenReturn(1);
        assertTrue(likeService.cancelLikeVideo(cancelRequest(9004L, 200001L)));
        verify(videoStatsMapper).decrementLikeCount(200001L);
    }

    private void bindCurrentUser(long userId) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setAttribute(CurrentUser.REQUEST_USER_ID_ATTR, userId);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

    private VideoActionRequest actionRequest(Long videoId, Long userId) {
        VideoActionRequest request = new VideoActionRequest();
        request.setVideoId(videoId);
        request.setUserId(userId);
        return request;
    }

    private CancelVideoActionRequest cancelRequest(Long id, Long videoId) {
        CancelVideoActionRequest request = new CancelVideoActionRequest();
        request.setId(id);
        request.setVideoId(videoId);
        return request;
    }

    private VideoLike buildLike(Long likeId, Long userId, Long videoId) {
        VideoLike like = new VideoLike();
        like.setLikeId(likeId);
        like.setUserId(userId);
        like.setVideoId(videoId);
        return like;
    }
}
