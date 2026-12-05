package com.mos.danmaku.gateway;

import com.mos.testsupport.SliceTest;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mos.common.BusinessException;
import com.mos.common.ErrorCode;
import com.mos.config.NettyDanmakuConfig;
import com.mos.danmaku.service.DanmakuPublisher;
import com.mos.infra.IdGenerator;
import com.mos.security.SessionAuthentication;
import com.mos.video.service.VideoLookup;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.boot.convert.ApplicationConversionService;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SliceTest
class NettyServerTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withInitializer(context ->
                    context.getBeanFactory().setConversionService(ApplicationConversionService.getSharedInstance()))
            .withBean(ObjectMapper.class, ObjectMapper::new)
            .withBean(SessionAuthentication.class, () -> Mockito.mock(SessionAuthentication.class))
            .withBean(VideoLookup.class, () -> Mockito.mock(VideoLookup.class))
            .withBean(IdGenerator.class, () -> new IdGenerator(1, 1))
            .withBean(DanmakuPublisher.class, () -> Mockito.mock(DanmakuPublisher.class))
            .withBean(Clock.class, () -> Clock.fixed(Instant.parse("2026-12-02T10:00:00Z"), ZoneOffset.UTC))
            .withUserConfiguration(
                    NettyDanmakuConfig.class,
                    DanmakuMetrics.class,
                    DanmakuRoomManager.class,
                    RoomBroadcaster.class,
                    DanmakuHandler.class,
                    NettyServer.class)
            .withPropertyValues(
                    "mos.danmaku.netty.enabled=false",
                    "mos.danmaku.netty.host=127.0.0.1",
                    "mos.danmaku.netty.port=9101",
                    "mos.danmaku.netty.websocket-path=/ws/bulletScreen",
                    "mos.danmaku.netty.boss-threads=1",
                    "mos.danmaku.netty.worker-threads=2",
                    "mos.danmaku.netty.max-http-content-length=65536",
                    "mos.danmaku.netty.max-frame-payload-length=16384",
                    "mos.danmaku.netty.business-threads=4",
                    "mos.danmaku.netty.business-queue-capacity=1024",
                    "mos.danmaku.netty.batch-window-ms=100",
                    "mos.danmaku.netty.batch-max-items=50",
                    "mos.danmaku.netty.batch-max-bytes=16384",
                    "mos.danmaku.netty.online-count-coalesce-ms=1000",
                    "mos.danmaku.netty.reader-idle-seconds=60",
                    "mos.danmaku.netty.channel-write-limit-bytes-per-sec=1048576",
                    "mos.danmaku.netty.channel-read-limit-bytes-per-sec=1048576",
                    "mos.danmaku.netty.traffic-check-interval-ms=1000",
                    "mos.danmaku.netty.metrics-sample-interval-ms=5000",
                    "mos.danmaku.netty.shutdown-quiet-period-seconds=0",
                    "mos.danmaku.netty.shutdown-timeout-seconds=2"
            );

    @Test
    void injectsDynamicPropertiesAndSkipsServerBeanWhenDisabled() {
        contextRunner.run(context -> {
            assertTrue(context.containsBean("nettyDanmakuConfig"));
            assertTrue(context.containsBean("danmakuMetrics"));
            assertFalse(context.containsBean("nettyServer"));

            NettyDanmakuConfig cfg = context.getBean(NettyDanmakuConfig.class);
            assertEquals("127.0.0.1", cfg.getHost());
            assertEquals(9101, cfg.getPort());
            assertEquals("/ws/bulletScreen", cfg.getWebsocketPath());
            assertEquals(1, cfg.getBossThreads());
            assertEquals(2, cfg.getWorkerThreads());
            assertEquals(65536, cfg.getMaxHttpContentLength());
            assertEquals(16384, cfg.getMaxFramePayloadLength());
            assertEquals(4, cfg.getBusinessThreads());
            assertEquals(1024, cfg.getBusinessQueueCapacity());
            assertEquals(100, cfg.getBatchWindowMs());
            assertEquals(50, cfg.getBatchMaxItems());
            assertEquals(16384, cfg.getBatchMaxBytes());
            assertEquals(1000, cfg.getOnlineCountCoalesceMs());
            assertEquals(60, cfg.getReaderIdleSeconds());
            assertEquals(1048576L, cfg.getChannelWriteLimitBytesPerSec());
            assertEquals(1048576L, cfg.getChannelReadLimitBytesPerSec());
            assertEquals(1000L, cfg.getTrafficCheckIntervalMs());
            assertEquals(5000L, cfg.getMetricsSampleIntervalMs());
            cfg.validateProperties();
        });
    }

    @Test
    void rejectsInvalidNettyProperties() {
        NettyDanmakuConfig badHost = validConfig();
        badHost.setHost(" ");
        assertParamsError(badHost::validateProperties);

        NettyDanmakuConfig badPort = validConfig();
        badPort.setPort(70000);
        assertParamsError(badPort::validateProperties);

        NettyDanmakuConfig badPath = validConfig();
        badPath.setWebsocketPath("ws/bulletScreen");
        assertParamsError(badPath::validateProperties);

        NettyDanmakuConfig badBoss = validConfig();
        badBoss.setBossThreads(0);
        assertParamsError(badBoss::validateProperties);

        NettyDanmakuConfig badFrame = validConfig();
        badFrame.setMaxFramePayloadLength(512);
        assertParamsError(badFrame::validateProperties);

        NettyDanmakuConfig badBizThreads = validConfig();
        badBizThreads.setBusinessThreads(0);
        assertParamsError(badBizThreads::validateProperties);

        NettyDanmakuConfig badBizQueue = validConfig();
        badBizQueue.setBusinessQueueCapacity(0);
        assertParamsError(badBizQueue::validateProperties);

        NettyDanmakuConfig badBatchWindow = validConfig();
        badBatchWindow.setBatchWindowMs(0);
        assertParamsError(badBatchWindow::validateProperties);

        NettyDanmakuConfig badBatchItems = validConfig();
        badBatchItems.setBatchMaxItems(0);
        assertParamsError(badBatchItems::validateProperties);

        NettyDanmakuConfig badBatchBytes = validConfig();
        badBatchBytes.setBatchMaxBytes(1024);
        assertParamsError(badBatchBytes::validateProperties);

        NettyDanmakuConfig badCoalesce = validConfig();
        badCoalesce.setOnlineCountCoalesceMs(-1);
        assertParamsError(badCoalesce::validateProperties);

        NettyDanmakuConfig badIdle = validConfig();
        badIdle.setReaderIdleSeconds(-1);
        assertParamsError(badIdle::validateProperties);

        NettyDanmakuConfig badWriteLimit = validConfig();
        badWriteLimit.setChannelWriteLimitBytesPerSec(-1L);
        assertParamsError(badWriteLimit::validateProperties);

        NettyDanmakuConfig badReadLimit = validConfig();
        badReadLimit.setChannelReadLimitBytesPerSec(-1L);
        assertParamsError(badReadLimit::validateProperties);

        NettyDanmakuConfig badTrafficInterval = validConfig();
        badTrafficInterval.setTrafficCheckIntervalMs(50L);
        assertParamsError(badTrafficInterval::validateProperties);

        NettyDanmakuConfig badSampleInterval = validConfig();
        badSampleInterval.setMetricsSampleIntervalMs(50L);
        assertParamsError(badSampleInterval::validateProperties);
    }

    @Test
    void bindsRoomsPushesOnlineCountsIsolatesRoomsAndClosesInvalidPaths() throws Exception {
        NettyDanmakuConfig cfg = validConfig();
        cfg.setOnlineCountCoalesceMs(0);
        DanmakuMetrics metrics = new DanmakuMetrics();
        DanmakuRoomManager roomManager = new DanmakuRoomManager(objectMapper, metrics);
        RoomBroadcaster roomBroadcaster = new RoomBroadcaster(cfg, roomManager, objectMapper, metrics);
        Clock fixedClock = Clock.fixed(Instant.parse("2026-12-02T10:00:00Z"), ZoneOffset.UTC);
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
                fixedClock);
        NettyServer server = new NettyServer(cfg, roomManager, roomBroadcaster, handler, metrics, fixedClock);

        server.start();
        try {
            assertTrue(server.awaitStarted(10, TimeUnit.SECONDS));
            int port = server.getBoundPort();
            HttpClient client = HttpClient.newHttpClient();

            TestClient clientA = connect(client, port, "/ws/bulletScreen/200001");
            assertOnlineCount(clientA.messages.poll(5, TimeUnit.SECONDS), 1);

            TestClient clientB = connect(client, port, "/ws/bulletScreen/200001");
            assertOnlineCount(clientA.messages.poll(5, TimeUnit.SECONDS), 2);
            assertOnlineCount(clientB.messages.poll(5, TimeUnit.SECONDS), 2);

            TestClient clientC = connect(client, port, "/ws/bulletScreen/200002");
            assertOnlineCount(clientC.messages.poll(5, TimeUnit.SECONDS), 1);
            assertEquals(2, roomManager.activeRoomCount());
            // 不同房间互不干扰
            assertNull(clientA.messages.poll(150, TimeUnit.MILLISECONDS));

            // 发送文本帧在步骤 4 应返回协议提示，而非原样回显
            clientA.ws.sendText("hello", true).get(5, TimeUnit.SECONDS);
            JsonNode errNode = objectMapper.readTree(clientA.messages.poll(5, TimeUnit.SECONDS));
            assertEquals(DanmakuProtocol.TYPE_ERROR, errNode.get("type").asInt());

            // B 离开后，A 实时收到在线人数降为 1
            clientB.ws.sendClose(WebSocket.NORMAL_CLOSURE, "bye").get(5, TimeUnit.SECONDS);
            assertOnlineCount(clientA.messages.poll(5, TimeUnit.SECONDS), 1);
            assertEquals(1, roomManager.onlineCount(200001L));

            // A 与 C 离开后，空房间被销毁
            clientA.ws.sendClose(WebSocket.NORMAL_CLOSURE, "bye").get(5, TimeUnit.SECONDS);
            clientC.ws.sendClose(WebSocket.NORMAL_CLOSURE, "bye").get(5, TimeUnit.SECONDS);
            awaitZeroRooms(roomManager);
            assertEquals(0, roomManager.activeRoomCount());

            // 非法路径应被服务端以 1008 状态码关闭
            for (String invalidPath : new String[]{"/ws/bulletScreen/0", "/ws/bulletScreen/abc"}) {
                TestClient badClient = connect(client, port, invalidPath);
                Integer closeCode = badClient.closeCodeFuture.get(5, TimeUnit.SECONDS);
                assertEquals(1008, closeCode);
            }
            assertEquals(0, roomManager.activeRoomCount());
        } finally {
            server.stop();
        }
        assertFalse(server.isRunning());
    }

    @Test
    void keepsConnectionAliveWithIdlePingPongAndTrafficShaping() throws Exception {
        NettyDanmakuConfig cfg = validConfig();
        cfg.setReaderIdleSeconds(1);
        cfg.setTrafficCheckIntervalMs(200L);
        cfg.setMetricsSampleIntervalMs(100L);

        DanmakuMetrics metrics = new DanmakuMetrics();
        DanmakuRoomManager roomManager = new DanmakuRoomManager(objectMapper, metrics);
        RoomBroadcaster roomBroadcaster = new RoomBroadcaster(cfg, roomManager, objectMapper, metrics);
        Clock fixedClock = Clock.fixed(Instant.parse("2026-12-02T10:00:00Z"), ZoneOffset.UTC);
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
                fixedClock);
        NettyServer server = new NettyServer(cfg, roomManager, roomBroadcaster, handler, metrics, fixedClock);

        server.start();
        try {
            assertTrue(server.awaitStarted(10, TimeUnit.SECONDS));
            TestClient client = connect(HttpClient.newHttpClient(), server.getBoundPort(), "/ws/bulletScreen/200009");
            assertOnlineCount(client.messages.poll(5, TimeUnit.SECONDS), 1);

            long deadline = System.currentTimeMillis() + 4000;
            while (metrics.snapshot().heartbeatPongReceived() < 1 && System.currentTimeMillis() < deadline) {
                Thread.sleep(50);
            }
            DanmakuMetrics.MetricsSnapshot snap = metrics.snapshot();
            assertTrue(snap.heartbeatPingSent() >= 1);
            assertTrue(snap.heartbeatPongReceived() >= 1);
            assertEquals(0L, snap.idleTimeoutClosed());
            assertFalse(client.closeCodeFuture.isDone());
            assertTrue(snap.lastSampledEpochMillis() > 0);
            assertEquals(1, snap.sampledOnlineConnections());
            assertEquals(1, snap.sampledActiveRooms());
        } finally {
            server.stop();
        }
    }

    @Test
    void pushesImmediateOnlineSnapshotToNewJoinerWithinLongCoalesceWindow() throws Exception {
        NettyDanmakuConfig cfg = validConfig();
        cfg.setOnlineCountCoalesceMs(60_000);

        DanmakuMetrics metrics = new DanmakuMetrics();
        DanmakuRoomManager roomManager = new DanmakuRoomManager(objectMapper, metrics);
        RoomBroadcaster roomBroadcaster = new RoomBroadcaster(cfg, roomManager, objectMapper, metrics);
        Clock fixedClock = Clock.fixed(Instant.parse("2026-12-02T10:00:00Z"), ZoneOffset.UTC);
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
                fixedClock);
        NettyServer server = new NettyServer(cfg, roomManager, roomBroadcaster, handler, metrics, fixedClock);

        server.start();
        try {
            assertTrue(server.awaitStarted(10, TimeUnit.SECONDS));
            HttpClient httpClient = HttpClient.newHttpClient();
            int port = server.getBoundPort();

            TestClient clientA = connect(httpClient, port, "/ws/bulletScreen/200010");
            assertOnlineCount(clientA.messages.poll(5, TimeUnit.SECONDS), 1);

            // 在 60s 合并窗口内第 2 名观众进房，应立即收到在线人数 2 快照，而非等待 60s
            TestClient clientB = connect(httpClient, port, "/ws/bulletScreen/200010");
            assertOnlineCount(clientB.messages.poll(2, TimeUnit.SECONDS), 2);
            // 房间内老观众 A 在合并窗口期内不会立即收到重复广播
            assertNull(clientA.messages.poll(150, TimeUnit.MILLISECONDS));
        } finally {
            server.stop();
        }
    }

    private TestClient connect(HttpClient client, int port, String path) throws Exception {
        BlockingQueue<String> messages = new LinkedBlockingQueue<>();
        CompletableFuture<Integer> closeCodeFuture = new CompletableFuture<>();
        WebSocket ws = client.newWebSocketBuilder()
                .buildAsync(
                        URI.create("ws://127.0.0.1:" + port + path),
                        new WebSocket.Listener() {
                            private final StringBuilder buffer = new StringBuilder();

                            @Override
                            public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
                                buffer.append(data);
                                if (last) {
                                    messages.offer(buffer.toString());
                                    buffer.setLength(0);
                                }
                                webSocket.request(1);
                                return CompletableFuture.completedFuture(null);
                            }

                            @Override
                            public CompletionStage<?> onClose(WebSocket webSocket, int statusCode, String reason) {
                                closeCodeFuture.complete(statusCode);
                                return CompletableFuture.completedFuture(null);
                            }
                        })
                .get(10, TimeUnit.SECONDS);
        return new TestClient(ws, messages, closeCodeFuture);
    }

    private void assertOnlineCount(String rawJson, int expectedCount) throws Exception {
        assertNotNull(rawJson);
        JsonNode node = objectMapper.readTree(rawJson);
        assertEquals(DanmakuProtocol.TYPE_ONLINE_COUNT, node.get("type").asInt());
        assertEquals(expectedCount, node.get("data").asInt());
    }

    private void awaitZeroRooms(DanmakuRoomManager roomManager) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 5000;
        while (roomManager.activeRoomCount() > 0 && System.currentTimeMillis() < deadline) {
            Thread.sleep(20);
        }
    }

    private void assertParamsError(Runnable action) {
        BusinessException ex = assertThrows(BusinessException.class, action::run);
        assertEquals(ErrorCode.PARAMS_ERROR.getCode(), ex.getCode());
    }

    private NettyDanmakuConfig validConfig() {
        NettyDanmakuConfig cfg = new NettyDanmakuConfig();
        cfg.setHost("127.0.0.1");
        cfg.setPort(0);
        cfg.setWebsocketPath("/ws/bulletScreen");
        cfg.setBossThreads(1);
        cfg.setWorkerThreads(1);
        cfg.setMaxHttpContentLength(65536);
        cfg.setMaxFramePayloadLength(16384);
        cfg.setBusinessThreads(2);
        cfg.setBusinessQueueCapacity(64);
        cfg.setBatchWindowMs(30);
        cfg.setBatchMaxItems(50);
        cfg.setBatchMaxBytes(16384);
        cfg.setOnlineCountCoalesceMs(30);
        cfg.setReaderIdleSeconds(60);
        cfg.setChannelWriteLimitBytesPerSec(1048576L);
        cfg.setChannelReadLimitBytesPerSec(1048576L);
        cfg.setTrafficCheckIntervalMs(1000L);
        cfg.setMetricsSampleIntervalMs(5000L);
        cfg.setShutdownQuietPeriodSeconds(0);
        cfg.setShutdownTimeoutSeconds(2);
        return cfg;
    }

    private record TestClient(
            WebSocket ws,
            BlockingQueue<String> messages,
            CompletableFuture<Integer> closeCodeFuture
    ) {
    }
}
