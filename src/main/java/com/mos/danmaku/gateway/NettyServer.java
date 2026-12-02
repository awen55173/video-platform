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
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.net.InetSocketAddress;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Netty 实时弹幕 WebSocket 服务：独立线程异步启动，随 Spring 容器生命周期优雅关闭
 */
@Slf4j
@Component
@ConditionalOnProperty(prefix = "mos.danmaku.netty", name = "enabled", havingValue = "true", matchIfMissing = true)
public class NettyServer {

    private final NettyDanmakuConfig config;
    private final DanmakuRoomManager roomManager;
    private final RoomBroadcaster roomBroadcaster;
    private final DanmakuHandler danmakuHandler;
    private final AtomicBoolean started = new AtomicBoolean(false);
    private final AtomicBoolean stopped = new AtomicBoolean(false);
    private final CountDownLatch readyLatch = new CountDownLatch(1);

    private volatile EventLoopGroup bossGroup;
    private volatile EventLoopGroup workerGroup;
    private volatile Channel serverChannel;
    private volatile int boundPort = -1;
    private volatile Throwable startupFailure;

    public NettyServer(
            NettyDanmakuConfig config,
            DanmakuRoomManager roomManager,
            RoomBroadcaster roomBroadcaster,
            DanmakuHandler danmakuHandler) {
        this.config = config;
        this.roomManager = roomManager;
        this.roomBroadcaster = roomBroadcaster;
        this.danmakuHandler = danmakuHandler;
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

    /**
     * 优雅关闭服务端 Channel 与事件循环线程组
     */
    @PreDestroy
    public void stop() {
        if (!stopped.compareAndSet(false, true)) {
            return;
        }
        Channel ch = this.serverChannel;
        if (ch != null) {
            ch.close().awaitUninterruptibly(config.getShutdownTimeoutSeconds(), TimeUnit.SECONDS);
        }
        roomBroadcaster.flushAllAndShutdown();
        roomManager.closeAllRooms();
        danmakuHandler.shutdownBusinessExecutor();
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
                                    new HttpServerCodec(),
                                    new HttpObjectAggregator(config.getMaxHttpContentLength()),
                                    new WebSocketServerProtocolHandler(wsConfig),
                                    danmakuHandler
                            );
                        }
                    });

            Channel channel = bootstrap.bind(config.getHost().trim(), config.getPort()).sync().channel();
            this.serverChannel = channel;
            this.boundPort = ((InetSocketAddress) channel.localAddress()).getPort();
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
}
