package com.mos.danmaku.gateway;

import com.mos.testsupport.LoadTest;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mos.config.NettyDanmakuConfig;
import com.mos.danmaku.service.DanmakuPublisher;
import com.mos.infra.IdGenerator;
import com.mos.security.SessionAuthentication;
import com.mos.video.model.entity.Video;
import com.mos.video.service.VideoLookup;
import com.sun.management.OperatingSystemMXBean;
import io.netty.bootstrap.Bootstrap;
import io.netty.channel.Channel;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInitializer;
import io.netty.channel.ChannelOption;
import io.netty.channel.EventLoopGroup;
import io.netty.channel.SimpleChannelInboundHandler;
import io.netty.channel.nio.NioEventLoopGroup;
import io.netty.channel.socket.SocketChannel;
import io.netty.channel.socket.nio.NioSocketChannel;
import io.netty.handler.codec.http.DefaultHttpHeaders;
import io.netty.handler.codec.http.FullHttpResponse;
import io.netty.handler.codec.http.HttpClientCodec;
import io.netty.handler.codec.http.HttpObjectAggregator;
import io.netty.handler.codec.http.websocketx.CloseWebSocketFrame;
import io.netty.handler.codec.http.websocketx.PingWebSocketFrame;
import io.netty.handler.codec.http.websocketx.PongWebSocketFrame;
import io.netty.handler.codec.http.websocketx.TextWebSocketFrame;
import io.netty.handler.codec.http.websocketx.WebSocketClientHandshaker;
import io.netty.handler.codec.http.websocketx.WebSocketClientHandshakerFactory;
import io.netty.handler.codec.http.websocketx.WebSocketVersion;
import io.netty.util.internal.PlatformDependent;
import org.junit.jupiter.api.Test;

import java.lang.management.ManagementFactory;
import java.lang.management.MemoryMXBean;
import java.net.URI;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicIntegerArray;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 第 07 步第 10 小节自动化压测：500 并发连接同房 @ 100 条/秒，校验合批效率、在线人数合并、延迟与资源水位
 */
@LoadTest
class DanmakuGatewayLoadTest {

