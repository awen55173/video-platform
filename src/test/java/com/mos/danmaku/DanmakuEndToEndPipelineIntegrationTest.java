package com.mos.danmaku;

import com.mos.testsupport.IntegrationTest;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mos.config.NettyDanmakuConfig;
import com.mos.config.RocketMqDanmakuConfig;
import com.mos.danmaku.consumer.DanmakuConsumer;
import com.mos.danmaku.gateway.DanmakuHandler;
import com.mos.danmaku.gateway.DanmakuMetrics;
import com.mos.danmaku.gateway.DanmakuProtocol;
import com.mos.danmaku.gateway.DanmakuRoomManager;
import com.mos.danmaku.gateway.NettyServer;
import com.mos.danmaku.gateway.RoomBroadcaster;
import com.mos.danmaku.model.event.DanmakuEvent;
import com.mos.danmaku.service.BulletIngestionService;
import com.mos.danmaku.service.BulletPayloadHasher;
import com.mos.danmaku.service.DanmakuPublisher;
import com.mos.infra.IdGenerator;
import com.mos.security.SessionAuthentication;
import com.mos.video.service.VideoLookup;
import org.apache.rocketmq.client.consumer.DefaultMQPushConsumer;
import org.apache.rocketmq.client.consumer.listener.ConsumeConcurrentlyContext;
import org.apache.rocketmq.client.consumer.listener.ConsumeConcurrentlyStatus;
import org.apache.rocketmq.client.consumer.listener.MessageListenerConcurrently;
import org.apache.rocketmq.common.message.MessageExt;
import org.apache.rocketmq.common.message.MessageQueue;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@IntegrationTest
class DanmakuEndToEndPipelineIntegrationTest {

    private static final long TEST_USER_ID = 1001L;
    private static final long TEST_VIDEO_ID = 200001L;
    private static final String VALID_AUTH = "Bearer viewer-token";
    private static final Instant FIXED_NOW = Instant.parse("2026-12-03T09:00:00Z");

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private BulletIngestionService bulletIngestionService;

    @Autowired
    private RocketMqDanmakuConfig rocketMqDanmakuConfig;

    @Autowired
    private VideoLookup videoLookup;

    @Autowired
    private IdGenerator idGenerator;

