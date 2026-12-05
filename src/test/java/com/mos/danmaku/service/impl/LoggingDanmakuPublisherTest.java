package com.mos.danmaku.service.impl;

import com.mos.testsupport.SliceTest;
import com.mos.common.BusinessException;
import com.mos.common.ErrorCode;
import com.mos.config.DanmakuConfig;
import com.mos.danmaku.model.event.DanmakuEvent;
import com.mos.danmaku.service.DanmakuPublisher;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.time.Instant;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;

@SliceTest
class LoggingDanmakuPublisherTest {

    private static final Instant NOW = Instant.parse("2026-12-02T09:18:00Z");

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withUserConfiguration(DanmakuConfig.class);

    @Test
    void validatesDanmakuEventFields() {
        DanmakuEvent valid = new DanmakuEvent(1L, 200001L, 100001L, "前方高能", "#FFFFFF", 12.5, NOW);
        assertEquals(1L, valid.bulletId());
        assertEquals("前方高能", valid.content());

        assertParamsError(() -> new DanmakuEvent(0L, 200001L, 100001L, "ok", "#FFFFFF", 0.0, NOW));
        assertParamsError(() -> new DanmakuEvent(1L, 0L, 100001L, "ok", "#FFFFFF", 0.0, NOW));
        assertParamsError(() -> new DanmakuEvent(1L, 200001L, 0L, "ok", "#FFFFFF", 0.0, NOW));
        assertParamsError(() -> new DanmakuEvent(1L, 200001L, 100001L, " ", "#FFFFFF", 0.0, NOW));
        assertParamsError(() -> new DanmakuEvent(1L, 200001L, 100001L, "ok", " ", 0.0, NOW));
        assertParamsError(() -> new DanmakuEvent(1L, 200001L, 100001L, "ok", "#FFFFFF", -0.1, NOW));
        assertParamsError(() -> new DanmakuEvent(1L, 200001L, 100001L, "ok", "#FFFFFF", Double.NaN, NOW));
        assertParamsError(() -> new DanmakuEvent(1L, 200001L, 100001L, "ok", "#FFFFFF", Double.POSITIVE_INFINITY, NOW));
        assertParamsError(() -> new DanmakuEvent(1L, 200001L, 100001L, "ok", "#FFFFFF", 1.0, null));
    }

    @Test
    void publishesValidEventAndRejectsNull() {
        LoggingDanmakuPublisher publisher = new LoggingDanmakuPublisher();
        DanmakuEvent event = new DanmakuEvent(9001L, 200001L, 100001L, "测试弹幕", "#FFFFFF", 0.0, NOW);
        assertDoesNotThrow(() -> publisher.publish(event));
        assertParamsError(() -> publisher.publish(null));
    }

    @Test
    void registersByDefaultAndBacksOffWhenCustomPublisherExists() {
        contextRunner.run(context -> {
            DanmakuPublisher bean = context.getBean(DanmakuPublisher.class);
            assertInstanceOf(LoggingDanmakuPublisher.class, bean);
        });

        AtomicReference<DanmakuEvent> captured = new AtomicReference<>();
        DanmakuPublisher customPublisher = captured::set;
        contextRunner.withBean(DanmakuPublisher.class, () -> customPublisher)
                .run(context -> {
                    DanmakuPublisher bean = context.getBean(DanmakuPublisher.class);
                    assertEquals(customPublisher, bean);
                    DanmakuEvent event = new DanmakuEvent(9002L, 200001L, 100001L, "自定义出口", "#00A1D6", 3.5, NOW);
                    bean.publish(event);
                    assertEquals(event, captured.get());
                });
    }

    private void assertParamsError(Runnable action) {
        BusinessException ex = assertThrows(BusinessException.class, action::run);
        assertEquals(ErrorCode.PARAMS_ERROR.getCode(), ex.getCode());
    }
}