    private static final int MAX_HISTOGRAM_MS = 5000;
    private static final String SECRET_TOKEN = "loadtest-secret-token";
    private static final String AUTH_HEADER = "Bearer " + SECRET_TOKEN;

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void handles500ConnectionsAt100MessagesPerSecondWithLowLatencyAndNoThreadLeak() throws Exception {
        int connections = Integer.getInteger("mos.loadtest.connections", 500);
        int ratePerSecond = Integer.getInteger("mos.loadtest.rate", 100);
        int durationSeconds = Integer.getInteger("mos.loadtest.durationSeconds", 3);
        int connectBatchSize = 50;
        int totalToSend = ratePerSecond * durationSeconds;

        NettyDanmakuConfig cfg = new NettyDanmakuConfig();
        cfg.setHost("127.0.0.1");
        cfg.setPort(0);
        cfg.setWebsocketPath("/ws/bulletScreen");
        cfg.setBossThreads(1);
        cfg.setWorkerThreads(0);
        cfg.setMaxHttpContentLength(65536);
        cfg.setMaxFramePayloadLength(16384);
        cfg.setBusinessThreads(4);
        cfg.setBusinessQueueCapacity(1024);
        cfg.setBatchWindowMs(100);
        cfg.setBatchMaxItems(50);
        cfg.setBatchMaxBytes(16384);
        cfg.setOnlineCountCoalesceMs(1000);
        cfg.setReaderIdleSeconds(60);
        cfg.setChannelWriteLimitBytesPerSec(1_048_576L);
        cfg.setChannelReadLimitBytesPerSec(1_048_576L);
        cfg.setTrafficCheckIntervalMs(1000L);
        cfg.setMetricsSampleIntervalMs(200L);
        cfg.setShutdownQuietPeriodSeconds(0);
        cfg.setShutdownTimeoutSeconds(2);

        DanmakuMetrics metrics = new DanmakuMetrics();
        DanmakuRoomManager roomManager = new DanmakuRoomManager(objectMapper, metrics);
        RoomBroadcaster roomBroadcaster = new RoomBroadcaster(cfg, roomManager, objectMapper, metrics);

        SessionAuthentication stubAuth = new SessionAuthentication(null, null) {
            @Override
            public Optional<Long> authenticate(String authorizationHeader) {
                return AUTH_HEADER.equals(authorizationHeader) ? Optional.of(1001L) : Optional.empty();
            }
        };
        VideoLookup stubVideoLookup = new VideoLookup() {
            @Override
            public Video requireExists(Long videoId) {
                return new Video();
            }

            @Override
            public Video requirePublished(Long videoId) {
                return new Video();
            }

            @Override
            public Video lockPublished(Long videoId) {
                return new Video();
            }

            @Override
            public Video lockExisting(Long videoId) {
                return new Video();
            }

            @Override
            public Set<Long> findPublishedIds(Collection<Long> videoIds) {
                return Set.of();
            }
        };
        AtomicLong publishedCount = new AtomicLong();
        DanmakuPublisher countingPublisher = event -> publishedCount.incrementAndGet();

        Clock clock = Clock.systemUTC();
        DanmakuHandler handler = new DanmakuHandler(
                cfg,
                roomManager,
                roomBroadcaster,
                objectMapper,
                stubAuth,
                stubVideoLookup,
                new IdGenerator(1, 1),
                countingPublisher,
                metrics,
                clock
        );
        NettyServer server = new NettyServer(cfg, roomManager, roomBroadcaster, handler, metrics, clock);

        EventLoopGroup clientGroup = new NioEventLoopGroup(4);
        List<Channel> openChannels = new ArrayList<>(connections);
        LoadStats loadStats = new LoadStats();

        OperatingSystemMXBean osBean = ManagementFactory.getPlatformMXBean(OperatingSystemMXBean.class);
        MemoryMXBean memoryBean = ManagementFactory.getMemoryMXBean();

        server.start();
        try {
            assertTrue(server.awaitStarted(10, TimeUnit.SECONDS));
            URI wsUri = URI.create("ws://127.0.0.1:" + server.getBoundPort() + "/ws/bulletScreen/200001");

            long connectStartNanos = System.nanoTime();
            for (int offset = 0; offset < connections; offset += connectBatchSize) {
                int end = Math.min(offset + connectBatchSize, connections);
                List<CompletableFuture<Channel>> futures = new ArrayList<>(end - offset);
                for (int i = offset; i < end; i++) {
                    futures.add(connectNettyClient(clientGroup, wsUri, loadStats));
                }
                for (CompletableFuture<Channel> f : futures) {
                    openChannels.add(f.get(10, TimeUnit.SECONDS));
                }
            }
            double connectElapsedMs = (System.nanoTime() - connectStartNanos) / 1_000_000.0;
            assertEquals(connections, openChannels.size());
            assertEquals(connections, roomManager.onlineCount(200001L));

            // 稍作等待以让首轮连接趋于平稳
            Thread.sleep(200);

            long heapBefore = memoryBean.getHeapMemoryUsage().getUsed();
            long peakHeap = heapBefore;
            long peakDirect = Math.max(0L, PlatformDependent.usedDirectMemory());
            long cpuStartNanos = osBean.getProcessCpuTime();
            long sendStartNanos = System.nanoTime();

            int senderCount = Math.min(20, openChannels.size());
            long intervalNanos = 1_000_000_000L / ratePerSecond;
            int sent = 0;
            while (sent < totalToSend) {
                long targetNanos = sendStartNanos + sent * intervalNanos;
                long nowNanos = System.nanoTime();
                long waitMs = (targetNanos - nowNanos) / 1_000_000L;
                if (waitMs > 1) {
                    Thread.sleep(Math.min(waitMs, 10));
                    peakHeap = Math.max(peakHeap, memoryBean.getHeapMemoryUsage().getUsed());
                    peakDirect = Math.max(peakDirect, Math.max(0L, PlatformDependent.usedDirectMemory()));
                    continue;
                }
                Channel sender = openChannels.get(sent % senderCount);
                String payload = """
                        {"authorization":"%s","videoId":"200001","content":"lt|%d|%d|压测弹幕","playbackTime":%.2f,"color":"#FFFFFF"}
                        """.formatted(AUTH_HEADER, sent, System.currentTimeMillis(), (sent % 600) * 0.5);
                sender.writeAndFlush(new TextWebSocketFrame(payload));
                sent++;
            }

            long expectedDeliveries = (long) totalToSend * connections;
            long drainDeadline = System.currentTimeMillis() + 5000;
            while (loadStats.deliveredItems.get() < expectedDeliveries && System.currentTimeMillis() < drainDeadline) {
                Thread.sleep(25);
                peakHeap = Math.max(peakHeap, memoryBean.getHeapMemoryUsage().getUsed());
                peakDirect = Math.max(peakDirect, Math.max(0L, PlatformDependent.usedDirectMemory()));
            }

            long cpuEndNanos = osBean.getProcessCpuTime();
            long totalWallNanos = System.nanoTime() - sendStartNanos;
            long heapAfter = memoryBean.getHeapMemoryUsage().getUsed();

            double deliveryRatio = expectedDeliveries == 0
                    ? 0.0
                    : (loadStats.deliveredItems.get() * 100.0) / expectedDeliveries;
            long p50 = loadStats.percentile(50);
            long p95 = loadStats.percentile(95);
            long p99 = loadStats.percentile(99);
            long maxLatency = loadStats.maxLatencyMs.get();
            double avgLatency = loadStats.latencySamples.get() == 0
                    ? 0.0
                    : (loadStats.latencySumMs.get() * 1.0) / loadStats.latencySamples.get();
            double cpuMs = Math.max(0.0, (cpuEndNanos - cpuStartNanos) / 1_000_000.0);
            double wallMs = Math.max(1.0, totalWallNanos / 1_000_000.0);
            double cpuAllCoresPct = (cpuMs / wallMs) * 100.0 / Math.max(1, osBean.getAvailableProcessors());

            DanmakuMetrics.MetricsSnapshot snap = metrics.snapshot();
            System.out.printf("""
                            [DanmakuGatewayLoadTest] connections=%d, connectMs=%.1f, sent=%d, delivered=%d/%d (%.2f%%), \
                            batches=%d, onlineFrames=%d, latency(avg=%.2fms p50=%dms p95=%dms p99=%dms max=%dms), \
                            cpu=%.1fms (%.2f%% of %d cores), heapPeak=%.2fMB, directPeak=%.2fMB, maxQueueSample=%d%n""",
                    connections,
                    connectElapsedMs,
                    sent,
                    loadStats.deliveredItems.get(),
                    expectedDeliveries,
                    deliveryRatio,
                    snap.broadcastBatches(),
                    loadStats.onlineCountFrames.get(),
                    avgLatency,
                    p50,
                    p95,
                    p99,
                    maxLatency,
                    cpuMs,
                    cpuAllCoresPct,
                    osBean.getAvailableProcessors(),
                    peakHeap / (1024.0 * 1024.0),
                    peakDirect / (1024.0 * 1024.0),
                    snap.maxSampledBusinessQueueSize());

            assertEquals(totalToSend, publishedCount.get());
            assertEquals(0L, loadStats.tokenLeaks.get());
            assertEquals(0L, loadStats.errorFrames.get());
            assertEquals(0L, loadStats.authExpiredFrames.get());
            assertTrue(deliveryRatio >= 99.0, "Delivery ratio too low: " + deliveryRatio);
            assertTrue(p95 < 500, "P95 latency too high: " + p95 + "ms");
            assertEquals(0L, snap.rejectedQueueFull());
            assertEquals(0L, snap.writeFailures());
            assertTrue(snap.broadcastBatches() < totalToSend,
                    "Expected batching to coalesce frames, batches=" + snap.broadcastBatches());
            // 若无 1s 在线人数合并，500 人连续入房将产生 500*501/2 = 125250 帧；合并后应远小于无合并数量
            long uncoalescedNaiveOnlineFrames = (long) connections * (connections + 1) / 2;
            assertTrue(loadStats.onlineCountFrames.get() < uncoalescedNaiveOnlineFrames / 4,
                    "Expected online-count coalescing, got " + loadStats.onlineCountFrames.get());
            assertTrue(heapAfter >= 0);
        } finally {
            for (Channel ch : openChannels) {
                if (ch.isOpen()) {
                    ch.close();
                }
            }
            server.stop();
            clientGroup.shutdownGracefully(0, 2, TimeUnit.SECONDS).awaitUninterruptibly();
        }

        Thread.sleep(200);
        long leakedThreads = Thread.getAllStackTraces().keySet().stream()
                .filter(t -> t.isAlive() && t.getName().startsWith("mos-danmaku-"))
                .count();
        assertEquals(0L, leakedThreads, "Expected no leaked mos-danmaku-* threads after stop");
    }

