package com.mos.observability;

import com.mos.danmaku.consumer.DanmakuConsumerMetrics;
import com.mos.danmaku.gateway.DanmakuMetrics;
import com.mos.danmaku.service.BulletIngestionService.BatchPersistResult;
import com.mos.testsupport.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.actuate.observability.AutoConfigureObservability;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.matchesPattern;
import static org.hamcrest.Matchers.notNullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@AutoConfigureObservability
@ActiveProfiles("test")
@IntegrationTest
class ActuatorObservabilityIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private DanmakuMetrics danmakuMetrics;

    @Autowired
    private DanmakuConsumerMetrics danmakuConsumerMetrics;

    @Test
    void healthAndProbesAreAccessibleWithoutAuthAndReturnTraceId() throws Exception {
        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Trace-Id", matchesPattern("^[A-Za-z0-9_-]{1,64}$")))
                .andExpect(jsonPath("$.status", is("UP")));

        mockMvc.perform(get("/actuator/health/liveness").header("X-Trace-Id", "obs-probe-001"))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Trace-Id", "obs-probe-001"))
                .andExpect(jsonPath("$.status", is("UP")));

        mockMvc.perform(get("/actuator/health/readiness"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status", is("UP")));
    }

    @Test
    void exposesCustomDanmakuGatewayAndConsumerMeters() throws Exception {
        danmakuMetrics.recordFrameReceived();
        danmakuMetrics.recordStageDuration(DanmakuMetrics.Stage.AUTH, 2_500_000L);
        danmakuMetrics.sample(3, 1, 2, 10, System.currentTimeMillis());
        danmakuConsumerMetrics.recordBatchSuccess(4_000_000L, new BatchPersistResult(2, 2, 0, 0, 0));

        mockMvc.perform(get("/actuator/metrics/mos.danmaku.gateway.frames.received"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name", is("mos.danmaku.gateway.frames.received")))
                .andExpect(jsonPath("$.measurements[0].value", notNullValue()));

        mockMvc.perform(get("/actuator/metrics/mos.danmaku.gateway.stage.duration"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name", is("mos.danmaku.gateway.stage.duration")));

        mockMvc.perform(get("/actuator/metrics/mos.danmaku.gateway.business.queue.size"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name", is("mos.danmaku.gateway.business.queue.size")));

        mockMvc.perform(get("/actuator/metrics/mos.danmaku.consumer.batch.duration"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name", is("mos.danmaku.consumer.batch.duration")));

        mockMvc.perform(get("/actuator/prometheus"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("mos_danmaku_gateway_frames_received_total")))
                .andExpect(content().string(containsString("mos_danmaku_consumer_batch_duration_seconds")));
    }
}
