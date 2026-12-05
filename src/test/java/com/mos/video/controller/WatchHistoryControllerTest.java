package com.mos.video.controller;

import com.mos.testsupport.SliceTest;
import com.mos.common.BusinessException;
import com.mos.common.ErrorCode;
import com.mos.common.GlobalExceptionHandler;
import com.mos.video.model.dto.WatchHistoryReportRequest;
import com.mos.video.model.vo.WatchHistoryItemVO;
import com.mos.video.model.vo.WatchHistoryPageVO;
import com.mos.video.service.WatchHistoryService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
@SliceTest
class WatchHistoryControllerTest {

    @Mock
    private WatchHistoryService watchHistoryService;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(new WatchHistoryController(watchHistoryService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void routesReportListDeleteOneAndClearHistoryEndpoints() throws Exception {
        mockMvc.perform(post("/history")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "videoId": 2001,
                                  "positionSeconds": 42.5
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        verify(watchHistoryService).reportProgress(any(WatchHistoryReportRequest.class));

        WatchHistoryPageVO pageVO = WatchHistoryPageVO.builder()
                .page(1)
                .pageSize(20)
                .hasMore(false)
                .items(List.of(WatchHistoryItemVO.builder()
                        .videoId(2001L)
                        .title("历史视频")
                        .positionSeconds(42.5)
                        .duration(120.0)
                        .build()))
                .build();
        when(watchHistoryService.listHistory(1, 20)).thenReturn(pageVO);

        mockMvc.perform(get("/history"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.items[0].videoId").value(2001))
                .andExpect(jsonPath("$.data.items[0].positionSeconds").value(42.5));

        mockMvc.perform(delete("/history/2001"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));
        verify(watchHistoryService).deleteHistoryItem(2001L);

        mockMvc.perform(delete("/history"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));
        verify(watchHistoryService).clearHistory();

        doThrow(new BusinessException(ErrorCode.PARAMS_ERROR, "播放进度超出视频时长"))
                .when(watchHistoryService).reportProgress(any(WatchHistoryReportRequest.class));
        mockMvc.perform(post("/history")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "videoId": 2001,
                                  "positionSeconds": 999.0
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(ErrorCode.PARAMS_ERROR.getCode()));
    }
}
