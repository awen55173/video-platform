package com.mos.user.controller;

import com.mos.testsupport.SliceTest;
import com.mos.common.ErrorCode;
import com.mos.common.GlobalExceptionHandler;
import com.mos.common.PageResult;
import com.mos.user.model.dto.FollowRequest;
import com.mos.user.model.vo.UserProfileVO;
import com.mos.user.service.FollowService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;

import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
@SliceTest
class FollowControllerTest {

    @Mock
    private FollowService followService;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(new FollowController(followService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void shouldHandleFollowCancelFocusAndFansEndpoints() throws Exception {
        FollowRequest req = new FollowRequest();
        req.setFolloweeId(100002L);
        when(followService.follow(eq(req))).thenReturn(true);
        when(followService.cancelFollow(eq(req))).thenReturn(true);

        mockMvc.perform(post("/follow")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"followeeId\":100002}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data").value(true));

        mockMvc.perform(post("/follow/cancel")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"followeeId\":100002}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data").value(true));

        PageResult<UserProfileVO> page = PageResult.<UserProfileVO>builder()
                .current(1)
                .pageSize(20)
                .total(1L)
                .records(List.of(UserProfileVO.builder().userId(100002L).nickname("测试UP主").build()))
                .build();
        when(followService.listFocus(100001L, 1, 20)).thenReturn(page);
        when(followService.listFans(100002L, 1, 20)).thenReturn(page);

        mockMvc.perform(get("/user/focus/list").param("userId", "100001"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.records[0].nickname").value("测试UP主"));

        mockMvc.perform(get("/user/fans/list").param("userId", "100002"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.records[0].nickname").value("测试UP主"));

        verify(followService).follow(req);
        verify(followService).cancelFollow(req);
        verify(followService).listFocus(100001L, 1, 20);
        verify(followService).listFans(100002L, 1, 20);
    }

    @Test
    void shouldRejectInvalidFollowRequest() throws Exception {
        mockMvc.perform(post("/follow")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"followeeId\":0}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(ErrorCode.PARAMS_ERROR.getCode()));
    }
}
