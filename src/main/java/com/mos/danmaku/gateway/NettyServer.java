package com.mos.danmaku.gateway;

import com.mos.config.NettyDanmakuConfig;
import io.netty.bootstrap.ServerBootstrap;
import io.netty.channel.Channel;
import io.netty.channel.ChannelInitializer;
import io.netty.channel.ChannelOption;
import io.netty.channel.EventLoopGroup;
import io.netty.channel.nio.NioEventLoopGroup;
import io.netty.channel.socket.SocketChannel;
import io.netty.channel.socket.nio.NioServerSocketChannel;
import io.netty.handler.codec.http.HttpObjectAggregator;
import io.netty.handler.codec.http.HttpServerCodec;
import io.netty.handler.codec.http.websocketx.WebSocketServerProtocolConfig;
import io.netty.handler.codec.http.websocketx.WebSocketServerProtocolHandler;
import io.netty.handler.timeout.IdleStateHandler;
import io.netty.handler.traffic.ChannelTrafficShapingHandler;
import io.netty.util.concurrent.ScheduledFuture;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.net.InetSocketAddress;
import java.time.Clock;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Netty 实时弹幕 WebSocket 服务：独立线程异步启动，装配空闲检测、流量整形与指标定时采样
 */
@Slf4j
@Component
@ConditionalOnProperty(prefix = "mos.danmaku.netty", name = "enabled", havingValue = "true", matchIfMissing = true)
public class NettyServer {

    private final NettyDanmakuConfig config;
    private final DanmakuRoomManager roomManager;
    private final RoomBroadcaster roomBroadcaster;
    private final DanmakuHandler danmakuHandler;
    private final DanmakuMetrics danmakuMetrics;
    private final Clock clock;
    private final AtomicBoolean started = new AtomicBoolean(false);
    private final AtomicBoolean stopped = new AtomicBoolean(false);
    private final CountDownLatch readyLatch = new CountDownLatch(1);

    private volatile EventLoopGroup bossGroup;
    private volatile EventLoopGroup workerGroup;
    private volatile Channel serverChannel;
    private volatile ScheduledFuture<?> metricsSampleFuture;
    private volatile int boundPort = -1;
    private volatile Throwable startupFailure;

    public NettyServer(
            NettyDanmakuConfig config,
            DanmakuRoomManager roomManager,
            RoomBroadcaster roomBroadcaster,
            DanmakuHandler danmakuHandler,
            DanmakuMetrics danmakuMetrics,
            Clock clock) {
        this.config = config;
        this.roomManager = roomManager;
        this.roomBroadcaster = roomBroadcaster;
        this.danmakuHandler = danmakuHandler;
        this.danmakuMetrics = danmakuMetrics;
        this.clock = clock;
    }

    /**
     * 在独立线程中启动 Netty 服务，避免阻塞 Spring Boot 主启动线程
     */
    @PostConstruct
    public void start() {
        config.validateProperties();
        if (!started.compareAndSet(false, true)) {
            return;
        }
        roomBroadcaster.initScheduler();
        danmakuHandler.initBusinessExecutor();
        Thread launcher = new Thread(this::runServer, "mos-danmaku-netty-launcher");
        launcher.setDaemon(false);
        launcher.start();
    }

    /**
     * 等待服务完成端口绑定（用于测试与健康检查）
     */
    public boolean awaitStarted(long timeout, TimeUnit unit) throws InterruptedException {
        boolean signaled = readyLatch.await(timeout, unit);
        if (!signaled) {
            return false;
        }
        if (startupFailure != null) {
            throw new IllegalStateException("Netty 弹幕网关启动失败", startupFailure);
        }
        return isRunning();
    }

    public int getBoundPort() {
        return boundPort;
    }

    public boolean isRunning() {
        Channel ch = this.serverChannel;
        return ch != null && ch.isActive() && !stopped.get();
    }

    void sampleMetrics() {
        danmakuMetrics.sample(
                danmakuHandler.getBusinessQueueSize(),
                danmakuHandler.getBusinessActiveCount(),
                roomManager.activeRoomCount(),
                roomManager.totalOnlineConnections(),
                clock.millis()
        );
    }