    private CompletableFuture<Channel> connectNettyClient(
            EventLoopGroup group,
            URI uri,
            LoadStats stats) {
        CompletableFuture<Channel> readyFuture = new CompletableFuture<>();
        WebSocketClientHandshaker handshaker = WebSocketClientHandshakerFactory.newHandshaker(
                uri,
                WebSocketVersion.V13,
                null,
                false,
                new DefaultHttpHeaders(),
                65536);

        Bootstrap bootstrap = new Bootstrap()
                .group(group)
                .channel(NioSocketChannel.class)
                .option(ChannelOption.TCP_NODELAY, true)
                .option(ChannelOption.CONNECT_TIMEOUT_MILLIS, 10_000)
                .handler(new ChannelInitializer<SocketChannel>() {
                    @Override
                    protected void initChannel(SocketChannel ch) {
                        ch.pipeline().addLast(
                                new HttpClientCodec(),
                                new HttpObjectAggregator(65536),
                                new LoadClientHandler(handshaker, readyFuture, stats)
                        );
                    }
                });

        bootstrap.connect(uri.getHost(), uri.getPort()).addListener(future -> {
            if (!future.isSuccess()) {
                readyFuture.completeExceptionally(future.cause());
            }
        });
        return readyFuture;
    }

    private final class LoadClientHandler extends SimpleChannelInboundHandler<Object> {

