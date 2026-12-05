package com.mos.creator.controller;

import com.mos.common.BusinessException;
import com.mos.common.ErrorCode;
import com.mos.common.GlobalExceptionHandler;
import com.mos.creator.model.vo.CreatorPageVO;
import com.mos.creator.model.vo.CreatorVideoItemVO;
import com.mos.creator.service.CreatorWorkspaceService;
import com.mos.video.model.enums.VideoStatus;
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
class CreatorWorkspaceControllerTest {

    @Mock
    private CreatorWorkspaceService creatorWorkspaceService;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(new CreatorWorkspaceController(creatorWorkspaceService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void routesCreatorVideosWithDefaultsAndCustomPaging() throws Exception {
        CreatorPageVO<CreatorVideoItemVO> customPage = CreatorPageVO.<CreatorVideoItemVO>builder()
                .page(2)
                .pageSize(10)
                .hasMore(true)
                .items(List.of(CreatorVideoItemVO.builder()
                        .videoId(2001L)
                        .categoryId(1)
                        .title("创作者稿件")
                        .status(VideoStatus.PUBLISHED.getCode())
                        .statusLabel(VideoStatus.PUBLISHED.getLabel())
                        .viewCount(120L)
                        .bulletCount(15L)
                        .build()))
                .build();
        when(creatorWorkspaceService.listVideos(2, 10)).thenReturn(customPage);

        mockMvc.perform(get("/creator/videos")
                        .param("page", "2")
                        .param("pageSize", "10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.page").value(2))
                .andExpect(jsonPath("$.data.pageSize").value(10))
                .andExpect(jsonPath("$.data.hasMore").value(true))
                .andExpect(jsonPath("$.data.items[0].videoId").value(2001))
                .andExpect(jsonPath("$.data.items[0].statusLabel").value("已发布"));

        CreatorPageVO<CreatorVideoItemVO> defaultPage = CreatorPageVO.<CreatorVideoItemVO>builder()
                .page(1)
                .pageSize(20)
                .hasMore(false)
                .items(List.of())
                .build();
        when(creatorWorkspaceService.listVideos(1, 20)).thenReturn(defaultPage);

        mockMvc.perform(get("/creator/videos"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.page").value(1))
                .andExpect(jsonPath("$.data.pageSize").value(20))
                .andExpect(jsonPath("$.data.hasMore").value(false));

        verify(creatorWorkspaceService).listVideos(2, 10);
        verify(creatorWorkspaceService).listVideos(1, 20);
    }

    @Test
    void translatesBusinessValidationFailure() throws Exception {
        when(creatorWorkspaceService.listVideos(0, 20))
                .thenThrow(new BusinessException(ErrorCode.PARAMS_ERROR, "页码非法"));

        mockMvc.perform(get("/creator/videos").param("page", "0"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(ErrorCode.PARAMS_ERROR.getCode()));
    }
}
