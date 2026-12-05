package com.mos.danmaku.gateway;

import com.mos.testsupport.UnitTest;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mos.config.NettyDanmakuConfig;
import com.mos.danmaku.service.DanmakuPublisher;
import com.mos.infra.IdGenerator;
import com.mos.security.SessionAuthentication;
import com.mos.video.service.VideoLookup;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.netty.buffer.Unpooled;
import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.handler.codec.http.websocketx.BinaryWebSocketFrame;
import io.netty.handler.codec.http.websocketx.PingWebSocketFrame;
import io.netty.handler.codec.http.websocketx.PongWebSocketFrame;
import io.netty.handler.codec.http.websocketx.TextWebSocketFrame;
import io.netty.handler.timeout.IdleStateEvent;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

@UnitTest
class DanmakuMetricsTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void aggregatesStageLatenciesCountersAndQueueHighWaterMark() {
        DanmakuMetrics metrics = new DanmakuMetrics();

        metrics.recordFrameReceived();
        metrics.recordFrameReceived();
        metrics.recordRejectedQueueFull();
        metrics.recordAuthFailure();
        metrics.recordValidationError();
        metrics.recordPublishSuccess();
        metrics.recordPublishFailure();
        metrics.recordBroadcastBatch(3);
        metrics.recordBroadcastRecipients(20);
        metrics.recordWriteFailures(2);
        metrics.recordUnwritableChannels(1);
        metrics.recordHeartbeatPingSent();
        metrics.recordHeartbeatPongReceived();
        metrics.recordIdleTimeoutClosed();

        metrics.recordStageDuration(DanmakuMetrics.Stage.AUTH, 2_000_000L);
        metrics.recordStageDuration(DanmakuMetrics.Stage.AUTH, 6_000_000L);
        metrics.recordStageDuration(DanmakuMetrics.Stage.VIDEO_CHECK, 3_000_000L);
        metrics.recordStageDuration(DanmakuMetrics.Stage.PUBLISH, 5_000_000L);

        metrics.sample(12, 4, 2, 18, 1_700_000_001_000L);
        metrics.sample(5, 2, 2, 15, 1_700_000_006_000L);

        DanmakuMetrics.MetricsSnapshot snap = metrics.snapshot();
        assertEquals(2L, snap.framesReceived());
        assertEquals(1L, snap.rejectedQueueFull());
        assertEquals(1L, snap.authFailures());
        assertEquals(1L, snap.validationErrors());
        assertEquals(1L, snap.publishSuccess());
        assertEquals(1L, snap.publishFailures());
        assertEquals(1L, snap.broadcastBatches());
        assertEquals(3L, snap.broadcastItems());
        assertEquals(20L, snap.broadcastRecipients());
        assertEquals(2L, snap.writeFailures());
        assertEquals(1L, snap.unwritableChannels());
        assertEquals(1L, snap.heartbeatPingSent());
        assertEquals(1L, snap.heartbeatPongReceived());
        assertEquals(1L, snap.idleTimeoutClosed());

        DanmakuMetrics.StageSnapshot authStats = snap.stageLatencies().get(DanmakuMetrics.Stage.AUTH);
        assertEquals(2L, authStats.count());
        assertEquals(8_000_000L, authStats.totalNanos());
        assertEquals(6_000_000L, authStats.maxNanos());
        assertEquals(4.0, authStats.averageMillis(), 0.001);
        assertEquals(6.0, authStats.maxMillis(), 0.001);

