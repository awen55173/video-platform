package com.mos.security;

import com.mos.testsupport.UnitTest;
import com.mos.common.BusinessException;
import com.mos.common.ErrorCode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@UnitTest
class CurrentUserTest {

    @AfterEach
    void tearDown() {
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    void shouldReturnEmptyAndThrowNotLoginWhenUnauthenticated() {
        assertTrue(CurrentUser.getUserId().isEmpty());
        BusinessException ex = assertThrows(BusinessException.class, CurrentUser::requireUserId);
        assertEquals(ErrorCode.NOT_LOGIN_ERROR.getCode(), ex.getCode());

        MockHttpServletRequest request = new MockHttpServletRequest();
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        assertTrue(CurrentUser.getUserId().isEmpty());
        assertThrows(BusinessException.class, () -> CurrentUser.requireMatchingUser(100001L));
    }

    @Test
    void shouldReturnUserIdAndVerifySuppliedUserId() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        CurrentUser.setUserId(request, 100001L);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));

        assertEquals(Optional.of(100001L), CurrentUser.getUserId());
        assertEquals(100001L, CurrentUser.requireUserId());
        assertEquals(100001L, CurrentUser.requireMatchingUser(null));
        assertEquals(100001L, CurrentUser.requireMatchingUser(100001L));

        BusinessException mismatch = assertThrows(
                BusinessException.class,
                () -> CurrentUser.requireMatchingUser(100002L)
        );
        assertEquals(ErrorCode.NO_AUTH_ERROR.getCode(), mismatch.getCode());

        CurrentUser.clear(request);
        assertTrue(CurrentUser.getUserId().isEmpty());
    }
}
