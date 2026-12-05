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
import com.mos.interaction.model.dto.VideoActionRequest;
import com.mos.interaction.model.entity.Coin;
import com.mos.interaction.model.entity.Favorite;
import com.mos.interaction.model.entity.VideoLike;
import com.mos.interaction.model.vo.TripleActionVO;
import com.mos.interaction.repository.CoinMapper;
import com.mos.interaction.repository.FavoriteMapper;
import com.mos.interaction.repository.VideoLikeMapper;
import com.mos.interaction.service.impl.TripleActionServiceImpl;
import com.mos.security.CurrentUser;
import com.mos.user.repository.UserStatsMapper;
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
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@UnitTest
class TripleActionServiceTest {

    @Mock
    private VideoLikeMapper videoLikeMapper;

    @Mock
    private FavoriteMapper favoriteMapper;

    @Mock
    private CoinMapper coinMapper;

    @Mock
    private VideoStatsMapper videoStatsMapper;

    @Mock
    private UserStatsMapper userStatsMapper;

    @Mock
    private VideoLookup videoLookup;

    @Mock
    private RateLimiter rateLimiter;

    private SavepointRecordingTransactionOperations transactionOperations;

    private TripleActionService tripleActionService;

    @BeforeAll
    static void initMybatisPlusLambdaCache() {
        MybatisConfiguration config = new MybatisConfiguration();
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(config, ""), VideoLike.class);
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(config, ""), Favorite.class);
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(config, ""), Coin.class);
    }

    @BeforeEach
    void setUp() {
        transactionOperations = new SavepointRecordingTransactionOperations();
        tripleActionService = new TripleActionServiceImpl(
                videoLikeMapper, favoriteMapper, coinMapper, videoStatsMapper, userStatsMapper,
                videoLookup, new IdGenerator(1, 1), rateLimiter, transactionOperations, 10L);
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setAttribute(CurrentUser.REQUEST_USER_ID_ATTR, 100001L);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

    @AfterEach
    void tearDown() {
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    void freshTripleActionCompletesAllThreeInteractions() {
        Video published = new Video();
        published.setVideoId(200001L);
        when(videoLookup.requirePublished(200001L)).thenReturn(published);
        when(videoLikeMapper.selectOne(ArgumentMatchers.<Wrapper<VideoLike>>any())).thenReturn(null);
        when(favoriteMapper.selectOne(ArgumentMatchers.<Wrapper<Favorite>>any())).thenReturn(null);
        when(coinMapper.selectOne(ArgumentMatchers.<Wrapper<Coin>>any())).thenReturn(null);
        when(videoLikeMapper.insert(any(VideoLike.class))).thenReturn(1);
        when(favoriteMapper.insert(any(Favorite.class))).thenReturn(1);
        when(userStatsMapper.deductCoinCount(100001L, 1)).thenReturn(1);
        when(coinMapper.insert(any(Coin.class))).thenReturn(1);
        when(videoStatsMapper.incrementLikeCount(200001L)).thenReturn(1);
        when(videoStatsMapper.incrementFavoriteCount(200001L)).thenReturn(1);
        when(videoStatsMapper.incrementCoinCount(200001L, 1)).thenReturn(1);

        TripleActionVO vo = tripleActionService.tripleAction(actionRequest(200001L, 100001L));

        assertTrue(vo.isLiked());
        assertTrue(vo.isFavorited());
        assertTrue(vo.isCoined());
        assertNotNull(vo.getLikeId());
        assertNotNull(vo.getFavoriteId());
        assertEquals("一键三连成功", vo.getMessage());
        verify(rateLimiter).checkWindowLimit(
                RedisConstants.TRIPLE_RATE_LIMIT_KEY_PREFIX + "100001:200001",
                RedisConstants.TRIPLE_RATE_LIMIT_WINDOW,
                RedisConstants.TRIPLE_RATE_LIMIT_TTL,
                10L,
                "操作过于频繁，请稍后再试"
        );
    }

    @Test
    void idempotentlySkipsAlreadyCompletedItemsWithoutExtraWrites() {
        VideoLike existingLike = new VideoLike();
        existingLike.setLikeId(501L);
        Favorite existingFavorite = new Favorite();
        existingFavorite.setFavoriteId(601L);
        Coin existingCoin = new Coin();
        existingCoin.setCoinId(701L);

        when(videoLikeMapper.selectOne(ArgumentMatchers.<Wrapper<VideoLike>>any())).thenReturn(existingLike);
        when(favoriteMapper.selectOne(ArgumentMatchers.<Wrapper<Favorite>>any())).thenReturn(existingFavorite);
        when(coinMapper.selectOne(ArgumentMatchers.<Wrapper<Coin>>any())).thenReturn(existingCoin);

        TripleActionVO vo = tripleActionService.tripleAction(actionRequest(200001L, null));

        assertTrue(vo.isLiked());
        assertTrue(vo.isFavorited());
        assertTrue(vo.isCoined());
        assertEquals(501L, vo.getLikeId());
        assertEquals(601L, vo.getFavoriteId());
        verify(videoLikeMapper, never()).insert(any(VideoLike.class));
        verify(favoriteMapper, never()).insert(any(Favorite.class));
        verify(coinMapper, never()).insert(any(Coin.class));
        verify(userStatsMapper, never()).deductCoinCount(anyLong(), anyInt());
    }

    @Test
    void completesLikeAndFavoriteWhenCoinBalanceInsufficient() {
        when(videoLikeMapper.selectOne(ArgumentMatchers.<Wrapper<VideoLike>>any())).thenReturn(null);
        when(favoriteMapper.selectOne(ArgumentMatchers.<Wrapper<Favorite>>any())).thenReturn(null);
        when(coinMapper.selectOne(ArgumentMatchers.<Wrapper<Coin>>any())).thenReturn(null);
        when(videoLikeMapper.insert(any(VideoLike.class))).thenReturn(1);
        when(favoriteMapper.insert(any(Favorite.class))).thenReturn(1);
        when(videoStatsMapper.incrementLikeCount(200001L)).thenReturn(1);
        when(videoStatsMapper.incrementFavoriteCount(200001L)).thenReturn(1);
        when(coinMapper.insert(any(Coin.class))).thenReturn(1);
        when(userStatsMapper.deductCoinCount(100001L, 1)).thenReturn(0);

        TripleActionVO vo = tripleActionService.tripleAction(actionRequest(200001L, null));

        assertTrue(vo.isLiked());
        assertTrue(vo.isFavorited());
        assertFalse(vo.isCoined());
        assertEquals("硬币余额不足，已完成点赞和收藏", vo.getMessage());
        assertEquals(1, transactionOperations.createSavepointCount);
        assertEquals(1, transactionOperations.rollbackToSavepointCount);
        assertEquals(1, transactionOperations.releaseSavepointCount);
        verify(videoStatsMapper, never()).incrementCoinCount(anyLong(), anyInt());
    }

    @Test
    void handlesConcurrentDuplicateLikeFavoriteViaForUpdateAndSkipsUserStatsOnDuplicateCoin() {
        VideoLike racedLike = new VideoLike();
        racedLike.setLikeId(501L);
        Favorite racedFavorite = new Favorite();
        racedFavorite.setFavoriteId(601L);

        when(videoLikeMapper.selectOne(ArgumentMatchers.<Wrapper<VideoLike>>any())).thenReturn(null);
        when(favoriteMapper.selectOne(ArgumentMatchers.<Wrapper<Favorite>>any())).thenReturn(null);
        when(coinMapper.selectOne(ArgumentMatchers.<Wrapper<Coin>>any())).thenReturn(null);
        when(videoLikeMapper.insert(any(VideoLike.class))).thenThrow(new DuplicateKeyException("dup like"));
        when(favoriteMapper.insert(any(Favorite.class))).thenThrow(new DuplicateKeyException("dup fav"));
        when(coinMapper.insert(any(Coin.class))).thenThrow(new DuplicateKeyException("dup coin"));
        when(videoLikeMapper.selectByUserAndVideoForUpdate(100001L, 200001L)).thenReturn(racedLike);
        when(favoriteMapper.selectByUserAndVideoForUpdate(100001L, 200001L)).thenReturn(racedFavorite);

        TripleActionVO vo = tripleActionService.tripleAction(actionRequest(200001L, 100001L));

        assertTrue(vo.isLiked());
        assertTrue(vo.isFavorited());
        assertTrue(vo.isCoined());
        assertEquals(501L, vo.getLikeId());
        assertEquals(601L, vo.getFavoriteId());
        assertEquals(1, transactionOperations.rollbackToSavepointCount);
        assertEquals(1, transactionOperations.releaseSavepointCount);
        verify(videoLikeMapper).selectByUserAndVideoForUpdate(100001L, 200001L);
        verify(favoriteMapper).selectByUserAndVideoForUpdate(100001L, 200001L);
        verify(userStatsMapper, never()).deductCoinCount(anyLong(), anyInt());
        verify(userStatsMapper, never()).incrementCoinCount(anyLong(), anyInt());
        verify(videoStatsMapper, never()).incrementLikeCount(anyLong());
        verify(videoStatsMapper, never()).incrementFavoriteCount(anyLong());
        verify(videoStatsMapper, never()).incrementCoinCount(anyLong(), anyInt());
    }

    @Test
    void throwsSystemErrorWhenStatsMissingAndPropagatesRateLimitOutsideTransaction() {
        when(videoLikeMapper.selectOne(ArgumentMatchers.<Wrapper<VideoLike>>any())).thenReturn(null);
        when(videoLikeMapper.insert(any(VideoLike.class))).thenReturn(1);
        when(videoStatsMapper.incrementLikeCount(200001L)).thenReturn(0);

        BusinessException statsMissing = assertThrows(BusinessException.class,
                () -> tripleActionService.tripleAction(actionRequest(200001L, null)));
        assertEquals(ErrorCode.SYSTEM_ERROR.getCode(), statsMissing.getCode());
        assertEquals(1, transactionOperations.executeCount);

        doThrow(new BusinessException(ErrorCode.TOO_MANY_REQUESTS, "操作过于频繁"))
                .when(rateLimiter)
                .checkWindowLimit(anyString(), any(), any(), anyLong(), anyString());

        BusinessException limited = assertThrows(BusinessException.class,
                () -> tripleActionService.tripleAction(actionRequest(200001L, null)));
        assertEquals(ErrorCode.TOO_MANY_REQUESTS.getCode(), limited.getCode());
        assertEquals(1, transactionOperations.executeCount);
    }

    private VideoActionRequest actionRequest(Long videoId, Long userId) {
        VideoActionRequest request = new VideoActionRequest();
        request.setVideoId(videoId);
        request.setUserId(userId);
        return request;
    }

    private static class SavepointRecordingTransactionOperations implements TransactionOperations {

        int executeCount;
        int createSavepointCount;
        int rollbackToSavepointCount;
        int releaseSavepointCount;

        @Override
        public <T> T execute(TransactionCallback<T> action) {
            executeCount++;
            TransactionStatus status = new SimpleTransactionStatus() {
                @Override
                public Object createSavepoint() {
                    createSavepointCount++;
                    return new Object();
                }

                @Override
                public void rollbackToSavepoint(Object savepoint) {
                    rollbackToSavepointCount++;
                }

                @Override
                public void releaseSavepoint(Object savepoint) {
                    releaseSavepointCount++;
                }
            };
            return action.doInTransaction(status);
        }
    }
}