    @BeforeEach
    void setUpTablesAndSeedData() {
        jdbcTemplate.execute("""
                CREATE TABLE IF NOT EXISTS `user` (
                    `user_id`   BIGINT       NOT NULL PRIMARY KEY,
                    `nickname`  VARCHAR(64)  NOT NULL DEFAULT '',
                    `is_delete` TINYINT      NOT NULL DEFAULT 0
                )
                """);
        jdbcTemplate.execute("""
                CREATE TABLE IF NOT EXISTS `video` (
                    `video_id`    BIGINT        NOT NULL PRIMARY KEY,
                    `user_id`     BIGINT        NOT NULL,
                    `category_id` INT           NOT NULL DEFAULT 0,
                    `title`       VARCHAR(255)  NOT NULL DEFAULT '',
                    `cover_url`   VARCHAR(2048) NOT NULL DEFAULT '',
                    `file_url`    VARCHAR(2048) NOT NULL DEFAULT '',
                    `type`        TINYINT       NOT NULL DEFAULT 0,
                    `duration`    DOUBLE        NOT NULL DEFAULT 0,
                    `tags`        VARCHAR(2048) NOT NULL DEFAULT '[]',
                    `description` VARCHAR(4096) NOT NULL DEFAULT '',
                    `status`      TINYINT       NOT NULL DEFAULT 0,
                    `create_time` TIMESTAMP(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
                    `update_time` TIMESTAMP(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
                    `is_delete`   TINYINT       NOT NULL DEFAULT 0
                )
                """);
        // 若同 JVM 先前测试创建过精简版 video 表，补充 VideoMapper 查询所需的列
        jdbcTemplate.execute("ALTER TABLE `video` ADD COLUMN IF NOT EXISTS `category_id` INT NOT NULL DEFAULT 0");
        jdbcTemplate.execute("ALTER TABLE `video` ADD COLUMN IF NOT EXISTS `title` VARCHAR(255) NOT NULL DEFAULT ''");
        jdbcTemplate.execute("ALTER TABLE `video` ADD COLUMN IF NOT EXISTS `cover_url` VARCHAR(2048) NOT NULL DEFAULT ''");
        jdbcTemplate.execute("ALTER TABLE `video` ADD COLUMN IF NOT EXISTS `file_url` VARCHAR(2048) NOT NULL DEFAULT ''");
        jdbcTemplate.execute("ALTER TABLE `video` ADD COLUMN IF NOT EXISTS `type` TINYINT NOT NULL DEFAULT 0");
        jdbcTemplate.execute("ALTER TABLE `video` ADD COLUMN IF NOT EXISTS `duration` DOUBLE NOT NULL DEFAULT 0");
        jdbcTemplate.execute("ALTER TABLE `video` ADD COLUMN IF NOT EXISTS `tags` VARCHAR(2048) NOT NULL DEFAULT '[]'");
        jdbcTemplate.execute("ALTER TABLE `video` ADD COLUMN IF NOT EXISTS `description` VARCHAR(4096) NOT NULL DEFAULT ''");
        jdbcTemplate.execute("ALTER TABLE `video` ADD COLUMN IF NOT EXISTS `create_time` TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3)");
        jdbcTemplate.execute("ALTER TABLE `video` ADD COLUMN IF NOT EXISTS `update_time` TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3)");

        jdbcTemplate.execute("""
                CREATE TABLE IF NOT EXISTS `video_stats` (
                    `video_id`        BIGINT  NOT NULL PRIMARY KEY,
                    `bullet_count`    BIGINT  NOT NULL DEFAULT 0,
                    `bullet_revision` BIGINT  NOT NULL DEFAULT 0,
                    `is_delete`       TINYINT NOT NULL DEFAULT 0
                )
                """);
        jdbcTemplate.execute("""
                CREATE TABLE IF NOT EXISTS `bullet` (
                    `bullet_id`     BIGINT       NOT NULL PRIMARY KEY,
                    `video_id`      BIGINT       NOT NULL,
                    `user_id`       BIGINT       NOT NULL,
                    `content`       VARCHAR(512) NOT NULL DEFAULT '',
                    `color`         VARCHAR(32)  NOT NULL DEFAULT '#FFFFFF',
                    `playback_time` DOUBLE       NOT NULL DEFAULT 0,
                    `like_count`    BIGINT       NOT NULL DEFAULT 0,
                    `create_time`   TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3)
                )
                """);
        jdbcTemplate.execute("""
                CREATE TABLE IF NOT EXISTS `deleted_bullet` (
                    `bullet_id`    BIGINT       NOT NULL PRIMARY KEY,
                    `video_id`     BIGINT       NOT NULL,
                    `user_id`      BIGINT       NOT NULL,
                    `payload_hash` CHAR(64)     NOT NULL,
                    `deleted_at`   TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3)
                )
                """);

        jdbcTemplate.update("DELETE FROM deleted_bullet");
        jdbcTemplate.update("DELETE FROM bullet");
        jdbcTemplate.update("DELETE FROM video_stats");
        jdbcTemplate.update("DELETE FROM video");
        jdbcTemplate.update("DELETE FROM `user`");

        jdbcTemplate.update("INSERT INTO `user` (user_id, nickname, is_delete) VALUES (?, 'viewer1', 0)", TEST_USER_ID);
        jdbcTemplate.update("INSERT INTO `video` (video_id, user_id, status, is_delete) VALUES (?, ?, 2, 0)",
                TEST_VIDEO_ID, TEST_USER_ID);
        jdbcTemplate.update("INSERT INTO `video_stats` (video_id, bullet_count, bullet_revision, is_delete) VALUES (?, 0, 0, 0)",
                TEST_VIDEO_ID);
    }

