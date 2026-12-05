package com.mos.search.controller;

import com.mos.testsupport.SliceTest;
import com.mos.common.BusinessException;
import com.mos.common.ErrorCode;
import com.mos.common.GlobalExceptionHandler;
import com.mos.search.model.vo.SearchRebuildResultVO;
import com.mos.search.service.SearchIndexRebuildService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
@SliceTest
class SearchAdminControllerTest {

    @Mock
    private SearchIndexRebuildService rebuildService;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(new SearchAdminController(rebuildService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void handlesRebuildEndpointAndPropagatesAdminAuthErrors() throws Exception {
        SearchRebuildResultVO vo = new SearchRebuildResultVO(
                "mos_video_20261205140000000", 120L,
                "mos_user_20261205140000000", 35L,
                210L
        );
        when(rebuildService.rebuildAllAsAdmin())
                .thenReturn(vo)
                .thenThrow(new BusinessException(ErrorCode.NO_AUTH_ERROR, "仅管理员可执行索引全量重建"));

        mockMvc.perform(post("/admin/search/rebuild"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.videoTargetIndex").value("mos_video_20261205140000000"))
                .andExpect(jsonPath("$.data.videoIndexedCount").value(120))
                .andExpect(jsonPath("$.data.userTargetIndex").value("mos_user_20261205140000000"))
                .andExpect(jsonPath("$.data.userIndexedCount").value(35));

        mockMvc.perform(post("/admin/search/rebuild"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(ErrorCode.NO_AUTH_ERROR.getCode()));
    }
}
