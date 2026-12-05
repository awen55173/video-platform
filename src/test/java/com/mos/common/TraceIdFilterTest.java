package com.mos.common;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.mos.testsupport.SliceTest;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.io.IOException;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SliceTest
class TraceIdFilterTest {

    @AfterEach
    void cleanMdc() {
        MDC.clear();
    }

    @Test
    void generatesTraceIdWhenMissingAndCleansUpMdcEvenOnException() throws Exception {
        TraceIdFilter filter = new TraceIdFilter(1000L);
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/video/list");
        MockHttpServletResponse response = new MockHttpServletResponse();

        AtomicReference<String> capturedMdcTraceId = new AtomicReference<>();
        FilterChain okChain = (req, res) -> capturedMdcTraceId.set(MDC.get(TraceIdFilter.MDC_KEY));

        filter.doFilter(request, response, okChain);

        assertNotNull(capturedMdcTraceId.get());
        assertFalse(capturedMdcTraceId.get().isBlank());
        assertEquals(capturedMdcTraceId.get(), response.getHeader(TraceIdFilter.HEADER_NAME));
        assertNull(MDC.get(TraceIdFilter.MDC_KEY));

        MockHttpServletResponse failingResponse = new MockHttpServletResponse();
        FilterChain failingChain = (req, res) -> {
            assertNotNull(MDC.get(TraceIdFilter.MDC_KEY));
            throw new ServletException("boom");
        };
        assertThrows(ServletException.class, () -> filter.doFilter(request, failingResponse, failingChain));
        assertNull(MDC.get(TraceIdFilter.MDC_KEY));
    }

    @Test
    void propagatesValidIncomingTraceIdAndReplacesInvalidHeader() throws Exception {
        TraceIdFilter filter = new TraceIdFilter(1000L);

        MockHttpServletRequest validReq = new MockHttpServletRequest("GET", "/api/health");
        validReq.addHeader(TraceIdFilter.HEADER_NAME, "req_trace-123ABC");
        MockHttpServletResponse validRes = new MockHttpServletResponse();
        filter.doFilter(validReq, validRes, (req, res) ->
                assertEquals("req_trace-123ABC", MDC.get(TraceIdFilter.MDC_KEY)));
        assertEquals("req_trace-123ABC", validRes.getHeader(TraceIdFilter.HEADER_NAME));

        MockHttpServletRequest badReq = new MockHttpServletRequest("GET", "/api/health");
        String malicious = "bad\ntrace id";
        badReq.addHeader(TraceIdFilter.HEADER_NAME, malicious);
        MockHttpServletResponse badRes = new MockHttpServletResponse();
        filter.doFilter(badReq, badRes, (req, res) -> { });
        String generated = badRes.getHeader(TraceIdFilter.HEADER_NAME);
        assertNotNull(generated);
        assertNotEquals(malicious, generated);
        assertTrue(generated.matches("^[A-Za-z0-9_-]{1,64}$"));
    }

    @Test
    void logsSlowRequestWarningWithoutQueryString() throws ServletException, IOException {
        Logger logger = (Logger) LoggerFactory.getLogger(TraceIdFilter.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            TraceIdFilter filter = new TraceIdFilter(0L);
            MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/user/loginPassword");
            request.setQueryString("token=secret-token&code=123456");
            MockHttpServletResponse response = new MockHttpServletResponse();
            response.setStatus(200);

            filter.doFilter(request, response, (req, res) -> { });

            assertFalse(appender.list.isEmpty());
            ILoggingEvent event = appender.list.get(0);
            assertEquals(Level.WARN, event.getLevel());
            String message = event.getFormattedMessage();
            assertTrue(message.contains("/api/user/loginPassword"));
            assertFalse(message.contains("secret-token"));
            assertFalse(message.contains("123456"));
        } finally {
            logger.detachAppender(appender);
            appender.stop();
        }
    }
}
