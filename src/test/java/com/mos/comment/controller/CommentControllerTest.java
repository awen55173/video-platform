package com.mos.comment.controller;

import com.mos.testsupport.SliceTest;
import com.mos.comment.model.dto.CreateCommentRequest;
import com.mos.comment.model.vo.CommentVO;
import com.mos.comment.service.CommentService;
import com.mos.common.ErrorCode;
import com.mos.common.GlobalExceptionHandler;
import com.mos.common.PageResult;
import com.mos.interaction.model.dto.CancelVideoActionRequest;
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
class CommentControllerTest {

    @Mock
    private CommentService commentService;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(new CommentController(commentService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void shouldHandleCreateDeleteAndListCommentEndpoints() throws Exception {
        CreateCommentRequest createReq = new CreateCommentRequest();
        createReq.setVideoId(200001L);
        createReq.setContent("好视频支持");

        CommentVO created = CommentVO.builder()
                .commentId(800001L)
                .videoId(200001L)
                .userId(100001L)
                .authorNickname("测试观众")
                .content("好视频支持")
                .replyCount(0)
                .replies(List.of())
                .build();
        when(commentService.createComment(eq(createReq))).thenReturn(created);

        mockMvc.perform(post("/video/create/comment")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"videoId\":200001,\"content\":\"好视频支持\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.content").value("好视频支持"))
                .andExpect(jsonPath("$.data.authorNickname").value("测试观众"));

        CancelVideoActionRequest deleteReq = new CancelVideoActionRequest();
        deleteReq.setId(800001L);
        deleteReq.setVideoId(200001L);
        when(commentService.deleteComment(eq(deleteReq))).thenReturn(true);

        mockMvc.perform(post("/video/delete/comment")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":800001,\"videoId\":200001}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data").value(true));

        PageResult<CommentVO> page = PageResult.<CommentVO>builder()
                .current(1)
                .pageSize(20)
                .total(1L)
                .records(List.of(created))
                .build();
        when(commentService.listComments(200001L, 1, 20)).thenReturn(page);

        mockMvc.perform(get("/video/comment/list")
                        .param("videoId", "200001"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.records[0].content").value("好视频支持"));

        verify(commentService).createComment(createReq);
        verify(commentService).deleteComment(deleteReq);
        verify(commentService).listComments(200001L, 1, 20);

        when(commentService.listReplies(200001L, 800001L, 2, 10)).thenReturn(page);
        mockMvc.perform(get("/video/comment/replies")
                        .param("videoId", "200001")
                        .param("rootId", "800001")
                        .param("current", "2")
                        .param("pageSize", "10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.records[0].content").value("好视频支持"));
        verify(commentService).listReplies(200001L, 800001L, 2, 10);
    }

    @Test
    void shouldRejectBlankOrInvalidCommentPayloads() throws Exception {
        mockMvc.perform(post("/video/create/comment")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"videoId\":200001,\"content\":\"   \"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(ErrorCode.PARAMS_ERROR.getCode()));

        mockMvc.perform(post("/video/delete/comment")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":0,\"videoId\":200001}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(ErrorCode.PARAMS_ERROR.getCode()));
    }
}
