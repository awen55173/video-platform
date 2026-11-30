package com.mos.security;

import com.mos.common.BusinessException;
import com.mos.common.ErrorCode;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.Optional;

/**
 * 业务代码获取当前已认证用户 ID 的唯一入口（仅读取服务端请求属性）
 */
public final class CurrentUser {

    public static final String REQUEST_USER_ID_ATTR = "mos.currentUserId";

    private CurrentUser() {
    }

    public static Optional<Long> getUserId() {
        RequestAttributes attributes = RequestContextHolder.getRequestAttributes();
        if (!(attributes instanceof ServletRequestAttributes servletAttributes)) {
            return Optional.empty();
        }
        Object attr = servletAttributes.getRequest().getAttribute(REQUEST_USER_ID_ATTR);
        if (attr instanceof Long userId && userId > 0) {
            return Optional.of(userId);
        }
        return Optional.empty();
    }

    public static long requireUserId() {
        return getUserId().orElseThrow(() -> new BusinessException(ErrorCode.NOT_LOGIN_ERROR));
    }

    public static long requireMatchingUser(Long suppliedUserId) {
        long currentUserId = requireUserId();
        if (suppliedUserId != null && !suppliedUserId.equals(currentUserId)) {
            throw new BusinessException(ErrorCode.NO_AUTH_ERROR, "无权操作他人资源");
        }
        return currentUserId;
    }

    static void setUserId(HttpServletRequest request, long userId) {
        if (request != null && userId > 0) {
            request.setAttribute(REQUEST_USER_ID_ATTR, userId);
        }
    }

    static void clear(HttpServletRequest request) {
        if (request != null) {
            request.removeAttribute(REQUEST_USER_ID_ATTR);
        }
    }
}
