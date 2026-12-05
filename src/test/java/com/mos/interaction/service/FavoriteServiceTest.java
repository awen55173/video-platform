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
import com.mos.interaction.model.entity.Favorite;
import com.mos.interaction.repository.FavoriteMapper;
import com.mos.interaction.service.impl.FavoriteServiceImpl;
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
class FavoriteServiceTest {

    @Mock
    private FavoriteMapper favoriteMapper;

    @Mock
    private VideoStatsMapper videoStatsMapper;

    @Mock
    private VideoLookup videoLookup;

    @Mock
    private RateLimiter rateLimiter;

    private TransactionOperations transactionOperations;

    private FavoriteService favoriteService;

    @BeforeAll
    static void initMybatisPlusLambdaCache() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), Favorite.class);
    }

    @BeforeEach
    void setUp() {
        transactionOperations = spy(TransactionOperations.withoutTransaction());
        favoriteService = new FavoriteServiceImpl(
                favoriteMapper, videoStatsMapper, videoLookup, new IdGenerator(1, 1), rateLimiter, transactionOperations, 10L);
        bindCurrentUser(100001L);
    }

    @AfterEach
    void tearDown() {
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    void favoriteVideoInsertsRecordAndIncrementsStats() {
        Video published = new Video();
        published.setVideoId(200001L);
        when(videoLookup.requirePublished(200001L)).thenReturn(published);
        when(favoriteMapper.insert(any(Favorite.class))).thenReturn(1);
        when(videoStatsMapper.incrementFavoriteCount(200001L)).thenReturn(1);

        Long favoriteId = favoriteService.favoriteVideo(actionRequest(200001L, 100001L));

        assertNotNull(favoriteId);
        assertTrue(favoriteId > 0);
        verify(rateLimiter).checkWindowLimit(
                RedisConstants.FAVORITE_RATE_LIMIT_KEY_PREFIX + "100001:200001",
                RedisConstants.FAVORITE_RATE_LIMIT_WINDOW,
                RedisConstants.FAVORITE_RATE_LIMIT_TTL,
                10L,
                "操作过于频繁，请稍后再试"
        );
        verify(videoStatsMapper).incrementFavoriteCount(200001L);
    }

    @Test
    void favoriteVideoMapsDuplicateKeyToConflictErrorWithoutTouchingStats() {
        when(favoriteMapper.insert(any(Favorite.class))).thenThrow(new DuplicateKeyException("duplicate"));

        BusinessException ex = assertThrows(BusinessException.class,
                () -> favoriteService.favoriteVideo(actionRequest(200001L, null)));

        assertEquals(ErrorCode.CONFLICT_ERROR.getCode(), ex.getCode());
        verify(videoStatsMapper, never()).incrementFavoriteCount(anyLong());
    }

    @Test
    void favoriteVideoFailsWhenStatsRowIsMissingAndPropagatesRateLimit() {
        when(favoriteMapper.insert(any(Favorite.class))).thenReturn(1);
        when(videoStatsMapper.incrementFavoriteCount(200001L)).thenReturn(0);

        BusinessException missingStats = assertThrows(BusinessException.class,
                () -> favoriteService.favoriteVideo(actionRequest(200001L, null)));
        assertEquals(ErrorCode.SYSTEM_ERROR.getCode(), missingStats.getCode());

        doThrow(new BusinessException(ErrorCode.TOO_MANY_REQUESTS, "操作过于频繁"))
                .when(rateLimiter)
                .checkWindowLimit(anyString(), any(), any(), anyLong(), anyString());

        BusinessException limited = assertThrows(BusinessException.class,
                () -> favoriteService.favoriteVideo(actionRequest(200001L, null)));
        assertEquals(ErrorCode.TOO_MANY_REQUESTS.getCode(), limited.getCode());
        verify(transactionOperations, times(1)).execute(any());
    }

    @Test
    void cancelFavoriteVideoValidatesOwnershipVideoMatchAndAtomicDelete() {
        when(favoriteMapper.selectById(9001L)).thenReturn(null);
        assertEquals(ErrorCode.NOT_FOUND_ERROR.getCode(),
                assertThrows(BusinessException.class,
                        () -> favoriteService.cancelFavoriteVideo(cancelRequest(9001L, 200001L))).getCode());

        Favorite otherUserFavorite = buildFavorite(9002L, 100002L, 200001L);
        when(favoriteMapper.selectById(9002L)).thenReturn(otherUserFavorite);
        assertEquals(ErrorCode.NO_AUTH_ERROR.getCode(),
                assertThrows(BusinessException.class,
                        () -> favoriteService.cancelFavoriteVideo(cancelRequest(9002L, 200001L))).getCode());

        Favorite ownOtherVideo = buildFavorite(9003L, 100001L, 200002L);
        when(favoriteMapper.selectById(9003L)).thenReturn(ownOtherVideo);
        assertEquals(ErrorCode.PARAMS_ERROR.getCode(),
                assertThrows(BusinessException.class,
                        () -> favoriteService.cancelFavoriteVideo(cancelRequest(9003L, 200001L))).getCode());

        Favorite ownFavorite = buildFavorite(9004L, 100001L, 200001L);
        when(favoriteMapper.selectById(9004L)).thenReturn(ownFavorite);
        when(favoriteMapper.delete(ArgumentMatchers.<Wrapper<Favorite>>any())).thenReturn(0);
        assertEquals(ErrorCode.NOT_FOUND_ERROR.getCode(),
                assertThrows(BusinessException.class,
                        () -> favoriteService.cancelFavoriteVideo(cancelRequest(9004L, 200001L))).getCode());
        verify(videoStatsMapper, never()).decrementFavoriteCount(anyLong());

        when(favoriteMapper.delete(ArgumentMatchers.<Wrapper<Favorite>>any())).thenReturn(1);
        when(videoStatsMapper.decrementFavoriteCount(200001L)).thenReturn(1);
        assertTrue(favoriteService.cancelFavoriteVideo(cancelRequest(9004L, 200001L)));
        verify(videoStatsMapper).decrementFavoriteCount(200001L);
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

    private Favorite buildFavorite(Long favoriteId, Long userId, Long videoId) {
        Favorite favorite = new Favorite();
        favorite.setFavoriteId(favoriteId);
        favorite.setUserId(userId);
        favorite.setVideoId(videoId);
        return favorite;
    }
}
