package com.mos.security;

import com.mos.testsupport.SliceTest;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mos.common.BaseResponse;
import com.mos.common.ErrorCode;
import com.mos.common.GlobalExceptionHandler;
import com.mos.common.ResultUtils;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Optional;

import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
@SliceTest
class AuthInterceptorTest {

    @Mock
    private SessionAuthentication sessionAuthentication;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        AuthInterceptor interceptor = new AuthInterceptor(sessionAuthentication, new ObjectMapper());
        mockMvc = MockMvcBuilders.standaloneSetup(
                        new ProtectedTestController(),
                        new OptionalAuthTestController(),
                        new FeedbackReactionsAuthTestController())
                .addInterceptors(interceptor)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void shouldAllowAuthenticatedRequestAndExposeCurrentUser() throws Exception {
        when(sessionAuthentication.authenticate("Bearer valid-token")).thenReturn(Optional.of(100001L));

        mockMvc.perform(get("/protected/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer valid-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data").value(100001L));
    }

    @Test
    void shouldRejectMissingOrInvalidTokenAndClearDirtyAttribute() throws Exception {
        when(sessionAuthentication.authenticate(null)).thenReturn(Optional.empty());

        mockMvc.perform(get("/protected/me")
                        .requestAttr(CurrentUser.REQUEST_USER_ID_ATTR, 999999L))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(ErrorCode.NOT_LOGIN_ERROR.getCode()))
                .andExpect(jsonPath("$.message").value(ErrorCode.NOT_LOGIN_ERROR.getMessage()));
    }

    @Test
    void shouldAllowOptionsPreflightWithoutAuthentication() throws Exception {
        mockMvc.perform(options("/protected/me"))
                .andExpect(status().isOk());
    }

    @Test
    void shouldRejectMismatchedSuppliedUserIdWithNoAuthError() throws Exception {
        when(sessionAuthentication.authenticate("Bearer valid-token")).thenReturn(Optional.of(100001L));

        mockMvc.perform(get("/protected/match")
                        .param("userId", "100002")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer valid-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(ErrorCode.NO_AUTH_ERROR.getCode()));
    }

    @Test
    void shouldAllowOptionalAuthPathsWithOrWithoutTokenAndStripContextPath() throws Exception {
        when(sessionAuthentication.authenticate("Bearer valid-token")).thenReturn(Optional.of(100001L));
        lenient().when(sessionAuthentication.authenticate(null)).thenReturn(Optional.empty());
        when(sessionAuthentication.authenticate("Bearer expired-token")).thenReturn(Optional.empty());

        mockMvc.perform(get("/video/detail")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer valid-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data").value(100001L));

        mockMvc.perform(get("/video/detail")
                        .requestAttr(CurrentUser.REQUEST_USER_ID_ATTR, 999999L))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data").value(-1L));

        mockMvc.perform(get("/video/detail/200001")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer expired-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data").value(-1L));

        mockMvc.perform(get("/api/video/detail")
                        .contextPath("/api"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data").value(-1L));
    }

    @Test
    void shouldAllowGuestGetFeedbackReactionsWhileEnforcingAuthOnPut() throws Exception {
        when(sessionAuthentication.authenticate("Bearer valid-token")).thenReturn(Optional.of(100001L));
        lenient().when(sessionAuthentication.authenticate(null)).thenReturn(Optional.empty());

        mockMvc.perform(get("/feedback/reactions"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data").value(-1L));

        mockMvc.perform(get("/feedback/reactions")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer valid-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data").value(100001L));

        mockMvc.perform(put("/feedback/reactions"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(ErrorCode.NOT_LOGIN_ERROR.getCode()));

        mockMvc.perform(put("/feedback/reactions")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer valid-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data").value(100001L));
    }

    @RestController
    @RequestMapping("/protected")
    static class ProtectedTestController {

        @GetMapping("/me")
        public BaseResponse<Long> me() {
            return ResultUtils.success(CurrentUser.requireUserId());
        }

        @GetMapping("/match")
        public BaseResponse<Long> match(@RequestParam(required = false) Long userId) {
            return ResultUtils.success(CurrentUser.requireMatchingUser(userId));
        }
    }

    @RestController
    @RequestMapping("/video/detail")
    static class OptionalAuthTestController {

        @GetMapping
        public BaseResponse<Long> detail() {
            return ResultUtils.success(CurrentUser.getUserId().orElse(-1L));
        }

        @GetMapping("/{id}")
        public BaseResponse<Long> detailById(@PathVariable Long id) {
            return ResultUtils.success(CurrentUser.getUserId().orElse(-1L));
        }
    }

    @RestController
    @RequestMapping("/feedback/reactions")
    static class FeedbackReactionsAuthTestController {

        @GetMapping
        public BaseResponse<Long> list() {
            return ResultUtils.success(CurrentUser.getUserId().orElse(-1L));
        }

        @PutMapping
        public BaseResponse<Long> set() {
            return ResultUtils.success(CurrentUser.requireUserId());
        }
    }
}