        assertEquals(5, snap.sampledBusinessQueueSize());
        assertEquals(12, snap.maxSampledBusinessQueueSize());
        assertEquals(2, snap.sampledActiveBusinessThreads());
        assertEquals(2, snap.sampledActiveRooms());
        assertEquals(15, snap.sampledOnlineConnections());
        assertEquals(1_700_000_006_000L, snap.lastSampledEpochMillis());
    }

    @Test
    void handlesIdlePingPongStateMachineAndBinaryFrameValidation() throws Exception {
        NettyDanmakuConfig cfg = new NettyDanmakuConfig();
        cfg.setHost("127.0.0.1");
        cfg.setPort(0);
        cfg.setWebsocketPath("/ws/bulletScreen");
        cfg.setBossThreads(1);
        cfg.setWorkerThreads(1);
        cfg.setMaxHttpContentLength(65536);
        cfg.setMaxFramePayloadLength(16384);
        cfg.setBusinessThreads(1);
        cfg.setBusinessQueueCapacity(16);
        cfg.setBatchWindowMs(50);
        cfg.setBatchMaxItems(50);
        cfg.setBatchMaxBytes(16384);
        cfg.setOnlineCountCoalesceMs(100);
        cfg.setReaderIdleSeconds(1);
        cfg.setChannelWriteLimitBytesPerSec(1048576L);
        cfg.setChannelReadLimitBytesPerSec(1048576L);
        cfg.setTrafficCheckIntervalMs(1000L);
        cfg.setMetricsSampleIntervalMs(1000L);
        cfg.setShutdownQuietPeriodSeconds(0);
        cfg.setShutdownTimeoutSeconds(2);

        DanmakuMetrics metrics = new DanmakuMetrics();
        DanmakuRoomManager roomManager = new DanmakuRoomManager(objectMapper, metrics);
        RoomBroadcaster roomBroadcaster = new RoomBroadcaster(cfg, roomManager, objectMapper, metrics);
        DanmakuHandler handler = new DanmakuHandler(
                cfg,
                roomManager,
                roomBroadcaster,
                objectMapper,
                Mockito.mock(SessionAuthentication.class),
                Mockito.mock(VideoLookup.class),
                new IdGenerator(1, 1),
                Mockito.mock(DanmakuPublisher.class),
                metrics,
                Clock.fixed(Instant.parse("2026-12-03T05:00:00Z"), ZoneOffset.UTC));

        // 1) 未绑定房间的空闲连接立即关闭并计数
        EmbeddedChannel unbound = new EmbeddedChannel(handler);
        unbound.pipeline().fireUserEventTriggered(IdleStateEvent.READER_IDLE_STATE_EVENT);
        assertFalse(unbound.isOpen());
        assertEquals(1L, metrics.snapshot().idleTimeoutClosed());

        // 2) 已绑定房间连接：首次空闲发送 Ping，收到 Pong 重置后可再次接收空闲 Ping，未回 Pong 则第二次空闲关闭
        EmbeddedChannel bound = new EmbeddedChannel(handler);
        bound.attr(DanmakuProtocol.VIDEO_ID_ATTR).set(200001L);
        bound.attr(DanmakuProtocol.AWAITING_PONG_ATTR).set(Boolean.FALSE);

        // 非文本帧返回 400 且计入 validationErrors
        bound.writeInbound(new BinaryWebSocketFrame(Unpooled.copiedBuffer(new byte[]{1, 2, 3})));
        TextWebSocketFrame binaryErr = bound.readOutbound();
        JsonNode errNode = objectMapper.readTree(binaryErr.text());
        assertEquals(DanmakuProtocol.TYPE_ERROR, errNode.get("type").asInt());
        binaryErr.release();
        assertEquals(1L, metrics.snapshot().validationErrors());

        bound.pipeline().fireUserEventTriggered(IdleStateEvent.READER_IDLE_STATE_EVENT);
        Object ping1 = bound.readOutbound();
        assertInstanceOf(PingWebSocketFrame.class, ping1);
        ((PingWebSocketFrame) ping1).release();
        assertTrue(bound.isOpen());
        assertEquals(Boolean.TRUE, bound.attr(DanmakuProtocol.AWAITING_PONG_ATTR).get());
        assertEquals(1L, metrics.snapshot().heartbeatPingSent());

        bound.writeInbound(new PongWebSocketFrame());
        assertEquals(Boolean.FALSE, bound.attr(DanmakuProtocol.AWAITING_PONG_ATTR).get());
        assertEquals(1L, metrics.snapshot().heartbeatPongReceived());

        // 收到 Pong 后再次空闲，只发 Ping 不关闭
        bound.pipeline().fireUserEventTriggered(IdleStateEvent.READER_IDLE_STATE_EVENT);
        Object ping2 = bound.readOutbound();
        assertInstanceOf(PingWebSocketFrame.class, ping2);
        ((PingWebSocketFrame) ping2).release();
        assertTrue(bound.isOpen());
        assertEquals(2L, metrics.snapshot().heartbeatPingSent());

        // 未回 Pong 连续第二次空闲，触发关闭
        bound.pipeline().fireUserEventTriggered(IdleStateEvent.READER_IDLE_STATE_EVENT);
        assertFalse(bound.isOpen());
        assertEquals(2L, metrics.snapshot().idleTimeoutClosed());
    }

    @Test
    void exportsStageTimersCountersAndGaugesToMicrometerRegistry() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        DanmakuMetrics metrics = new DanmakuMetrics(registry);

        metrics.recordFrameReceived();
        metrics.recordRejectedQueueFull();
        metrics.recordStageDuration(DanmakuMetrics.Stage.AUTH, 3_000_000L);
        metrics.recordStageDuration(DanmakuMetrics.Stage.PUBLISH, 7_000_000L);
        metrics.sample(8, 3, 2, 25, 1_700_000_010_000L);

        assertEquals(1.0, registry.get("mos.danmaku.gateway.frames.received").functionCounter().count(), 0.001);
        assertEquals(1.0, registry.get("mos.danmaku.gateway.rejected.queue_full").functionCounter().count(), 0.001);
        assertEquals(1L, registry.get("mos.danmaku.gateway.stage.duration").tag("stage", "auth").timer().count());
        assertEquals(1L, registry.get("mos.danmaku.gateway.stage.duration").tag("stage", "publish").timer().count());
        assertEquals(8.0, registry.get("mos.danmaku.gateway.business.queue.size").gauge().value(), 0.001);
        assertEquals(25.0, registry.get("mos.danmaku.gateway.connections.online").gauge().value(), 0.001);
    }
}
