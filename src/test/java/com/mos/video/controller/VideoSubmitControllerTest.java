package com.mos.video.controller;

import com.mos.testsupport.SliceTest;
import com.mos.common.ErrorCode;
import com.mos.common.GlobalExceptionHandler;
import com.mos.video.model.dto.VideoSubmitRequest;
import com.mos.video.model.vo.VideoSubmitVO;
import com.mos.video.service.VideoSubmitService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
@SliceTest
class VideoSubmitControllerTest {

    @Mock
    private VideoSubmitService videoSubmitService;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(new VideoSubmitController(videoSubmitService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void shouldBindMultipartFormAndCoverFile() throws Exception {
        MockMultipartFile cover = new MockMultipartFile(
                "cover",
                "cover.png",
                "image/png",
                new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A}
        );

        VideoSubmitVO vo = new VideoSubmitVO(
                200100L,
                "测试投稿视频",
                "/media/upload_abc_1.mp4",
                "/media/cover_300100.png",
                2,
                LocalDateTime.of(2026, 12, 2, 6, 40, 0)
        );
        when(videoSubmitService.submitVideo(any(VideoSubmitRequest.class), any())).thenReturn(vo);

        mockMvc.perform(multipart("/video/submit")
                        .file(cover)
                        .param("fileUrl", "/media/upload_abc_1.mp4")
                        .param("title", "测试投稿视频")
                        .param("categoryId", "7")
                        .param("description", "视频简介")
                        .param("tags", "Java", "SpringBoot")
                        .param("type", "0")
                        .param("duration", "125.5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.videoId").value(200100L))
                .andExpect(jsonPath("$.data.coverUrl").value("/media/cover_300100.png"))
                .andExpect(jsonPath("$.data.status").value(2));

        ArgumentCaptor<VideoSubmitRequest> reqCaptor = ArgumentCaptor.forClass(VideoSubmitRequest.class);
        ArgumentCaptor<MockMultipartFile> coverCaptor = ArgumentCaptor.forClass(MockMultipartFile.class);
        verify(videoSubmitService).submitVideo(reqCaptor.capture(), coverCaptor.capture());

        VideoSubmitRequest bound = reqCaptor.getValue();
        assertEquals("/media/upload_abc_1.mp4", bound.getFileUrl());
        assertEquals("测试投稿视频", bound.getTitle());
        assertEquals(7, bound.getCategoryId());
        assertEquals("视频简介", bound.getDescription());
        assertEquals(List.of("Java", "SpringBoot"), bound.getTags());
        assertEquals(0, bound.getType());
        assertEquals(125.5, bound.getDuration());
        assertNotNull(coverCaptor.getValue());
        assertEquals("cover.png", coverCaptor.getValue().getOriginalFilename());
    }

    @Test
    void shouldRejectMissingRequiredFormFields() throws Exception {
        mockMvc.perform(multipart("/video/submit")
                        .param("fileUrl", "")
                        .param("title", "")
                        .param("categoryId", "0"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(ErrorCode.PARAMS_ERROR.getCode()));

        verifyNoInteractions(videoSubmitService);
    }
}
