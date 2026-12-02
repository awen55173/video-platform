package com.mos.danmaku.gateway;

import com.mos.common.BusinessException;
import com.mos.common.ErrorCode;
import com.mos.config.NettyDanmakuConfig;
import org.junit.jupiter.api.Test;
import org.springframework.boot.convert.ApplicationConversionService;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NettyServerTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withInitializer(context ->
                    context.getBeanFactory().setConversionService(ApplicationConversionService.getSharedInstance()))
            .withUserConfiguration(NettyDanmakuConfig.class, NettyServer.class)
            .withPropertyValues(
                    "mos.danmaku.netty.enabled=false",
                    "mos.danmaku.netty.host=127.0.0.1",
                    "mos.danmaku.netty.port=9101",
                    "mos.danmaku.netty.websocket-path=/ws/bulletScreen",
                    "mos.danmaku.netty.boss-threads=1",
                    "mos.danmaku.netty.worker-threads=2",
                    "mos.danmaku.netty.max-http-content-length=65536",
                    "mos.danmaku.netty.max-frame-payload-length=16384",
                    "mos.danmaku.netty.shutdown-quiet-period-seconds=0",
                    "mos.danmaku.netty.shutdown-timeout-seconds=2"
            );

    @Test
    void injectsDynamicPropertiesAndSkipsServerBeanWhenDisabled() {
        contextRunner.run(context -> {
            assertTrue(context.containsBean("nettyDanmakuConfig"));
            assertFalse(context.containsBean("nettyServer"));

            NettyDanmakuConfig cfg = context.getBean(NettyDanmakuConfig.class);
            assertEquals("127.0.0.1", cfg.getHost());
            assertEquals(9101, cfg.getPort());
            assertEquals("/ws/bulletScreen", cfg.getWebsocketPath());
            assertEquals(1, cfg.getBossThreads());
            assertEquals(2, cfg.getWorkerThreads());
            assertEquals(65536, cfg.getMaxHttpContentLength());
            assertEquals(16384, cfg.getMaxFramePayloadLength());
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
    }

    @Test
    void startsInBackgroundEchoesWebSocketMessagesAndStopsGracefully() throws Exception {
        NettyDanmakuConfig cfg = validConfig();
        NettyServer server = new NettyServer(cfg);
        server.start();
        try {
            assertTrue(server.awaitStarted(10, TimeUnit.SECONDS));
            assertTrue(server.isRunning());
            assertTrue(server.getBoundPort() > 0);

            BlockingQueue<String> received = new LinkedBlockingQueue<>();
            HttpClient client = HttpClient.newHttpClient();
            WebSocket ws = client.newWebSocketBuilder()
                    .buildAsync(
                            URI.create("ws://127.0.0.1:" + server.getBoundPort() + "/ws/bulletScreen/200001"),
                            new WebSocket.Listener() {
                                private final StringBuilder buffer = new StringBuilder();

                                @Override
                                public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
                                    buffer.append(data);
                                    if (last) {
                                        received.offer(buffer.toString());
                                        buffer.setLength(0);
                                    }
                                    webSocket.request(1);
                                    return CompletableFuture.completedFuture(null);
                                }
                            })
                    .get(10, TimeUnit.SECONDS);

            ws.sendText("hello mos", true).get(5, TimeUnit.SECONDS);
            ws.sendText("danmaku ping", true).get(5, TimeUnit.SECONDS);

            String first = received.poll(5, TimeUnit.SECONDS);
            String second = received.poll(5, TimeUnit.SECONDS);
            assertNotNull(first);
            assertNotNull(second);
            assertEquals(List.of("echo: hello mos", "echo: danmaku ping"), List.of(first, second));

            ws.sendClose(WebSocket.NORMAL_CLOSURE, "done").get(5, TimeUnit.SECONDS);
        } finally {
            server.stop();
        }
        assertFalse(server.isRunning());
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
        cfg.setShutdownQuietPeriodSeconds(0);
        cfg.setShutdownTimeoutSeconds(2);
        return cfg;
    }
}
