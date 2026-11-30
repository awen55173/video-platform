package com.mos.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mos.common.ErrorCode;
import com.mos.common.ResultUtils;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Optional;

/**
 * HTTP 会话认证拦截器：白名单外请求必须通过 SessionAuthentication 校验
 */
@Slf4j
@Component
public class AuthInterceptor implements HandlerInterceptor {

    private final SessionAuthentication sessionAuthentication;
    private final ObjectMapper objectMapper;

    public AuthInterceptor(SessionAuthentication sessionAuthentication, ObjectMapper objectMapper) {
        this.sessionAuthentication = sessionAuthentication;
        this.objectMapper = objectMapper;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
            throws IOException {
        CurrentUser.clear(request);
        if (HttpMethod.OPTIONS.matches(request.getMethod())) {
            return true;
        }
        String authorizationHeader = request.getHeader(HttpHeaders.AUTHORIZATION);
        Optional<Long> userId = sessionAuthentication.authenticate(authorizationHeader);
        if (userId.isPresent()) {
            CurrentUser.setUserId(request, userId.get());
            return true;
        }
        log.debug("Unauthorized request rejected: {} {}", request.getMethod(), request.getRequestURI());
        writeUnauthorized(response);
        return false;
    }

    @Override
    public void afterCompletion(
            HttpServletRequest request, HttpServletResponse response, Object handler, Exception ex) {
        CurrentUser.clear(request);
    }

    private void writeUnauthorized(HttpServletResponse response) throws IOException {
        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        objectMapper.writeValue(response.getWriter(), ResultUtils.error(ErrorCode.NOT_LOGIN_ERROR));
    }
}
