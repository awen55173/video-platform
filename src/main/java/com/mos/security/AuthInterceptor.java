package com.mos.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mos.common.ErrorCode;
import com.mos.common.ResultUtils;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.util.AntPathMatcher;
import org.springframework.web.servlet.HandlerInterceptor;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;

/**
 * HTTP 会话认证拦截器：白名单外请求校验 SessionAuthentication，可选认证路径在无有效令牌时匿名放行
 */
@Slf4j
@Component
public class AuthInterceptor implements HandlerInterceptor {

    public static final List<String> DEFAULT_OPTIONAL_AUTH_PATTERNS = List.of("/video/detail", "/video/detail/**");
    public static final List<OptionalAuthRule> DEFAULT_OPTIONAL_AUTH_RULES = List.of(
            new OptionalAuthRule(null, "/video/detail"),
            new OptionalAuthRule(null, "/video/detail/**"),
            new OptionalAuthRule(HttpMethod.GET, "/feedback/reactions")
    );

    private final SessionAuthentication sessionAuthentication;
    private final ObjectMapper objectMapper;
    private final List<OptionalAuthRule> optionalAuthRules;
    private final AntPathMatcher pathMatcher = new AntPathMatcher();

    @Autowired
    public AuthInterceptor(SessionAuthentication sessionAuthentication, ObjectMapper objectMapper) {
        this(sessionAuthentication, DEFAULT_OPTIONAL_AUTH_RULES, objectMapper);
    }

    public AuthInterceptor(
            SessionAuthentication sessionAuthentication,
            ObjectMapper objectMapper,
            List<String> optionalAuthPatterns) {
        this(
                sessionAuthentication,
                optionalAuthPatterns == null
                        ? List.of()
                        : optionalAuthPatterns.stream().map(pattern -> new OptionalAuthRule(null, pattern)).toList(),
                objectMapper
        );
    }

    private AuthInterceptor(
            SessionAuthentication sessionAuthentication,
            List<OptionalAuthRule> optionalAuthRules,
            ObjectMapper objectMapper) {
        this.sessionAuthentication = sessionAuthentication;
        this.optionalAuthRules = optionalAuthRules == null ? List.of() : List.copyOf(optionalAuthRules);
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
        if (isOptionalAuthPath(request)) {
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

    private boolean isOptionalAuthPath(HttpServletRequest request) {
        String applicationPath = resolveApplicationPath(request);
        String requestMethod = request.getMethod();
        for (OptionalAuthRule rule : optionalAuthRules) {
            boolean methodMatches = rule.method() == null || rule.method().matches(requestMethod);
            if (methodMatches && pathMatcher.match(rule.pattern(), applicationPath)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 按 HTTP 方法区分的可选认证规则（method 为 null 时匹配任意方法）
     */
    public record OptionalAuthRule(HttpMethod method, String pattern) {
    }

    private String resolveApplicationPath(HttpServletRequest request) {
        String uri = request.getRequestURI();
        if (uri == null) {
            return "";
        }
        String contextPath = request.getContextPath();
        if (contextPath != null && !contextPath.isEmpty() && uri.startsWith(contextPath)) {
            String stripped = uri.substring(contextPath.length());
            return stripped.isEmpty() ? "/" : stripped;
        }
        return uri;
    }

    private void writeUnauthorized(HttpServletResponse response) throws IOException {
        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        objectMapper.writeValue(response.getWriter(), ResultUtils.error(ErrorCode.NOT_LOGIN_ERROR));
    }
}
