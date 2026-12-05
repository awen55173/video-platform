package com.mos.video.controller;

import com.mos.testsupport.SliceTest;
import com.mos.common.ErrorCode;
import com.mos.common.GlobalExceptionHandler;
import com.mos.common.PageResult;
import com.mos.video.model.vo.CategoryVO;
import com.mos.video.model.vo.VideoCardVO;
import com.mos.video.model.vo.VideoDetailVO;
import com.mos.video.service.CategoryService;
import com.mos.video.service.VideoService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
@SliceTest
class VideoReadControllerTest {

    @Mock
    private CategoryService categoryService;

    @Mock
    private VideoService videoService;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(
                        new CategoryController(categoryService),
                        new VideoController(videoService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void shouldExposeCategoryVideoListDetailAndSubmitListEndpoints() throws Exception {
        when(categoryService.listCategories()).thenReturn(List.of(
                CategoryVO.builder().categoryId(7).categoryName("科技").sortOrder(70).build()));

        mockMvc.perform(get("/category/list"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data[0].categoryName").value("科技"));

        VideoCardVO card = VideoCardVO.builder()
                .videoId(200001L)
                .userId(100001L)
                .authorNickname("测试UP主")
                .title("演示视频")
                .build();
        PageResult<VideoCardVO> pageResult = PageResult.<VideoCardVO>builder()
                .current(1)
                .pageSize(10)
                .total(1L)
                .records(List.of(card))
                .build();
        when(videoService.listVideos(1, 10, 7)).thenReturn(pageResult);

        mockMvc.perform(get("/video/list")
                        .param("current", "1")
                        .param("pageSize", "10")
                        .param("categoryId", "7"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.records[0].title").value("演示视频"));

        VideoDetailVO detail = VideoDetailVO.builder()
                .videoId(200001L)
                .title("演示视频")
                .tags(List.of("Java"))
                .liked(true)
                .coined(false)
                .favorited(true)
                .likeId(300001L)
                .favoriteId(400001L)
                .build();
        when(videoService.getVideoDetail(200001L)).thenReturn(detail);

        mockMvc.perform(post("/video/detail")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"videoId\":200001}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.title").value("演示视频"))
                .andExpect(jsonPath("$.data.tags[0]").value("Java"))
                .andExpect(jsonPath("$.data.liked").value(true))
                .andExpect(jsonPath("$.data.coined").value(false))
                .andExpect(jsonPath("$.data.favorited").value(true))
                .andExpect(jsonPath("$.data.likeId").value(300001L))
                .andExpect(jsonPath("$.data.favoriteId").value(400001L));

        when(videoService.listSubmittedVideos(100001L, 1, 20)).thenReturn(pageResult);

        mockMvc.perform(get("/video/submit/list")
                        .param("userId", "100001"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.records[0].authorNickname").value("测试UP主"));

        verify(videoService).getVideoDetail(200001L);
    }

    @Test
    void shouldRejectInvalidDetailRequestBody() throws Exception {
        mockMvc.perform(post("/video/detail")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"videoId\":0}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(ErrorCode.PARAMS_ERROR.getCode()));
    }
}