    @Test
    void shouldAppearInHistoryWindowAfterWebSocketSendAndConsume() throws Exception {
        mockMvc.perform(get("/video/bullets/window")
                        .param("videoId", String.valueOf(TEST_VIDEO_ID))
                        .param("bucket", "0"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.version").value("0"))
                .andExpect(jsonPath("$.data.items.length()").value(0));

        InMemoryBroker broker = new InMemoryBroker();
        NettyServer server = startServer(broker);
        TestClient sender = null;
        TestClient watcher = null;
        try {
            HttpClient client = HttpClient.newHttpClient();
            int port = server.getBoundPort();
            sender = connectAndAwaitInitialSnapshot(client, port);
            watcher = connectAndAwaitInitialSnapshot(client, port);

            sendDanmaku(sender, "前方高能", "#FFCC00", 15.5);

            List<JsonNode> liveItems = awaitBroadcastItems(watcher, 1, 5000L);
            assertEquals(1, liveItems.size());
            String liveBulletId = liveItems.get(0).get("bulletId").asText();
            assertEquals("前方高能", liveItems.get(0).get("text").asText());

            List<MessageExt> mqMessages = broker.drain(1, 5000L);
            assertEquals(1, mqMessages.size());

            MessageListenerConcurrently listener = createConsumerListener();
            ConsumeConcurrentlyStatus status = listener.consumeMessage(mqMessages, contextWithQueue());
            assertEquals(ConsumeConcurrentlyStatus.CONSUME_SUCCESS, status);
            assertVideoStats(TEST_VIDEO_ID, 1L, 1L);

            mockMvc.perform(get("/video/bullets/window")
                            .param("videoId", String.valueOf(TEST_VIDEO_ID))
                            .param("bucket", "0"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(0))
                    .andExpect(jsonPath("$.data.version").value("1"))
                    .andExpect(jsonPath("$.data.items.length()").value(1))
                    .andExpect(jsonPath("$.data.items[0].bulletId").value(liveBulletId))
                    .andExpect(jsonPath("$.data.items[0].content").value("前方高能"))
                    .andExpect(jsonPath("$.data.items[0].color").value("#FFCC00"))
                    .andExpect(jsonPath("$.data.items[0].playbackTime").value(15.5));
        } finally {
            closeQuietly(sender, watcher);
            server.stop();
        }
    }

    @Test
    void shouldBroadcast100BulletsWhileConsumerStoppedThenPersistAll100OnStartup() throws Exception {
        InMemoryBroker broker = new InMemoryBroker();
        NettyServer server = startServer(broker);
        TestClient sender = null;
        TestClient watcher = null;
        try {
            HttpClient client = HttpClient.newHttpClient();
            int port = server.getBoundPort();
            sender = connectAndAwaitInitialSnapshot(client, port);
            watcher = connectAndAwaitInitialSnapshot(client, port);

            int totalBullets = 100;
            for (int i = 0; i < totalBullets; i++) {
                double playbackTime = 0.5 + i * 0.5;
                sendDanmaku(sender, "弹幕-" + i, "#FFFFFF", playbackTime);
            }

            // 消费者未启动期间，100 条弹幕均实时广播到位，数据库仍为 0 条
            List<JsonNode> liveItems = awaitBroadcastItems(watcher, totalBullets, 10_000L);
            assertEquals(totalBullets, liveItems.size());

            List<MessageExt> mqMessages = broker.drain(totalBullets, 10_000L);
            assertEquals(totalBullets, mqMessages.size());
            assertEquals(0, countBullets());

            // 启动消费者按每批 50 条分 2 批入库
            MessageListenerConcurrently listener = createConsumerListener();
            assertEquals(ConsumeConcurrentlyStatus.CONSUME_SUCCESS,
                    listener.consumeMessage(mqMessages.subList(0, 50), contextWithQueue()));
            assertEquals(ConsumeConcurrentlyStatus.CONSUME_SUCCESS,
                    listener.consumeMessage(mqMessages.subList(50, 100), contextWithQueue()));

            assertEquals(totalBullets, countBullets());
            assertVideoStats(TEST_VIDEO_ID, totalBullets, 2L);

            mockMvc.perform(get("/video/bullets/window")
                            .param("videoId", String.valueOf(TEST_VIDEO_ID))
                            .param("bucket", "0"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(0))
                    .andExpect(jsonPath("$.data.version").value("2"))
                    .andExpect(jsonPath("$.data.hasMore").value(false))
                    .andExpect(jsonPath("$.data.items.length()").value(totalBullets))
                    .andExpect(jsonPath("$.data.items[0].content").value("弹幕-0"))
                    .andExpect(jsonPath("$.data.items[99].content").value("弹幕-99"));
        } finally {
            closeQuietly(sender, watcher);
            server.stop();
        }
    }

    @Test
    void shouldPersistOnceAndIncrementCountOnceWhenSameMessageRedeliveredThreeTimes() throws Exception {
        InMemoryBroker broker = new InMemoryBroker();
        NettyServer server = startServer(broker);
        TestClient sender = null;
        try {
            HttpClient client = HttpClient.newHttpClient();
            sender = connectAndAwaitInitialSnapshot(client, server.getBoundPort());

            sendDanmaku(sender, "重复投递测试", "#00FFAA", 22.0);
            List<MessageExt> produced = broker.drain(1, 5000L);
            assertEquals(1, produced.size());
            MessageExt original = produced.get(0);

            MessageListenerConcurrently listener = createConsumerListener();
            for (int attempt = 1; attempt <= 3; attempt++) {
                MessageExt delivery = copyMessage(original);
                ConsumeConcurrentlyStatus status = listener.consumeMessage(List.of(delivery), contextWithQueue());
                assertEquals(ConsumeConcurrentlyStatus.CONSUME_SUCCESS, status);
            }

            assertEquals(1, countBullets());
            assertVideoStats(TEST_VIDEO_ID, 1L, 1L);

            mockMvc.perform(get("/video/bullets/window")
                            .param("videoId", String.valueOf(TEST_VIDEO_ID))
                            .param("bucket", "0"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(0))
                    .andExpect(jsonPath("$.data.version").value("1"))
                    .andExpect(jsonPath("$.data.items.length()").value(1))
                    .andExpect(jsonPath("$.data.items[0].content").value("重复投递测试"));
        } finally {
            closeQuietly(sender);
            server.stop();
        }
    }

    @Test
    void shouldNotResurrectDeletedBulletWhenOriginalMessageIsReplayed() throws Exception {
        InMemoryBroker broker = new InMemoryBroker();
        NettyServer server = startServer(broker);
        TestClient sender = null;
        try {
            HttpClient client = HttpClient.newHttpClient();
            sender = connectAndAwaitInitialSnapshot(client, server.getBoundPort());

            sendDanmaku(sender, "将被删除的弹幕", "#FF3366", 30.0);
            List<MessageExt> produced = broker.drain(1, 5000L);
            assertEquals(1, produced.size());
            MessageExt original = produced.get(0);

            MessageListenerConcurrently listener = createConsumerListener();
            assertEquals(ConsumeConcurrentlyStatus.CONSUME_SUCCESS,
                    listener.consumeMessage(List.of(copyMessage(original)), contextWithQueue()));
            assertEquals(1, countBullets());
            assertVideoStats(TEST_VIDEO_ID, 1L, 1L);

            // 模拟业务删除弹幕：物理删库 + 写入墓碑表 + 计数减一 + 版本号递增
            DanmakuEvent event = objectMapper.readValue(original.getBody(), DanmakuEvent.class);
            String payloadHash = BulletPayloadHasher.sha256Hex(event);
            jdbcTemplate.update("DELETE FROM bullet WHERE bullet_id = ?", event.bulletId());
            jdbcTemplate.update(
                    "INSERT INTO deleted_bullet (bullet_id, video_id, user_id, payload_hash, deleted_at) VALUES (?, ?, ?, ?, ?)",
                    event.bulletId(),
                    event.videoId(),
                    event.userId(),
                    payloadHash,
                    Timestamp.valueOf(LocalDateTime.ofInstant(FIXED_NOW, ZoneOffset.UTC))
            );
            jdbcTemplate.update(
                    "UPDATE video_stats SET bullet_count = 0, bullet_revision = 2 WHERE video_id = ?",
                    TEST_VIDEO_ID
            );

            mockMvc.perform(get("/video/bullets/window")
                            .param("videoId", String.valueOf(TEST_VIDEO_ID))
                            .param("bucket", "0"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(0))
                    .andExpect(jsonPath("$.data.version").value("2"))
                    .andExpect(jsonPath("$.data.items.length()").value(0));

            // 重放原始 MQ 消息，命中墓碑防复活
            assertEquals(ConsumeConcurrentlyStatus.CONSUME_SUCCESS,
                    listener.consumeMessage(List.of(copyMessage(original)), contextWithQueue()));
            assertEquals(0, countBullets());
            assertVideoStats(TEST_VIDEO_ID, 0L, 2L);

            mockMvc.perform(get("/video/bullets/window")
                            .param("videoId", String.valueOf(TEST_VIDEO_ID))
                            .param("bucket", "0"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(0))
                    .andExpect(jsonPath("$.data.version").value("2"))
                    .andExpect(jsonPath("$.data.items.length()").value(0));
        } finally {
            closeQuietly(sender);
            server.stop();
        }
    }

    private NettyServer startServer(DanmakuPublisher publisher) throws InterruptedException {
        NettyDanmakuConfig cfg = new NettyDanmakuConfig();
        cfg.setHost("127.0.0.1");
        cfg.setPort(0);
        cfg.setWebsocketPath("/ws/bulletScreen");
        cfg.setBossThreads(1);
        cfg.setWorkerThreads(1);
        cfg.setMaxHttpContentLength(65536);
        cfg.setMaxFramePayloadLength(16384);
        cfg.setBusinessThreads(2);
        cfg.setBusinessQueueCapacity(256);
        cfg.setBatchWindowMs(20);
        cfg.setBatchMaxItems(50);
        cfg.setBatchMaxBytes(4096);
        cfg.setOnlineCountCoalesceMs(30);
        cfg.setReaderIdleSeconds(60);
        cfg.setChannelWriteLimitBytesPerSec(1048576L);
        cfg.setChannelReadLimitBytesPerSec(1048576L);
        cfg.setTrafficCheckIntervalMs(1000L);
        cfg.setMetricsSampleIntervalMs(100L);
        cfg.setShutdownQuietPeriodSeconds(0);
        cfg.setShutdownTimeoutSeconds(2);

        SessionAuthentication auth = mock(SessionAuthentication.class);
        when(auth.authenticate(VALID_AUTH)).thenReturn(Optional.of(TEST_USER_ID));

        DanmakuMetrics metrics = new DanmakuMetrics();
        Clock fixedClock = Clock.fixed(FIXED_NOW, ZoneOffset.UTC);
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
                fixedClock
        );
        NettyServer server = new NettyServer(cfg, roomManager, roomBroadcaster, handler, metrics, fixedClock);
        server.start();
        assertTrue(server.awaitStarted(10, TimeUnit.SECONDS));
        return server;
    }

    private MessageListenerConcurrently createConsumerListener() {
        DefaultMQPushConsumer pushConsumer = mock(DefaultMQPushConsumer.class);
        DanmakuConsumer consumer = new DanmakuConsumer(objectMapper, bulletIngestionService, rocketMqDanmakuConfig);
        consumer.prepareStart(pushConsumer);
        ArgumentCaptor<MessageListenerConcurrently> captor = ArgumentCaptor.forClass(MessageListenerConcurrently.class);
        verify(pushConsumer).registerMessageListener(captor.capture());
        return captor.getValue();
    }

    private ConsumeConcurrentlyContext contextWithQueue() {
        ConsumeConcurrentlyContext ctx = new ConsumeConcurrentlyContext(
                new MessageQueue(rocketMqDanmakuConfig.getTopic(), "broker-a", 0));
        ctx.setDelayLevelWhenNextConsume(1);
        return ctx;
    }

    private void sendDanmaku(TestClient sender, String content, String color, double playbackTime) throws Exception {
        Map<String, Object> frame = new HashMap<>();
        frame.put("authorization", VALID_AUTH);
        frame.put("content", content);
        frame.put("color", color);
        frame.put("playbackTime", playbackTime);
        sender.ws.sendText(objectMapper.writeValueAsString(frame), true).get(5, TimeUnit.SECONDS);
    }

    private TestClient connectAndAwaitInitialSnapshot(HttpClient client, int port) throws Exception {
        BlockingQueue<String> messages = new LinkedBlockingQueue<>();
        CompletableFuture<Integer> closeCodeFuture = new CompletableFuture<>();
        WebSocket ws = client.newWebSocketBuilder()
                .buildAsync(
                        URI.create("ws://127.0.0.1:" + port + "/ws/bulletScreen/" + TEST_VIDEO_ID),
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
                        }
                )
                .get(10, TimeUnit.SECONDS);
        String snapshot = messages.poll(5, TimeUnit.SECONDS);
        assertNotNull(snapshot, "expected initial online count frame after joining room");
        return new TestClient(ws, messages, closeCodeFuture);
    }

    private List<JsonNode> awaitBroadcastItems(TestClient watcher, int expectedCount, long timeoutMs) throws Exception {
        List<JsonNode> collected = new ArrayList<>(expectedCount);
        Set<String> seenIds = new HashSet<>();
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs);
        while (collected.size() < expectedCount) {
            long remainingMs = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime());
            assertTrue(remainingMs > 0,
                    "timed out waiting for " + expectedCount + " live broadcast items, got " + collected.size());
            String raw = watcher.messages.poll(Math.min(remainingMs, 200L), TimeUnit.MILLISECONDS);
            if (raw == null) {
                continue;
            }
            JsonNode root = objectMapper.readTree(raw);
            if (!root.has("type") || root.get("type").asInt() != DanmakuProtocol.TYPE_DANMAKU_BATCH) {
                continue;
            }
            JsonNode items = root.path("data");
            if (!items.isArray()) {
                continue;
            }
            for (JsonNode item : items) {
                String bulletId = item.path("bulletId").asText();
                if (seenIds.add(bulletId)) {
                    collected.add(item);
                }
            }
        }
        return collected;
    }

    private MessageExt copyMessage(MessageExt source) {
        MessageExt copy = new MessageExt();
        copy.setMsgId(source.getMsgId());
        copy.setTopic(source.getTopic());
        copy.setKeys(source.getKeys());
        copy.setBody(source.getBody().clone());
        return copy;
    }

    private int countBullets() {
        Integer count = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bullet", Integer.class);
        return count == null ? 0 : count;
    }

    private void assertVideoStats(long videoId, long expectedCount, long expectedRevision) {
        Map<String, Object> stats = jdbcTemplate.queryForMap(
                "SELECT bullet_count, bullet_revision FROM video_stats WHERE video_id = ?", videoId);
        assertEquals(expectedCount, ((Number) stats.get("bullet_count")).longValue());
        assertEquals(expectedRevision, ((Number) stats.get("bullet_revision")).longValue());
    }

    private static void closeQuietly(TestClient... clients) {
        for (TestClient client : clients) {
            if (client != null) {
                try {
                    client.ws.sendClose(WebSocket.NORMAL_CLOSURE, "done").get(2, TimeUnit.SECONDS);
                } catch (Exception ignored) {
                    client.ws.abort();
                }
            }
        }
    }

    private final class InMemoryBroker implements DanmakuPublisher {

        private final AtomicLong msgSeq = new AtomicLong();
        private final BlockingQueue<MessageExt> queue = new LinkedBlockingQueue<>();

        @Override
        public void publish(DanmakuEvent event) {
            try {
                MessageExt msg = new MessageExt();
                msg.setMsgId("broker-msg-" + msgSeq.incrementAndGet());
                msg.setTopic(rocketMqDanmakuConfig.getTopic());
                msg.setKeys(String.valueOf(event.bulletId()));
                msg.setBody(objectMapper.writeValueAsBytes(event));
                queue.offer(msg);
            } catch (Exception ex) {
                throw new IllegalStateException("Failed to serialize DanmakuEvent in test broker", ex);
            }
        }

        List<MessageExt> drain(int expectedCount, long timeoutMs) throws InterruptedException {
            List<MessageExt> result = new ArrayList<>(expectedCount);
            long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs);
            while (result.size() < expectedCount) {
                long remainingMs = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime());
                assertTrue(remainingMs > 0,
                        "timed out draining " + expectedCount + " messages from broker, got " + result.size());
                MessageExt next = queue.poll(Math.min(remainingMs, 200L), TimeUnit.MILLISECONDS);
                if (next != null) {
                    result.add(next);
                }
            }
            return result;
        }
    }

    private record TestClient(
            WebSocket ws,
            BlockingQueue<String> messages,
            CompletableFuture<Integer> closeCodeFuture
    ) {
    }
}
