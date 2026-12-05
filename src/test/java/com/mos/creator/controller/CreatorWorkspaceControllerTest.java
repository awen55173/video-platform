package com.mos.creator.controller;

import com.mos.testsupport.SliceTest;
import com.mos.common.BusinessException;
import com.mos.common.ErrorCode;
import com.mos.common.GlobalExceptionHandler;
import com.mos.creator.model.dto.CreatorVideoEditRequest;
import com.mos.creator.model.dto.CreatorVideoStatusRequest;
import com.mos.creator.model.vo.CreatorFeedbackItemVO;
import com.mos.creator.model.vo.CreatorPageVO;
import com.mos.creator.model.vo.CreatorVideoItemVO;
import com.mos.creator.service.CreatorFeedbackService;
import com.mos.creator.service.CreatorWorkspaceService;
import com.mos.video.model.enums.VideoStatus;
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
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
@SliceTest
class CreatorWorkspaceControllerTest {

    @Mock
    private CreatorWorkspaceService creatorWorkspaceService;

    @Mock
    private CreatorFeedbackService creatorFeedbackService;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(
                        new CreatorWorkspaceController(creatorWorkspaceService, creatorFeedbackService))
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

    @Test
    void routesPatchEditVideoAndMapsConflictAndValidationErrors() throws Exception {
        CreatorVideoItemVO updated = CreatorVideoItemVO.builder()
                .videoId(2001L)
                .title("新标题")
                .description("新简介")
                .status(VideoStatus.PENDING_REVIEW.getCode())
                .statusLabel(VideoStatus.PENDING_REVIEW.getLabel())
                .build();
        when(creatorWorkspaceService.editVideo(eq(2001L), any(CreatorVideoEditRequest.class))).thenReturn(updated);

        mockMvc.perform(patch("/creator/videos/2001")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "title": "新标题",
                                  "description": "新简介",
                                  "expectedTitle": "旧标题",
                                  "expectedDescription": "旧简介"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.videoId").value(2001))
                .andExpect(jsonPath("$.data.title").value("新标题"))
                .andExpect(jsonPath("$.data.status").value(1));

        verify(creatorWorkspaceService).editVideo(eq(2001L), any(CreatorVideoEditRequest.class));

        when(creatorWorkspaceService.editVideo(eq(2002L), any(CreatorVideoEditRequest.class)))
                .thenThrow(new BusinessException(ErrorCode.CONFLICT_ERROR, "稿件已更新，请刷新后编辑"));

        mockMvc.perform(patch("/creator/videos/2002")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "title": "标签页B",
                                  "description": "简介",
                                  "expectedTitle": "旧标题",
                                  "expectedDescription": ""
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(ErrorCode.CONFLICT_ERROR.getCode()))
                .andExpect(jsonPath("$.message").value("稿件已更新，请刷新后编辑"));

        mockMvc.perform(patch("/creator/videos/2001")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "title": " ",
                                  "expectedTitle": "旧标题",
                                  "expectedDescription": ""
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(ErrorCode.PARAMS_ERROR.getCode()));
    }

    @Test
    void routesPutVideoStatusAndDeleteVideoEndpoints() throws Exception {
        CreatorVideoItemVO offlined = CreatorVideoItemVO.builder()
                .videoId(2001L)
                .status(VideoStatus.OFFLINE.getCode())
                .statusLabel(VideoStatus.OFFLINE.getLabel())
                .build();
        when(creatorWorkspaceService.updateVideoStatus(eq(2001L), any(CreatorVideoStatusRequest.class)))
                .thenReturn(offlined);

        mockMvc.perform(put("/creator/videos/2001/status")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "expectedStatus": 2,
                                  "targetStatus": 0
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.videoId").value(2001))
                .andExpect(jsonPath("$.data.status").value(0))
                .andExpect(jsonPath("$.data.statusLabel").value("已下架"));

        verify(creatorWorkspaceService).updateVideoStatus(eq(2001L), any(CreatorVideoStatusRequest.class));

        when(creatorWorkspaceService.updateVideoStatus(eq(2002L), any(CreatorVideoStatusRequest.class)))
                .thenThrow(new BusinessException(ErrorCode.CONFLICT_ERROR, "稿件状态已变更，请刷新后重试"));

        mockMvc.perform(put("/creator/videos/2002/status")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "expectedStatus": 2,
                                  "targetStatus": 0
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(ErrorCode.CONFLICT_ERROR.getCode()));

        mockMvc.perform(put("/creator/videos/2001/status")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(ErrorCode.PARAMS_ERROR.getCode()));

        mockMvc.perform(delete("/creator/videos/2001"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        verify(creatorWorkspaceService).deleteVideo(2001L);
    }

    @Test
    void routesCreatorFeedbackListAndDeleteEndpoints() throws Exception {
        CreatorPageVO<CreatorFeedbackItemVO> feedbackPage = CreatorPageVO.<CreatorFeedbackItemVO>builder()
                .page(1)
                .pageSize(20)
                .hasMore(false)
                .items(List.of(CreatorFeedbackItemVO.builder()
                        .source("DANMAKU")
                        .itemId(4001L)
                        .videoId(2001L)
                        .content("高能弹幕")
                        .build()))
                .build();
        when(creatorFeedbackService.listFeedback("DANMAKU", 1, 20)).thenReturn(feedbackPage);

        mockMvc.perform(get("/creator/feedback").param("source", "DANMAKU"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.items[0].itemId").value(4001))
                .andExpect(jsonPath("$.data.items[0].source").value("DANMAKU"));

        mockMvc.perform(delete("/creator/feedback/DANMAKU/4001"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        verify(creatorFeedbackService).deleteFeedback("DANMAKU", 4001L);
    }
}
