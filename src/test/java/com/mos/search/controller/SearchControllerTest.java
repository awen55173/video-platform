package com.mos.search.controller;

import com.mos.testsupport.SliceTest;
import com.mos.common.BusinessException;
import com.mos.common.ErrorCode;
import com.mos.common.GlobalExceptionHandler;
import com.mos.common.PageResult;
import com.mos.search.model.vo.UserSearchVO;
import com.mos.search.model.vo.VideoSearchVO;
import com.mos.search.service.SearchService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
@SliceTest
class SearchControllerTest {

    @Mock
    private SearchService searchService;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(new SearchController(searchService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void routesVideoAndUserSearchEndpointsWithDefaultsAndCustomPaging() throws Exception {
        PageResult<VideoSearchVO> videoPage = PageResult.<VideoSearchVO>builder()
                .current(1)
                .pageSize(20)
                .total(1L)
                .records(List.of(new VideoSearchVO(
                        2001L, 1001L, "测试UP", "高能弹幕视频", "简介",
                        List.of("弹幕"), "/media/c.png", 65.0, 120L, 15L, null)))
                .build();
        when(searchService.searchVideos("弹幕", 1, 20)).thenReturn(videoPage);

        mockMvc.perform(get("/search/video")
                        .param("keyword", "弹幕"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.records[0].videoId").value(2001))
                .andExpect(jsonPath("$.data.records[0].title").value("高能弹幕视频"));

        PageResult<UserSearchVO> userPage = PageResult.<UserSearchVO>builder()
                .current(2)
                .pageSize(10)
                .total(12L)
                .records(List.of(new UserSearchVO(1001L, "测试UP", "/media/a.png", "创作者", 88L, 3L)))
                .build();
        when(searchService.searchUsers("测试", 2, 10)).thenReturn(userPage);

        mockMvc.perform(get("/search/user")
                        .param("keyword", "测试")
                        .param("current", "2")
                        .param("pageSize", "10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.total").value(12))
                .andExpect(jsonPath("$.data.records[0].nickname").value("测试UP"));

        verify(searchService).searchVideos("弹幕", 1, 20);
        verify(searchService).searchUsers("测试", 2, 10);

        when(searchService.searchVideos("   ", 1, 20))
                .thenThrow(new BusinessException(ErrorCode.PARAMS_ERROR, "搜索关键词不能为空"));
        mockMvc.perform(get("/search/video")
                        .param("keyword", "   "))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(ErrorCode.PARAMS_ERROR.getCode()));
    }
}