    /**
     * 优雅关闭服务端 Channel、合批广播器、业务线程池与事件循环线程组
     */
    @PreDestroy
    public void stop() {
        if (!stopped.compareAndSet(false, true)) {
            return;
        }
        ScheduledFuture<?> sampleFuture = this.metricsSampleFuture;
        this.metricsSampleFuture = null;
        if (sampleFuture != null) {
            sampleFuture.cancel(false);
        }
        Channel ch = this.serverChannel;
        if (ch != null) {
            ch.close().awaitUninterruptibly(config.getShutdownTimeoutSeconds(), TimeUnit.SECONDS);
        }
        // 先等待在途 publish + enqueue 全部完成，再刷出剩余弹幕并关闭客户端连接
        danmakuHandler.shutdownBusinessExecutor();
        roomBroadcaster.flushAllAndShutdown();
        roomManager.closeAllRooms();
        int quiet = config.getShutdownQuietPeriodSeconds();
        int timeout = config.getShutdownTimeoutSeconds();
        EventLoopGroup worker = this.workerGroup;
        if (worker != null) {
            worker.shutdownGracefully(quiet, timeout, TimeUnit.SECONDS).awaitUninterruptibly();
        }
        EventLoopGroup boss = this.bossGroup;
        if (boss != null) {
            boss.shutdownGracefully(quiet, timeout, TimeUnit.SECONDS).awaitUninterruptibly();
        }
        log.info("Netty danmaku WebSocket server stopped (port={})", boundPort);
    }

    private void runServer() {
        EventLoopGroup boss = new NioEventLoopGroup(config.getBossThreads());
        EventLoopGroup worker = new NioEventLoopGroup(config.getWorkerThreads());
        this.bossGroup = boss;
        this.workerGroup = worker;

        try {
            WebSocketServerProtocolConfig wsConfig = WebSocketServerProtocolConfig.newBuilder()
                    .websocketPath(config.getWebsocketPath().trim())
                    .checkStartsWith(true)
                    .maxFramePayloadLength(config.getMaxFramePayloadLength())
                    .handleCloseFrames(true)
                    // 保留 Pong 帧交给 DanmakuHandler 重置心跳等待状态并统计指标
                    .dropPongFrames(false)
                    .build();

            ServerBootstrap bootstrap = new ServerBootstrap()
                    .group(boss, worker)
                    .channel(NioServerSocketChannel.class)
                    .option(ChannelOption.SO_BACKLOG, 1024)
                    .childOption(ChannelOption.TCP_NODELAY, true)
                    .childOption(ChannelOption.SO_KEEPALIVE, true)
                    .childHandler(new ChannelInitializer<SocketChannel>() {
                        @Override
                        protected void initChannel(SocketChannel ch) {
                            ch.pipeline().addLast(
                                    new IdleStateHandler(config.getReaderIdleSeconds(), 0, 0, TimeUnit.SECONDS),
                                    new HttpServerCodec(),
                                    new HttpObjectAggregator(config.getMaxHttpContentLength()),
                                    new WebSocketServerProtocolHandler(wsConfig),
                                    new ChannelTrafficShapingHandler(
                                            config.getChannelWriteLimitBytesPerSec(),
                                            config.getChannelReadLimitBytesPerSec(),
                                            config.getTrafficCheckIntervalMs()),
                                    danmakuHandler
                            );
                        }
                    });

            Channel channel = bootstrap.bind(config.getHost().trim(), config.getPort()).sync().channel();
            this.serverChannel = channel;
            this.boundPort = ((InetSocketAddress) channel.localAddress()).getPort();
            long sampleIntervalMs = config.getMetricsSampleIntervalMs();
            this.metricsSampleFuture = worker.scheduleAtFixedRate(
                    this::sampleMetricsSafe,
                    sampleIntervalMs,
                    sampleIntervalMs,
                    TimeUnit.MILLISECONDS);
            log.info("Netty danmaku WebSocket server started on {}:{}{}",
                    config.getHost().trim(), this.boundPort, config.getWebsocketPath().trim());
            readyLatch.countDown();

            channel.closeFuture().sync();
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            this.startupFailure = ex;
            readyLatch.countDown();
        } catch (Throwable ex) {
            this.startupFailure = ex;
            readyLatch.countDown();
            log.error("Netty danmaku WebSocket server failed", ex);
        } finally {
            stop();
        }
    }

    private void sampleMetricsSafe() {
        try {
            sampleMetrics();
        } catch (Throwable ex) {
            log.warn("Failed to sample danmaku gateway metrics", ex);
        }
    }
}