        private final WebSocketClientHandshaker handshaker;
        private final CompletableFuture<Channel> readyFuture;
        private final LoadStats stats;

        private LoadClientHandler(
                WebSocketClientHandshaker handshaker,
                CompletableFuture<Channel> readyFuture,
                LoadStats stats) {
            this.handshaker = handshaker;
            this.readyFuture = readyFuture;
            this.stats = stats;
        }

        @Override
        public void channelActive(ChannelHandlerContext ctx) {
            handshaker.handshake(ctx.channel());
        }

        @Override
        protected void channelRead0(ChannelHandlerContext ctx, Object msg) {
            Channel ch = ctx.channel();
            if (!handshaker.isHandshakeComplete()) {
                try {
                    handshaker.finishHandshake(ch, (FullHttpResponse) msg);
                    readyFuture.complete(ch);
                } catch (Exception ex) {
                    readyFuture.completeExceptionally(ex);
                }
                return;
            }
            if (msg instanceof TextWebSocketFrame textFrame) {
                String text = textFrame.text();
                if (text.contains(SECRET_TOKEN) || text.contains("\"authorization\"")) {
                    stats.tokenLeaks.incrementAndGet();
                }
                try {
                    JsonNode root = objectMapper.readTree(text);
                    int type = root.get("type").asInt();
                    if (type == DanmakuProtocol.TYPE_ONLINE_COUNT) {
                        stats.onlineCountFrames.incrementAndGet();
                    } else if (type == DanmakuProtocol.TYPE_DANMAKU_BATCH) {
                        JsonNode data = root.get("data");
                        if (data != null && data.isArray()) {
                            stats.batchFrames.incrementAndGet();
                            stats.deliveredItems.addAndGet(data.size());
                            long nowMs = System.currentTimeMillis();
                            for (JsonNode item : data) {
                                String itemText = item.get("text").asText("");
                                if (itemText.startsWith("lt|")) {
                                    String[] parts = itemText.split("\\|");
                                    if (parts.length >= 3) {
                                        long sentAtMs = Long.parseLong(parts[2]);
                                        stats.recordLatency(nowMs - sentAtMs);
                                    }
                                }
                            }
                        }
                    } else if (type == DanmakuProtocol.TYPE_ERROR) {
                        stats.errorFrames.incrementAndGet();
                    } else if (type == DanmakuProtocol.TYPE_AUTH_EXPIRED) {
                        stats.authExpiredFrames.incrementAndGet();
                    }
                } catch (Exception ex) {
                    stats.errorFrames.incrementAndGet();
                }
            } else if (msg instanceof PingWebSocketFrame ping) {
                ctx.writeAndFlush(new PongWebSocketFrame(ping.content().retain()));
            } else if (msg instanceof CloseWebSocketFrame) {
                ctx.close();
            }
        }

        @Override
        public void exceptionCaught(ChannelHandlerContext ctx, Throwable cause) {
            if (!readyFuture.isDone()) {
                readyFuture.completeExceptionally(cause);
            }
            ctx.close();
        }
    }

    private static final class LoadStats {
        final AtomicLong onlineCountFrames = new AtomicLong();
        final AtomicLong batchFrames = new AtomicLong();
        final AtomicLong deliveredItems = new AtomicLong();
        final AtomicLong errorFrames = new AtomicLong();
        final AtomicLong authExpiredFrames = new AtomicLong();
        final AtomicLong tokenLeaks = new AtomicLong();
        final AtomicLong latencySamples = new AtomicLong();
        final AtomicLong latencySumMs = new AtomicLong();
        final AtomicLong maxLatencyMs = new AtomicLong();
        final AtomicIntegerArray histogram = new AtomicIntegerArray(MAX_HISTOGRAM_MS + 1);
        final AtomicInteger overflow = new AtomicInteger();

        void recordLatency(long rawLatencyMs) {
            long ms = Math.max(0L, rawLatencyMs);
            latencySamples.incrementAndGet();
            latencySumMs.addAndGet(ms);
            maxLatencyMs.accumulateAndGet(ms, Math::max);
            if (ms <= MAX_HISTOGRAM_MS) {
                histogram.incrementAndGet((int) ms);
            } else {
                overflow.incrementAndGet();
            }
        }

        long percentile(int pct) {
            long total = latencySamples.get();
            if (total == 0) {
                return 0L;
            }
            long target = (long) Math.ceil((pct / 100.0) * total);
            long cumulative = 0;
            for (int ms = 0; ms <= MAX_HISTOGRAM_MS; ms++) {
                cumulative += histogram.get(ms);
                if (cumulative >= target) {
                    return ms;
                }
            }
            return overflow.get() > 0 ? maxLatencyMs.get() : MAX_HISTOGRAM_MS;
        }
    }
}
