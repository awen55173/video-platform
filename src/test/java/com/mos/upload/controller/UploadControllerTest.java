package com.mos.upload.controller;

import com.mos.testsupport.SliceTest;
import com.mos.common.ErrorCode;
import com.mos.common.GlobalExceptionHandler;
import com.mos.upload.model.dto.StartUploadRequest;
import com.mos.upload.model.vo.MergeUploadVO;
import com.mos.upload.model.vo.PresignedChunkUploadVO;
import com.mos.upload.model.vo.UploadProgressVO;
import com.mos.upload.model.vo.UploadSessionVO;
import com.mos.upload.model.vo.UploadUrlsVO;
import com.mos.upload.service.UploadSessions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
@SliceTest
class UploadControllerTest {

    private static final String UPLOAD_ID = "550e8400-e29b-41d4-a716-446655440000";

    @Mock
    private UploadSessions uploadSessions;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(new UploadController(uploadSessions))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void shouldStartUploadAndValidateRequest() throws Exception {
        StartUploadRequest req = new StartUploadRequest();
        req.setFileHash("0123456789abcdef0123456789abcdef");
        req.setSizeBytes(5242880L);
        req.setFileType("mp4");

        UploadSessionVO vo = new UploadSessionVO(
                UPLOAD_ID,
                "UPLOADING",
                1,
                5242880L,
                5242880L,
                "mp4",
                null,
                LocalDateTime.of(2026, 12, 3, 5, 0, 0)
        );
        when(uploadSessions.start(eq(req))).thenReturn(vo);

        mockMvc.perform(post("/file/uploads")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fileHash\":\"0123456789abcdef0123456789abcdef\",\"sizeBytes\":5242880,\"fileType\":\"mp4\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.uploadId").value(UPLOAD_ID))
                .andExpect(jsonPath("$.data.status").value("UPLOADING"))
                .andExpect(jsonPath("$.data.chunkCount").value(1));

        mockMvc.perform(post("/file/uploads")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fileHash\":\"\",\"sizeBytes\":0,\"fileType\":\"\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(ErrorCode.PARAMS_ERROR.getCode()));
    }

    @Test
    void shouldFetchPresignedUrlsProgressAndMerge() throws Exception {
        PresignedChunkUploadVO chunkUrl = new PresignedChunkUploadVO(
                0,
                1024L,
                "http://127.0.0.1:9000/mos-upload",
                "uploads/" + UPLOAD_ID + "/chunks/0",
                Map.of("key", "uploads/" + UPLOAD_ID + "/chunks/0", "policy", "p"),
                Instant.parse("2026-12-02T05:15:00Z")
        );
        when(uploadSessions.getPresignedUrls(UPLOAD_ID, 0, null))
                .thenReturn(new UploadUrlsVO(UPLOAD_ID, 1, 0, 32, List.of(chunkUrl)));
        when(uploadSessions.getPresignedUrls(UPLOAD_ID, 2, 10))
                .thenReturn(new UploadUrlsVO(UPLOAD_ID, 1, 2, 10, List.of()));
        when(uploadSessions.getProgress(UPLOAD_ID))
                .thenReturn(new UploadProgressVO(UPLOAD_ID, "UPLOADING", 1, List.of(0), null));
        when(uploadSessions.merge(UPLOAD_ID))
                .thenReturn(new MergeUploadVO(UPLOAD_ID, "COMPLETE", "/media/upload_" + UPLOAD_ID + "_1.mp4", 1024L, "mp4"));

        mockMvc.perform(get("/file/uploads/{uploadId}/urls", UPLOAD_ID))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.limit").value(32))
                .andExpect(jsonPath("$.data.urls[0].chunkIndex").value(0));

        mockMvc.perform(get("/file/uploads/{uploadId}/urls", UPLOAD_ID)
                        .param("offset", "2")
                        .param("limit", "10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.offset").value(2))
                .andExpect(jsonPath("$.data.limit").value(10));

        mockMvc.perform(get("/file/uploads/{uploadId}/progress", UPLOAD_ID))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.uploadedChunks[0]").value(0));

        mockMvc.perform(post("/file/uploads/{uploadId}/merge", UPLOAD_ID))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.status").value("COMPLETE"))
                .andExpect(jsonPath("$.data.fileUrl").value("/media/upload_" + UPLOAD_ID + "_1.mp4"));

        verify(uploadSessions).getPresignedUrls(UPLOAD_ID, 0, null);
        verify(uploadSessions).getPresignedUrls(UPLOAD_ID, 2, 10);
        verify(uploadSessions).getProgress(UPLOAD_ID);
        verify(uploadSessions).merge(UPLOAD_ID);
    }
}
