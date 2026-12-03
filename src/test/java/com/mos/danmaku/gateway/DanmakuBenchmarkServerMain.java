package com.mos.danmaku.gateway;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mos.config.NettyDanmakuConfig;
import com.mos.danmaku.service.DanmakuPublisher;
import com.mos.infra.IdGenerator;
import com.mos.security.SessionAuthentication;
import com.mos.video.model.entity.Video;
import com.mos.video.service.VideoLookup;
import com.sun.management.OperatingSystemMXBean;
import io.netty.util.internal.PlatformDependent;

import java.lang.management.ManagementFactory;
import java.lang.management.MemoryMXBean;
import java.time.Clock;
import java.util.Collection;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 独立弹幕网关压测服务端启动器（不依赖外部 MySQL/Redis/MQ，供 scripts/danmaku-loadtest.mjs 端到端压测）
 */
public final class DanmakuBenchmarkServerMain {

    private DanmakuBenchmarkServerMain() {
    }

    public static void main(String[] args) throws Exception {
        int port = Integer.getInteger("mos.bench.port", 9101);
        int runSeconds = Integer.getInteger("mos.bench.runSeconds", 0);
        int businessThreads = Integer.getInteger("mos.bench.businessThreads", 4);
        int businessQueueCapacity = Integer.getInteger("mos.bench.businessQueueCapacity", 1024);
        String rawToken = System.getProperty("mos.bench.token", "loadtest-token");
        String expectedAuth = rawToken.regionMatches(true, 0, "Bearer ", 0, 7)
                ? rawToken
                : "Bearer " + rawToken;

        NettyDanmakuConfig cfg = new NettyDanmakuConfig();
        cfg.setHost("127.0.0.1");
        cfg.setPort(port);
        cfg.setWebsocketPath("/ws/bulletScreen");
        cfg.setBossThreads(1);
        cfg.setWorkerThreads(0);
        cfg.setMaxHttpContentLength(65536);
        cfg.setMaxFramePayloadLength(16384);
        cfg.setBusinessThreads(businessThreads);
        cfg.setBusinessQueueCapacity(businessQueueCapacity);
        cfg.setBatchWindowMs(100);
        cfg.setBatchMaxItems(50);
        cfg.setBatchMaxBytes(16384);
        cfg.setOnlineCountCoalesceMs(1000);
        cfg.setReaderIdleSeconds(60);
        cfg.setChannelWriteLimitBytesPerSec(1_048_576L);
        cfg.setChannelReadLimitBytesPerSec(1_048_576L);
        cfg.setTrafficCheckIntervalMs(1000L);
        cfg.setMetricsSampleIntervalMs(250L);
        cfg.setShutdownQuietPeriodSeconds(0);
        cfg.setShutdownTimeoutSeconds(2);

        ObjectMapper objectMapper = new ObjectMapper();
        DanmakuMetrics metrics = new DanmakuMetrics();
        DanmakuRoomManager roomManager = new DanmakuRoomManager(objectMapper, metrics);
        RoomBroadcaster roomBroadcaster = new RoomBroadcaster(cfg, roomManager, objectMapper, metrics);

        SessionAuthentication stubAuth = new SessionAuthentication(null, null) {
            @Override
            public Optional<Long> authenticate(String authorizationHeader) {
                return authorizationHeader != null && expectedAuth.equals(authorizationHeader.trim())
                        ? Optional.of(1001L)
                        : Optional.empty();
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
        server.start();
        if (!server.awaitStarted(10, TimeUnit.SECONDS)) {
            throw new IllegalStateException("Benchmark NettyServer failed to start");
        }

        OperatingSystemMXBean osBean = ManagementFactory.getPlatformMXBean(OperatingSystemMXBean.class);
        MemoryMXBean memoryBean = ManagementFactory.getMemoryMXBean();
        long startCpuNanos = osBean.getProcessCpuTime();
        long startWallNanos = System.nanoTime();
        long startHeapBytes = memoryBean.getHeapMemoryUsage().getUsed();
        AtomicLong peakHeapBytes = new AtomicLong(startHeapBytes);
        AtomicLong peakDirectBytes = new AtomicLong(Math.max(0L, PlatformDependent.usedDirectMemory()));
        AtomicLong peakCpuPctX100 = new AtomicLong(0L);

        ScheduledExecutorService resourceSampler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "bench-resource-sampler");
            t.setDaemon(true);
            return t;
        });
        resourceSampler.scheduleAtFixedRate(() -> {
            long usedHeap = memoryBean.getHeapMemoryUsage().getUsed();
            peakHeapBytes.accumulateAndGet(usedHeap, Math::max);
            long usedDirect = Math.max(0L, PlatformDependent.usedDirectMemory());
            peakDirectBytes.accumulateAndGet(usedDirect, Math::max);
            double cpuLoad = osBean.getProcessCpuLoad();
            if (cpuLoad >= 0) {
                peakCpuPctX100.accumulateAndGet(Math.round(cpuLoad * 10000), Math::max);
            }
        }, 100, 100, TimeUnit.MILLISECONDS);

