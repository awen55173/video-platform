package com.mos.interaction.controller;

import com.mos.common.ErrorCode;
import com.mos.common.GlobalExceptionHandler;
import com.mos.interaction.model.dto.CancelVideoActionRequest;
import com.mos.interaction.model.dto.VideoActionRequest;
import com.mos.interaction.service.CoinService;
import com.mos.interaction.service.FavoriteService;
import com.mos.interaction.service.LikeService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
class InteractionControllerTest {

    @Mock
    private LikeService likeService;

    @Mock
    private CoinService coinService;

    @Mock
    private FavoriteService favoriteService;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(new InteractionController(likeService, coinService, favoriteService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void shouldHandleLikeAndCancelLikeRequests() throws Exception {
        VideoActionRequest likeReq = new VideoActionRequest();
        likeReq.setVideoId(200001L);
        likeReq.setUserId(100001L);
        when(likeService.likeVideo(eq(likeReq))).thenReturn(900001L);

        mockMvc.perform(post("/video/like")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"videoId\":200001,\"userId\":100001}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data").value(900001L));

        CancelVideoActionRequest cancelReq = new CancelVideoActionRequest();
        cancelReq.setId(900001L);
        cancelReq.setVideoId(200001L);
        when(likeService.cancelLikeVideo(eq(cancelReq))).thenReturn(true);

        mockMvc.perform(post("/video/cancel/like")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":900001,\"videoId\":200001}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data").value(true));

        verify(likeService).likeVideo(likeReq);
        verify(likeService).cancelLikeVideo(cancelReq);
    }

    @Test
    void shouldHandleFavoriteAndCancelFavoriteRequests() throws Exception {
        VideoActionRequest favoriteReq = new VideoActionRequest();
        favoriteReq.setVideoId(200001L);
        favoriteReq.setUserId(100001L);
        when(favoriteService.favoriteVideo(eq(favoriteReq))).thenReturn(910001L);

        mockMvc.perform(post("/video/favorite")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"videoId\":200001,\"userId\":100001}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data").value(910001L));

        CancelVideoActionRequest cancelReq = new CancelVideoActionRequest();
        cancelReq.setId(910001L);
        cancelReq.setVideoId(200001L);
        when(favoriteService.cancelFavoriteVideo(eq(cancelReq))).thenReturn(true);

        mockMvc.perform(post("/video/cancel/favorite")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":910001,\"videoId\":200001}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data").value(true));

        verify(favoriteService).favoriteVideo(favoriteReq);
        verify(favoriteService).cancelFavoriteVideo(cancelReq);
    }

    @Test
    void shouldHandleCoinRequestAndValidatePayload() throws Exception {
        VideoActionRequest coinReq = new VideoActionRequest();
        coinReq.setVideoId(200001L);
        coinReq.setUserId(100001L);
        when(coinService.coinVideo(eq(coinReq))).thenReturn(true);

        mockMvc.perform(post("/video/coin")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"videoId\":200001,\"userId\":100001}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data").value(true));

        verify(coinService).coinVideo(coinReq);

        mockMvc.perform(post("/video/coin")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"videoId\":0}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(ErrorCode.PARAMS_ERROR.getCode()));
    }

    @Test
    void shouldRejectInvalidActionPayloadsWithParamsError() throws Exception {
        mockMvc.perform(post("/video/like")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"videoId\":0}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(ErrorCode.PARAMS_ERROR.getCode()));

        mockMvc.perform(post("/video/cancel/like")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":-1,\"videoId\":200001}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(ErrorCode.PARAMS_ERROR.getCode()));

        mockMvc.perform(post("/video/favorite")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"videoId\":0}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(ErrorCode.PARAMS_ERROR.getCode()));

        mockMvc.perform(post("/video/cancel/favorite")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":-1,\"videoId\":200001}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(ErrorCode.PARAMS_ERROR.getCode()));
    }
}
