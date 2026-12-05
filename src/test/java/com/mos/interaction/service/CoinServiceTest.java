package com.mos.interaction.service;

import com.mos.testsupport.UnitTest;
import com.mos.common.BusinessException;
import com.mos.common.ErrorCode;
import com.mos.common.RedisConstants;
import com.mos.infra.IdGenerator;
import com.mos.infra.RateLimiter;
import com.mos.interaction.model.dto.VideoActionRequest;
import com.mos.interaction.model.entity.Coin;
import com.mos.interaction.repository.CoinMapper;
import com.mos.interaction.service.impl.CoinServiceImpl;
import com.mos.security.CurrentUser;
import com.mos.user.repository.UserStatsMapper;
import com.mos.video.model.entity.Video;
import com.mos.video.repository.VideoStatsMapper;
import com.mos.video.service.VideoLookup;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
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
class CoinServiceTest {

    @Mock
    private CoinMapper coinMapper;

    @Mock
    private UserStatsMapper userStatsMapper;

    @Mock
    private VideoStatsMapper videoStatsMapper;

    @Mock
    private VideoLookup videoLookup;

    @Mock
    private RateLimiter rateLimiter;

    private TransactionOperations transactionOperations;

    private CoinService coinService;

    @BeforeEach
    void setUp() {
        transactionOperations = spy(TransactionOperations.withoutTransaction());
        coinService = new CoinServiceImpl(
                coinMapper, userStatsMapper, videoStatsMapper, videoLookup,
                new IdGenerator(1, 1), rateLimiter, transactionOperations, 10L);
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setAttribute(CurrentUser.REQUEST_USER_ID_ATTR, 100001L);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

    @AfterEach
    void tearDown() {
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    void coinVideoInsertsRecordDeductsUserBalanceAndIncrementsVideoStats() {
        Video published = new Video();
        published.setVideoId(200001L);
        when(videoLookup.requirePublished(200001L)).thenReturn(published);
        when(coinMapper.insert(any(Coin.class))).thenReturn(1);
        when(userStatsMapper.deductCoinCount(100001L, 1)).thenReturn(1);
        when(videoStatsMapper.incrementCoinCount(200001L, 1)).thenReturn(1);

        assertTrue(coinService.coinVideo(actionRequest(200001L, 100001L)));

        ArgumentCaptor<Coin> coinCaptor = ArgumentCaptor.forClass(Coin.class);
        verify(coinMapper).insert(coinCaptor.capture());
        assertEquals(100001L, coinCaptor.getValue().getUserId());
        assertEquals(200001L, coinCaptor.getValue().getVideoId());
        assertEquals(1, coinCaptor.getValue().getAmount());
        verify(rateLimiter).checkWindowLimit(
                RedisConstants.COIN_RATE_LIMIT_KEY_PREFIX + "100001:200001",
                RedisConstants.COIN_RATE_LIMIT_WINDOW,
                RedisConstants.COIN_RATE_LIMIT_TTL,
                10L,
                "操作过于频繁，请稍后再试"
        );
        verify(userStatsMapper).deductCoinCount(100001L, 1);
        verify(videoStatsMapper).incrementCoinCount(200001L, 1);
    }

    @Test
    void coinVideoMapsDuplicateKeyToConflictWithoutTouchingCounters() {
        when(coinMapper.insert(any(Coin.class))).thenThrow(new DuplicateKeyException("duplicate"));

        BusinessException ex = assertThrows(BusinessException.class,
                () -> coinService.coinVideo(actionRequest(200001L, null)));

        assertEquals(ErrorCode.CONFLICT_ERROR.getCode(), ex.getCode());
        verify(userStatsMapper, never()).deductCoinCount(anyLong(), anyInt());
        verify(videoStatsMapper, never()).incrementCoinCount(anyLong(), anyInt());
    }

    @Test
    void coinVideoThrowsOperationErrorWhenBalanceInsufficient() {
        when(coinMapper.insert(any(Coin.class))).thenReturn(1);
        when(userStatsMapper.deductCoinCount(100001L, 1)).thenReturn(0);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> coinService.coinVideo(actionRequest(200001L, null)));

        assertEquals(ErrorCode.OPERATION_ERROR.getCode(), ex.getCode());
        assertEquals("硬币余额不足", ex.getMessage());
        verify(videoStatsMapper, never()).incrementCoinCount(anyLong(), anyInt());
    }

    @Test
    void coinVideoThrowsSystemErrorWhenStatsMissingAndPropagatesRateLimit() {
        when(coinMapper.insert(any(Coin.class))).thenReturn(1);
        when(userStatsMapper.deductCoinCount(100001L, 1)).thenReturn(1);
        when(videoStatsMapper.incrementCoinCount(200001L, 1)).thenReturn(0);

        BusinessException statsMissing = assertThrows(BusinessException.class,
                () -> coinService.coinVideo(actionRequest(200001L, null)));
        assertEquals(ErrorCode.SYSTEM_ERROR.getCode(), statsMissing.getCode());

        doThrow(new BusinessException(ErrorCode.TOO_MANY_REQUESTS, "操作过于频繁"))
                .when(rateLimiter)
                .checkWindowLimit(anyString(), any(), any(), anyLong(), anyString());

        BusinessException limited = assertThrows(BusinessException.class,
                () -> coinService.coinVideo(actionRequest(200001L, null)));
        assertEquals(ErrorCode.TOO_MANY_REQUESTS.getCode(), limited.getCode());
        verify(transactionOperations, times(1)).execute(any());
    }

    private VideoActionRequest actionRequest(Long videoId, Long userId) {
        VideoActionRequest request = new VideoActionRequest();
        request.setVideoId(videoId);
        request.setUserId(userId);
        return request;
    }
}