        System.out.printf("BENCHMARK_SERVER_READY port=%d businessThreads=%d queueCapacity=%d%n",
                server.getBoundPort(), businessThreads, businessQueueCapacity);
        System.out.flush();

        CountDownLatch stopLatch = new CountDownLatch(1);
        Runtime.getRuntime().addShutdownHook(new Thread(stopLatch::countDown, "bench-shutdown-hook"));
        if (runSeconds > 0) {
            Thread autoStop = new Thread(() -> {
                try {
                    Thread.sleep(runSeconds * 1000L);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
                stopLatch.countDown();
            }, "bench-auto-stop");
            autoStop.setDaemon(true);
            autoStop.start();
        }

        stopLatch.await();
        resourceSampler.shutdownNow();

        long endCpuNanos = osBean.getProcessCpuTime();
        long endWallNanos = System.nanoTime();
        long endHeapBytes = memoryBean.getHeapMemoryUsage().getUsed();
        long endDirectBytes = Math.max(0L, PlatformDependent.usedDirectMemory());

        server.stop();
        Thread.sleep(200);
        long leakedThreads = Thread.getAllStackTraces().keySet().stream()
                .filter(t -> t.isAlive() && t.getName().startsWith("mos-danmaku-"))
                .count();

        DanmakuMetrics.MetricsSnapshot snap = metrics.snapshot();
        double wallMs = Math.max(1.0, (endWallNanos - startWallNanos) / 1_000_000.0);
        double cpuMs = Math.max(0.0, (endCpuNanos - startCpuNanos) / 1_000_000.0);
        int cores = osBean.getAvailableProcessors();
        double avgCpuPct = (cpuMs / wallMs) * 100.0 / Math.max(1, cores);

        System.out.println("\n================ 弹幕网关压测报告 (Server Side) ================");
        System.out.printf("端口 / 持续时间      : port=%d, elapsed=%.1f ms%n", server.getBoundPort(), wallMs);
        System.out.printf("接收 / 发布 / 拒绝   : received=%d, published=%d, queueRejected=%d, authFail=%d, validationErr=%d%n",
                snap.framesReceived(), snap.publishSuccess(), snap.rejectedQueueFull(),
                snap.authFailures(), snap.validationErrors());
        System.out.printf("广播合批统计         : batches=%d, items=%d, recipients=%d, writeFail=%d, unwritable=%d%n",
                snap.broadcastBatches(), snap.broadcastItems(), snap.broadcastRecipients(),
                snap.writeFailures(), snap.unwritableChannels());
        System.out.printf("阶段耗时 (avg/max ms): AUTH=%.3f/%.3f, VIDEO=%.3f/%.3f, PUBLISH=%.3f/%.3f%n",
                snap.stageLatencies().get(DanmakuMetrics.Stage.AUTH).averageMillis(),
                snap.stageLatencies().get(DanmakuMetrics.Stage.AUTH).maxMillis(),
                snap.stageLatencies().get(DanmakuMetrics.Stage.VIDEO_CHECK).averageMillis(),
                snap.stageLatencies().get(DanmakuMetrics.Stage.VIDEO_CHECK).maxMillis(),
                snap.stageLatencies().get(DanmakuMetrics.Stage.PUBLISH).averageMillis(),
                snap.stageLatencies().get(DanmakuMetrics.Stage.PUBLISH).maxMillis());
        System.out.printf("队列高水位与活跃     : maxSampledQueue=%d, leakedDanmakuThreads=%d%n",
                snap.maxSampledBusinessQueueSize(), leakedThreads);
        System.out.printf("服务端 JVM CPU       : 耗时 %.1f ms (平均整机 %.2f%%, 峰值采样 %.2f%% / %d cores)%n",
                cpuMs, avgCpuPct, peakCpuPctX100.get() / 100.0, cores);
        System.out.printf("服务端 JVM 内存 (MB) : Heap start=%.2f peak=%.2f end=%.2f | Netty Direct peak=%.2f end=%.2f%n",
                toMb(startHeapBytes), toMb(peakHeapBytes.get()), toMb(endHeapBytes),
                toMb(peakDirectBytes.get()), toMb(endDirectBytes));
        System.out.println("==================================================================");
    }

    private static double toMb(long bytes) {
        return bytes / (1024.0 * 1024.0);
    }
}
