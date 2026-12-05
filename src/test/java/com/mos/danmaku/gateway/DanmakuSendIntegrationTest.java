package com.mos.danmaku.gateway;

import com.mos.testsupport.IntegrationTest;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mos.common.BusinessException;
import com.mos.common.ErrorCode;
import com.mos.config.NettyDanmakuConfig;
import com.mos.danmaku.model.event.DanmakuEvent;
import com.mos.danmaku.service.DanmakuPublisher;
import com.mos.infra.IdGenerator;
import com.mos.security.SessionAuthentication;
import com.mos.video.model.entity.Video;
import com.mos.video.service.VideoLookup;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@IntegrationTest
class DanmakuSendIntegrationTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final Instant fixedNow = Instant.parse("2026-12-02T10:15:30Z");
    private DanmakuMetrics currentMetrics;

    @Test
    void publishesBeforeBroadcastsAndStripsAuthorizationAcrossRoom() throws Exception {
        SessionAuthentication auth = mock(SessionAuthentication.class);
        VideoLookup videoLookup = mock(VideoLookup.class);
        DanmakuPublisher publisher = mock(DanmakuPublisher.class);
        IdGenerator idGenerator = new IdGenerator(1, 1);

        when(auth.authenticate("Bearer valid-token")).thenReturn(Optional.of(1001L));
        when(videoLookup.requirePublished(200001L)).thenReturn(new Video());

        NettyServer server = startServer(auth, videoLookup, idGenerator, publisher, 2, 64);
        try {
            HttpClient client = HttpClient.newHttpClient();
            int port = server.getBoundPort();

            // 发送方、同房间游客观察者、以及另一个房间的观察者
            TestClient sender = connect(client, port, "/ws/bulletScreen/200001");
            assertNotNull(sender.messages.poll(5, TimeUnit.SECONDS));

            TestClient guestWatcher = connect(client, port, "/ws/bulletScreen/200001");
            assertNotNull(sender.messages.poll(5, TimeUnit.SECONDS));
            assertNotNull(guestWatcher.messages.poll(5, TimeUnit.SECONDS));

            TestClient otherRoomWatcher = connect(client, port, "/ws/bulletScreen/200002");
            assertNotNull(otherRoomWatcher.messages.poll(5, TimeUnit.SECONDS));

            String payload = """
                    {
                      "authorization": "Bearer valid-token",
                      "userId": "1001",
                      "videoId": 200001,
                      "content": "  前方高能  ",
                      "playbackTime": 12.5,
                      "color": "#a1b2c3"
                    }
                    """;
            sender.ws.sendText(payload, true).get(5, TimeUnit.SECONDS);

            String broadcastToSender = pollRawOfType(sender, DanmakuProtocol.TYPE_DANMAKU_BATCH);
            String broadcastToGuest = pollRawOfType(guestWatcher, DanmakuProtocol.TYPE_DANMAKU_BATCH);
            assertNotNull(broadcastToSender);
            assertNotNull(broadcastToGuest);
            assertEquals(broadcastToSender, broadcastToGuest);
            assertNull(otherRoomWatcher.messages.poll(150, TimeUnit.MILLISECONDS));

            // 广播报文绝不能泄露 authorization/token
            assertFalse(broadcastToSender.contains("valid-token"));
            assertFalse(broadcastToSender.contains("authorization"));

            JsonNode root = objectMapper.readTree(broadcastToSender);
            assertEquals(DanmakuProtocol.TYPE_DANMAKU_BATCH, root.get("type").asInt());
            JsonNode item = root.get("data").get(0);
            assertEquals("1001", item.get("userId").asText());
            assertEquals("前方高能", item.get("text").asText());
            assertEquals("#A1B2C3", item.get("color").asText());
            assertEquals(12.5, item.get("playbackTime").asDouble());
            assertTrue(Long.parseLong(item.get("bulletId").asText()) > 0);

            ArgumentCaptor<DanmakuEvent> eventCaptor = ArgumentCaptor.forClass(DanmakuEvent.class);
            verify(publisher, times(1)).publish(eventCaptor.capture());
            DanmakuEvent published = eventCaptor.getValue();
            assertEquals(Long.parseLong(item.get("bulletId").asText()), published.bulletId());
            assertEquals(200001L, published.videoId());
            assertEquals(1001L, published.userId());
            assertEquals("前方高能", published.content());
            assertEquals("#A1B2C3", published.color());
            assertEquals(12.5, published.playbackTime());
            assertEquals(fixedNow, published.createdAt());

            DanmakuMetrics.MetricsSnapshot snap = currentMetrics.snapshot();
            assertEquals(1L, snap.framesReceived());
            assertEquals(1L, snap.publishSuccess());
            assertEquals(1L, snap.broadcastBatches());
            assertEquals(1L, snap.broadcastItems());
            assertEquals(2L, snap.broadcastRecipients());
            assertEquals(1L, snap.stageLatencies().get(DanmakuMetrics.Stage.AUTH).count());
            assertEquals(1L, snap.stageLatencies().get(DanmakuMetrics.Stage.VIDEO_CHECK).count());
            assertEquals(1L, snap.stageLatencies().get(DanmakuMetrics.Stage.PUBLISH).count());
        } finally {
            server.stop();
        }
    }

    @Test
    void returns401OnInvalidAuthAndKeepsConnectionOpen() throws Exception {
        SessionAuthentication auth = mock(SessionAuthentication.class);
        VideoLookup videoLookup = mock(VideoLookup.class);
        DanmakuPublisher publisher = mock(DanmakuPublisher.class);

        when(auth.authenticate("Bearer expired-token")).thenReturn(Optional.empty());
        when(auth.authenticate("Bearer valid-token")).thenReturn(Optional.of(1001L));
        when(videoLookup.requirePublished(200001L)).thenReturn(new Video());

        NettyServer server = startServer(auth, videoLookup, new IdGenerator(1, 1), publisher, 2, 64);
        try {
            TestClient client = connect(HttpClient.newHttpClient(), server.getBoundPort(), "/ws/bulletScreen/200001");
            assertNotNull(client.messages.poll(5, TimeUnit.SECONDS));

            // 过期 token -> 401 且连接不断开
            client.ws.sendText("""
                    {"authorization":"Bearer expired-token","content":"hi","playbackTime":1.0}
                    """, true).get(5, TimeUnit.SECONDS);

            JsonNode authErr = objectMapper.readTree(client.messages.poll(5, TimeUnit.SECONDS));
            assertEquals(DanmakuProtocol.TYPE_AUTH_EXPIRED, authErr.get("type").asInt());
            assertFalse(client.closeCodeFuture.isDone());
            verify(publisher, never()).publish(any());

            // 使用同一连接换新 token 后可继续发送
            client.ws.sendText("""
                    {"authorization":"Bearer valid-token","content":"recovered","playbackTime":2.0}
                    """, true).get(5, TimeUnit.SECONDS);

            JsonNode okNode = objectMapper.readTree(client.messages.poll(5, TimeUnit.SECONDS));
            assertEquals(DanmakuProtocol.TYPE_DANMAKU_BATCH, okNode.get("type").asInt());
            assertEquals("recovered", okNode.get("data").get(0).get("text").asText());
            assertEquals("#FFFFFF", okNode.get("data").get(0).get("color").asText());
        } finally {
            server.stop();
        }
    }

    @Test
    void validatesStrictJsonIdsFieldsAndPublishFailureWithoutBroadcast() throws Exception {
        SessionAuthentication auth = mock(SessionAuthentication.class);
        VideoLookup videoLookup = mock(VideoLookup.class);
        DanmakuPublisher publisher = mock(DanmakuPublisher.class);

        when(auth.authenticate("Bearer valid-token")).thenReturn(Optional.of(1001L));
        when(videoLookup.requirePublished(200001L)).thenReturn(new Video());
        when(videoLookup.requirePublished(200002L))
                .thenThrow(new BusinessException(ErrorCode.NOT_FOUND_ERROR, "视频不存在或未发布"));

        NettyServer server = startServer(auth, videoLookup, new IdGenerator(1, 1), publisher, 2, 64);
        try {
            HttpClient httpClient = HttpClient.newHttpClient();
            int port = server.getBoundPort();

            TestClient client = connect(httpClient, port, "/ws/bulletScreen/200001");
            assertNotNull(client.messages.poll(5, TimeUnit.SECONDS));

            TestClient watcher = connect(httpClient, port, "/ws/bulletScreen/200001");
            assertNotNull(client.messages.poll(5, TimeUnit.SECONDS));
            assertNotNull(watcher.messages.poll(5, TimeUnit.SECONDS));

            // 1) 重复键 JSON
            assertErrorFrame(client, """
                    {"authorization":"Bearer valid-token","content":"a","content":"b","playbackTime":1}
                    """);
            // 2) 尾部残留 token
            assertErrorFrame(client, """
                    {"authorization":"Bearer valid-token","content":"a","playbackTime":1} trailing
                    """);
            // 3) userId 不一致
            assertErrorFrame(client, """
                    {"authorization":"Bearer valid-token","userId":"9999","content":"a","playbackTime":1}
                    """);
            // 4) videoId 与连接房间不一致
            assertErrorFrame(client, """
                    {"authorization":"Bearer valid-token","videoId":"200002","content":"a","playbackTime":1}
                    """);
            // 5) 非法颜色
            assertErrorFrame(client, """
                    {"authorization":"Bearer valid-token","content":"a","playbackTime":1,"color":"red"}
                    """);
            // 6) 负数时间点
            assertErrorFrame(client, """
                    {"authorization":"Bearer valid-token","content":"a","playbackTime":-0.1}
                    """);
            // 7) 空白内容
            assertErrorFrame(client, """
                    {"authorization":"Bearer valid-token","content":"   ","playbackTime":1}
                    """);

            // 8) 视频不存在或未发布
            TestClient unpublishedRoomClient = connect(httpClient, port, "/ws/bulletScreen/200002");
            assertNotNull(unpublishedRoomClient.messages.poll(5, TimeUnit.SECONDS));
            assertErrorFrame(unpublishedRoomClient, """
                    {"authorization":"Bearer valid-token","content":"a","playbackTime":1}
                    """);

            // 9) 发布器抛异常 -> 返回 400 且绝不广播给观察者
            doThrow(new RuntimeException("broker down")).when(publisher).publish(any());
            assertErrorFrame(client, """
                    {"authorization":"Bearer valid-token","content":"cannot broadcast","playbackTime":3}
                    """);
            assertNull(pollRawOfType(watcher, DanmakuProtocol.TYPE_DANMAKU_BATCH, 200L));

            DanmakuMetrics.MetricsSnapshot snap = currentMetrics.snapshot();
            assertEquals(8L, snap.validationErrors());
            assertEquals(1L, snap.publishFailures());
            assertEquals(0L, snap.broadcastBatches());
        } finally {
            server.stop();
        }
    }

    @Test
    void rejectsOverflowWithBusyErrorUnderBackpressure() throws Exception {
        SessionAuthentication auth = mock(SessionAuthentication.class);
        VideoLookup videoLookup = mock(VideoLookup.class);
        DanmakuPublisher publisher = mock(DanmakuPublisher.class);

        when(auth.authenticate("Bearer valid-token")).thenReturn(Optional.of(1001L));
        when(videoLookup.requirePublished(200001L)).thenReturn(new Video());

        CountDownLatch inWorkerLatch = new CountDownLatch(1);
        CountDownLatch releaseWorkerLatch = new CountDownLatch(1);
        doAnswer(invocation -> {
            inWorkerLatch.countDown();
            if (!releaseWorkerLatch.await(5, TimeUnit.SECONDS)) {
                throw new IllegalStateException("timed out waiting for release");
            }
            return null;
        }).when(publisher).publish(any());

        // 1 个业务线程 + 容量 1 的队列 -> 第 1 条执行中，第 2 条占满队列，第 3 条立即背压拒绝
        NettyServer server = startServer(auth, videoLookup, new IdGenerator(1, 1), publisher, 1, 1);
        try {
            TestClient client = connect(HttpClient.newHttpClient(), server.getBoundPort(), "/ws/bulletScreen/200001");
            assertNotNull(client.messages.poll(5, TimeUnit.SECONDS));

            String validFrame = """
                    {"authorization":"Bearer valid-token","content":"busy test","playbackTime":1.0}
                    """;
            client.ws.sendText(validFrame, true).get(5, TimeUnit.SECONDS);
            assertTrue(inWorkerLatch.await(5, TimeUnit.SECONDS));

            // 第 2 条进入容量为 1 的队列
            client.ws.sendText(validFrame, true).get(5, TimeUnit.SECONDS);
            // 第 3 条溢出，立即触发服务繁忙 400
            client.ws.sendText(validFrame, true).get(5, TimeUnit.SECONDS);

            boolean sawBusy = false;
            int batchCount = 0;
            // 第 3 条会立即以 400 返回，等待定时采样捕获排队水位 1 后再释放门栓
            JsonNode firstResp = pollJsonOfType(client, DanmakuProtocol.TYPE_ERROR);
            sawBusy = firstResp.get("data").asText().contains("服务繁忙");
            assertTrue(sawBusy, "Expected immediate busy rejection 400 before releasing worker");

            long sampleDeadline = System.currentTimeMillis() + 2000;
            while (currentMetrics.snapshot().maxSampledBusinessQueueSize() < 1
                    && System.currentTimeMillis() < sampleDeadline) {
                Thread.sleep(20);
            }
            assertTrue(currentMetrics.snapshot().maxSampledBusinessQueueSize() >= 1);
            assertEquals(1L, currentMetrics.snapshot().rejectedQueueFull());

            releaseWorkerLatch.countDown();
            long deadline = System.currentTimeMillis() + 5000;
            while (batchCount < 2 && System.currentTimeMillis() < deadline) {
                String msg = client.messages.poll(200, TimeUnit.MILLISECONDS);
                if (msg == null) {
                    continue;
                }
                JsonNode node = objectMapper.readTree(msg);
                if (node.get("type").asInt() == DanmakuProtocol.TYPE_DANMAKU_BATCH) {
                    batchCount += node.get("data").size();
                }
            }
            assertEquals(2, batchCount);
            assertEquals(3L, currentMetrics.snapshot().framesReceived());
            assertEquals(2L, currentMetrics.snapshot().publishSuccess());
        } finally {
            releaseWorkerLatch.countDown();
            server.stop();
        }
    }

    @Test
    void batchesRapidDanmakuFramesInOrderOverWebSocket() throws Exception {
        SessionAuthentication auth = mock(SessionAuthentication.class);
        VideoLookup videoLookup = mock(VideoLookup.class);
        DanmakuPublisher publisher = mock(DanmakuPublisher.class);

        when(auth.authenticate("Bearer valid-token")).thenReturn(Optional.of(1001L));
        when(videoLookup.requirePublished(200001L)).thenReturn(new Video());

        // 设置大时间窗 5000ms 与条数阈值 3：若非合批触发，测试将在 poll 时无法凑齐一帧
        NettyServer server = startServer(auth, videoLookup, new IdGenerator(1, 1), publisher, 1, 64, 5000, 3);
        try {
            HttpClient httpClient = HttpClient.newHttpClient();
            int port = server.getBoundPort();

            TestClient sender = connect(httpClient, port, "/ws/bulletScreen/200001");
            assertNotNull(sender.messages.poll(5, TimeUnit.SECONDS));
            TestClient watcher = connect(httpClient, port, "/ws/bulletScreen/200001");
            assertNotNull(sender.messages.poll(5, TimeUnit.SECONDS));
            assertNotNull(watcher.messages.poll(5, TimeUnit.SECONDS));

            for (int i = 1; i <= 3; i++) {
                String frame = """
                        {"authorization":"Bearer valid-token","content":"batch-%d","playbackTime":%d.0}
                        """.formatted(i, i);
                sender.ws.sendText(frame, true).get(5, TimeUnit.SECONDS);
            }

            List<String> receivedTexts = new ArrayList<>();
            long deadline = System.currentTimeMillis() + 3000;
            while (receivedTexts.isEmpty() && System.currentTimeMillis() < deadline) {
                String msg = watcher.messages.poll(200, TimeUnit.MILLISECONDS);
                if (msg == null) {
                    continue;
                }
                JsonNode node = objectMapper.readTree(msg);
                if (node.get("type").asInt() == DanmakuProtocol.TYPE_DANMAKU_BATCH) {
                    assertEquals(3, node.get("data").size());
                    for (JsonNode item : node.get("data")) {
                        receivedTexts.add(item.get("text").asText());
                    }
                }
            }
            assertEquals(List.of("batch-1", "batch-2", "batch-3"), receivedTexts);
        } finally {
            server.stop();
        }
    }

    @Test
    void returnsErrorAndRecordsAuthDurationWhenAuthServiceThrows() throws Exception {
        SessionAuthentication auth = mock(SessionAuthentication.class);
        VideoLookup videoLookup = mock(VideoLookup.class);
        DanmakuPublisher publisher = mock(DanmakuPublisher.class);

        when(auth.authenticate("Bearer redis-down-token")).thenThrow(new RuntimeException("redis timeout"));

        NettyServer server = startServer(auth, videoLookup, new IdGenerator(1, 1), publisher, 2, 64);
        try {
            TestClient client = connect(HttpClient.newHttpClient(), server.getBoundPort(), "/ws/bulletScreen/200001");
            assertNotNull(pollRawOfType(client, DanmakuProtocol.TYPE_ONLINE_COUNT));

            client.ws.sendText("""
                    {"authorization":"Bearer redis-down-token","content":"hello","playbackTime":1.0}
                    """, true).get(5, TimeUnit.SECONDS);

            JsonNode errNode = pollJsonOfType(client, DanmakuProtocol.TYPE_ERROR);
            assertEquals("弹幕服务暂不可用，请稍后重试", errNode.get("data").asText());
            assertFalse(client.closeCodeFuture.isDone());
            verify(publisher, never()).publish(any());

            DanmakuMetrics.MetricsSnapshot snap = currentMetrics.snapshot();
            assertEquals(1L, snap.authFailures());
            assertEquals(1L, snap.stageLatencies().get(DanmakuMetrics.Stage.AUTH).count());
        } finally {
            server.stop();
        }
    }

    @Test
    void drainsInFlightPublishAndFlushesBatchBeforeClosingOnStop() throws Exception {
        SessionAuthentication auth = mock(SessionAuthentication.class);
        VideoLookup videoLookup = mock(VideoLookup.class);
        DanmakuPublisher publisher = mock(DanmakuPublisher.class);

        when(auth.authenticate("Bearer valid-token")).thenReturn(Optional.of(1001L));
        when(videoLookup.requirePublished(200001L)).thenReturn(new Video());

        CountDownLatch inPublishLatch = new CountDownLatch(1);
        CountDownLatch releasePublishLatch = new CountDownLatch(1);
        doAnswer(invocation -> {
            inPublishLatch.countDown();
            if (!releasePublishLatch.await(5, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Timed out waiting to release publish");
            }
            return null;
        }).when(publisher).publish(any());

        // 长合批窗口 5000ms 确保弹幕在停机刷批阶段发出，而非提前时间窗发出
        NettyServer server = startServer(auth, videoLookup, new IdGenerator(1, 1), publisher, 1, 16, 5000, 50);
        TestClient watcher = null;
        Thread stopThread = null;
        try {
            HttpClient httpClient = HttpClient.newHttpClient();
            int port = server.getBoundPort();
            TestClient sender = connect(httpClient, port, "/ws/bulletScreen/200001");
            assertNotNull(pollRawOfType(sender, DanmakuProtocol.TYPE_ONLINE_COUNT));
            watcher = connect(httpClient, port, "/ws/bulletScreen/200001");
            assertNotNull(pollRawOfType(watcher, DanmakuProtocol.TYPE_ONLINE_COUNT));

            sender.ws.sendText("""
                    {"authorization":"Bearer valid-token","content":"in-flight before stop","playbackTime":4.5}
                    """, true).get(5, TimeUnit.SECONDS);
            assertTrue(inPublishLatch.await(5, TimeUnit.SECONDS));

            // 停机等待在途 publish -> enqueue 完成后再刷批与关闭连接
            stopThread = new Thread(server::stop, "test-stop-driver");
            stopThread.start();
            Thread.sleep(100);
            assertFalse(watcher.closeCodeFuture.isDone());

            releasePublishLatch.countDown();
            stopThread.join(5000);
            assertFalse(stopThread.isAlive());

            JsonNode batchNode = pollJsonOfType(watcher, DanmakuProtocol.TYPE_DANMAKU_BATCH);
            assertEquals("in-flight before stop", batchNode.get("data").get(0).get("text").asText());
            assertEquals(1L, currentMetrics.snapshot().publishSuccess());
            assertEquals(1L, currentMetrics.snapshot().broadcastBatches());
        } finally {
            releasePublishLatch.countDown();
            if (stopThread != null) {
                stopThread.join(2000);
            }
            server.stop();
        }
    }

    private void assertErrorFrame(TestClient client, String payload) throws Exception {
        client.ws.sendText(payload, true).get(5, TimeUnit.SECONDS);
        JsonNode node = pollJsonOfType(client, DanmakuProtocol.TYPE_ERROR);
        assertEquals(DanmakuProtocol.TYPE_ERROR, node.get("type").asInt());
    }

    private JsonNode pollJsonOfType(TestClient client, int expectedType) throws Exception {
        String raw = pollRawOfType(client, expectedType);
        assertNotNull(raw, "Timed out waiting for message type " + expectedType);
        return objectMapper.readTree(raw);
    }

    private String pollRawOfType(TestClient client, int expectedType) throws Exception {
        return pollRawOfType(client, expectedType, 5000L);
    }

    private String pollRawOfType(TestClient client, int expectedType, long timeoutMs) throws Exception {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            long remaining = Math.max(1L, deadline - System.currentTimeMillis());
            String msg = client.messages.poll(Math.min(remaining, 200L), TimeUnit.MILLISECONDS);
            if (msg == null) {
                continue;
            }
            JsonNode node = objectMapper.readTree(msg);
            if (node.has("type") && node.get("type").asInt() == expectedType) {
                return msg;
            }
        }
        return null;
    }

    private NettyServer startServer(
            SessionAuthentication auth,
            VideoLookup videoLookup,
            IdGenerator idGenerator,
            DanmakuPublisher publisher,
            int businessThreads,
            int businessQueueCapacity) throws InterruptedException {
        return startServer(auth, videoLookup, idGenerator, publisher, businessThreads, businessQueueCapacity, 30, 50);
    }

    private NettyServer startServer(
            SessionAuthentication auth,
            VideoLookup videoLookup,
            IdGenerator idGenerator,
            DanmakuPublisher publisher,
            int businessThreads,
            int businessQueueCapacity,
            int batchWindowMs,
            int batchMaxItems) throws InterruptedException {
        NettyDanmakuConfig cfg = new NettyDanmakuConfig();
        cfg.setHost("127.0.0.1");
        cfg.setPort(0);
        cfg.setWebsocketPath("/ws/bulletScreen");
        cfg.setBossThreads(1);
        cfg.setWorkerThreads(1);
        cfg.setMaxHttpContentLength(65536);
        cfg.setMaxFramePayloadLength(16384);
        cfg.setBusinessThreads(businessThreads);
        cfg.setBusinessQueueCapacity(businessQueueCapacity);
        cfg.setBatchWindowMs(batchWindowMs);
        cfg.setBatchMaxItems(batchMaxItems);
        cfg.setBatchMaxBytes(16384);
        cfg.setOnlineCountCoalesceMs(30);
        cfg.setReaderIdleSeconds(60);
        cfg.setChannelWriteLimitBytesPerSec(1048576L);
        cfg.setChannelReadLimitBytesPerSec(1048576L);
        cfg.setTrafficCheckIntervalMs(1000L);
        cfg.setMetricsSampleIntervalMs(100L);
        cfg.setShutdownQuietPeriodSeconds(0);
        cfg.setShutdownTimeoutSeconds(2);

        DanmakuMetrics metrics = new DanmakuMetrics();
        this.currentMetrics = metrics;
        Clock fixedClock = Clock.fixed(fixedNow, ZoneOffset.UTC);
        DanmakuRoomManager roomManager = new DanmakuRoomManager(objectMapper, metrics);
        RoomBroadcaster roomBroadcaster = new RoomBroadcaster(cfg, roomManager, objectMapper, metrics);
        DanmakuHandler handler = new DanmakuHandler(
                cfg,
                roomManager,
                roomBroadcaster,
                objectMapper,
                auth,
                videoLookup,
                idGenerator,
                publisher,
                metrics,
                fixedClock);
        NettyServer server = new NettyServer(cfg, roomManager, roomBroadcaster, handler, metrics, fixedClock);
        server.start();
        assertTrue(server.awaitStarted(10, TimeUnit.SECONDS));
        return server;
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

    private record TestClient(
            WebSocket ws,
            BlockingQueue<String> messages,
            CompletableFuture<Integer> closeCodeFuture
    ) {
    }
}
