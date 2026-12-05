package com.mos.interaction.controller;

import com.mos.testsupport.SliceTest;
import com.mos.common.ErrorCode;
import com.mos.common.GlobalExceptionHandler;
import com.mos.interaction.model.dto.FeedbackReactionRequest;
import com.mos.interaction.model.vo.FeedbackReactionVO;
import com.mos.interaction.service.FeedbackReactionService;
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
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
@SliceTest
class FeedbackReactionControllerTest {

    @Mock
    private FeedbackReactionService feedbackReactionService;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(new FeedbackReactionController(feedbackReactionService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void routesPutAndGetFeedbackReactionsEndpoints() throws Exception {
        when(feedbackReactionService.setReaction(any(FeedbackReactionRequest.class)))
                .thenReturn(FeedbackReactionVO.builder()
                        .source("COMMENT")
                        .itemId(3001L)
                        .likeCount(5L)
                        .liked(true)
                        .build());

        mockMvc.perform(put("/feedback/reactions")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "source": "COMMENT",
                                  "itemId": 3001,
                                  "liked": true
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.itemId").value(3001))
                .andExpect(jsonPath("$.data.likeCount").value(5))
                .andExpect(jsonPath("$.data.liked").value(true));

        verify(feedbackReactionService).setReaction(any(FeedbackReactionRequest.class));

        when(feedbackReactionService.getReactions("BULLET", List.of(4001L, 4002L)))
                .thenReturn(List.of(
                        FeedbackReactionVO.builder().source("BULLET").itemId(4001L).likeCount(3L).liked(true).build(),
                        FeedbackReactionVO.builder().source("BULLET").itemId(4002L).likeCount(0L).liked(false).build()
                ));

        mockMvc.perform(get("/feedback/reactions")
                        .param("source", "BULLET")
                        .param("itemIds", "4001", "4002"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data[0].itemId").value(4001))
                .andExpect(jsonPath("$.data[0].likeCount").value(3))
                .andExpect(jsonPath("$.data[1].liked").value(false));

        mockMvc.perform(put("/feedback/reactions")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(ErrorCode.PARAMS_ERROR.getCode()));
    }
}
