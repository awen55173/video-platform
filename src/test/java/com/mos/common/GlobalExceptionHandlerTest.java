package com.mos.common;

import com.mos.testsupport.SliceTest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SliceTest
class GlobalExceptionHandlerTest {

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        LocalValidatorFactoryBean validator = new LocalValidatorFactoryBean();
        validator.afterPropertiesSet();
        mockMvc = MockMvcBuilders.standaloneSetup(new TestController())
                .setControllerAdvice(new GlobalExceptionHandler())
                .setValidator(validator)
                .build();
    }

    @Test
    void shouldHandleBusinessException() throws Exception {
        mockMvc.perform(get("/test/business"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(ErrorCode.NO_AUTH_ERROR.getCode()))
                .andExpect(jsonPath("$.data").value(nullValue()))
                .andExpect(jsonPath("$.message").value("需要创作者权限"));
    }

    @Test
    void shouldHandleThrowUtilsException() throws Exception {
        mockMvc.perform(get("/test/throw-utils"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(ErrorCode.NOT_FOUND_ERROR.getCode()))
                .andExpect(jsonPath("$.message").value(ErrorCode.NOT_FOUND_ERROR.getMessage()));
    }

    @Test
    void shouldHandleValidationException() throws Exception {
        mockMvc.perform(post("/test/validate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(ErrorCode.PARAMS_ERROR.getCode()))
                .andExpect(jsonPath("$.message", containsString("name")));
    }

    @Test
    void shouldMaskUnexpectedExceptionDetails() throws Exception {
        mockMvc.perform(get("/test/unexpected"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(ErrorCode.SYSTEM_ERROR.getCode()))
                .andExpect(jsonPath("$.message").value(ErrorCode.SYSTEM_ERROR.getMessage()))
                .andExpect(jsonPath("$.message", not(containsString("internal-secret-stack"))));
    }

    @Test
    void shouldHandleMethodNotSupportedException() throws Exception {
        mockMvc.perform(post("/test/business"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(ErrorCode.PARAMS_ERROR.getCode()))
                .andExpect(jsonPath("$.message", containsString("POST")));
    }

    @Test
    void shouldHandleNoResourceFoundException() throws Exception {
        mockMvc.perform(get("/test/not-found"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(ErrorCode.NOT_FOUND_ERROR.getCode()))
                .andExpect(jsonPath("$.message").value(ErrorCode.NOT_FOUND_ERROR.getMessage()));
    }

    @RestController
    @RequestMapping("/test")
    static class TestController {

        @GetMapping("/business")
        public BaseResponse<Void> businessError() {
            throw new BusinessException(ErrorCode.NO_AUTH_ERROR, "需要创作者权限");
        }

        @GetMapping("/throw-utils")
        public BaseResponse<Void> throwUtilsError() {
            ThrowUtils.throwIf(true, ErrorCode.NOT_FOUND_ERROR);
            return ResultUtils.success();
        }

        @PostMapping("/validate")
        public BaseResponse<Void> validate(@Valid @RequestBody TestPayload payload) {
            return ResultUtils.success();
        }

        @GetMapping("/unexpected")
        public BaseResponse<Void> unexpected() {
            throw new IllegalStateException("internal-secret-stack");
        }

        @GetMapping("/not-found")
        public BaseResponse<Void> notFound() throws NoResourceFoundException {
            throw new NoResourceFoundException(HttpMethod.GET, "/test/missing");
        }
    }

    record TestPayload(@NotBlank(message = "不能为空") String name) {
    }
}
