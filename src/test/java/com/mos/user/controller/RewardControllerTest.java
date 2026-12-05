package com.mos.user.controller;

import com.mos.testsupport.SliceTest;
import com.mos.common.GlobalExceptionHandler;
import com.mos.user.model.vo.DailyOnlineRewardVO;
import com.mos.user.service.DailyOnlineRewardService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.LocalDate;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
@SliceTest
class RewardControllerTest {

    @Mock
    private DailyOnlineRewardService dailyOnlineRewardService;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(new RewardController(dailyOnlineRewardService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void routesDailyOnlineRewardEndpoint() throws Exception {
        when(dailyOnlineRewardService.claimDailyReward()).thenReturn(DailyOnlineRewardVO.builder()
                .awarded(true)
                .rewardCoins(1)
                .rewardDate(LocalDate.of(2026, 12, 5))
                .coinCount(11L)
                .build());

        mockMvc.perform(post("/reward/online"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.awarded").value(true))
                .andExpect(jsonPath("$.data.rewardCoins").value(1))
                .andExpect(jsonPath("$.data.coinCount").value(11));

        verify(dailyOnlineRewardService).claimDailyReward();
    }
}
