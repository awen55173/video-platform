package com.mos.config;

import com.mos.testsupport.SliceTest;
import com.alibaba.otter.canal.client.CanalConnector;
import com.alibaba.otter.canal.client.impl.SimpleCanalConnector;
import com.mos.common.BusinessException;
import com.mos.common.ErrorCode;
import com.mos.search.sync.CanalBatchHandler;
import com.mos.search.sync.CanalSyncRunner;
import com.mos.search.sync.LoggingCanalBatchHandler;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.net.InetSocketAddress;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

@SliceTest
class CanalConfigTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withUserConfiguration(CanalConfig.class)
            .withPropertyValues(
                    "mos.canal.enabled=false",
                    "mos.canal.host=canal.internal",
                    "mos.canal.port=11112",
                    "mos.canal.destination=mos_dest",
                    "mos.canal.username=canal_u",
                    "mos.canal.password=canal_p",
                    "mos.canal.subscribe=mos\\..*",
                    "mos.canal.batch-size=500",
                    "mos.canal.idle-sleep-ms=200",
                    "mos.canal.initial-backoff-ms=1000",
                    "mos.canal.max-backoff-ms=30000"
            );

    @Test
    void bindsDefaultsFromApplicationYamlAndTogglesConnectorBean() {
        new ApplicationContextRunner()
                .withInitializer(new ConfigDataApplicationContextInitializer())
                .withUserConfiguration(CanalConfig.class)
                .run(context -> {
                    assertTrue(context.containsBean("canalConnector"));
                    CanalConfig cfg = context.getBean(CanalConfig.class);
                    assertEquals("127.0.0.1", cfg.getHost());
                    assertEquals(11111, cfg.getPort());
                    assertEquals("example", cfg.getDestination());
                    assertEquals("mos\\..*", cfg.getSubscribe());
                    assertEquals(1000, cfg.getBatchSize());
                    assertEquals(500L, cfg.getIdleSleepMs());
                    assertEquals(1000L, cfg.getInitialBackoffMs());
                    assertEquals(60000L, cfg.getMaxBackoffMs());
                    CanalConnector connector = context.getBean(CanalConnector.class);
                    SimpleCanalConnector simple = assertInstanceOf(SimpleCanalConnector.class, connector);
                    assertEquals(new InetSocketAddress("127.0.0.1", 11111), simple.getAddress());
                });

        new ApplicationContextRunner()
                .withInitializer(new ConfigDataApplicationContextInitializer())
                .withPropertyValues("spring.profiles.active=test")
                .withUserConfiguration(CanalConfig.class)
                .run(context -> assertFalse(context.containsBean("canalConnector")));
    }

    @Test
    void injectsCustomPropertiesAndBuildsSingleConnectorWhenEnabled() {
        contextRunner.withPropertyValues("mos.canal.enabled=true")
                .run(context -> {
                    assertTrue(context.containsBean("canalConnector"));
                    CanalConfig cfg = context.getBean(CanalConfig.class);
                    assertEquals("canal.internal", cfg.getHost());
                    assertEquals(11112, cfg.getPort());
                    assertEquals("mos_dest", cfg.getDestination());
                    assertEquals("mos\\..*", cfg.getSubscribe());
                    assertEquals(500, cfg.getBatchSize());

                    CanalConnector connector = context.getBean(CanalConnector.class);
                    SimpleCanalConnector simple = assertInstanceOf(SimpleCanalConnector.class, connector);
                    assertEquals(new InetSocketAddress("canal.internal", 11112), simple.getAddress());
                });
    }

    @Test
    void rejectsInvalidCanalProperties() {
        CanalConfig invalidHost = validBaseConfig();
        invalidHost.setHost(" ");
        assertParamsError(invalidHost::buildConnector);

        CanalConfig invalidPortLow = validBaseConfig();
        invalidPortLow.setPort(0);
        assertParamsError(invalidPortLow::buildConnector);

        CanalConfig invalidPortHigh = validBaseConfig();
        invalidPortHigh.setPort(65536);
        assertParamsError(invalidPortHigh::buildConnector);

        CanalConfig invalidDestination = validBaseConfig();
        invalidDestination.setDestination("");
        assertParamsError(invalidDestination::buildConnector);

        CanalConfig invalidSubscribe = validBaseConfig();
        invalidSubscribe.setSubscribe(" ");
        assertParamsError(invalidSubscribe::buildConnector);

        CanalConfig invalidBatchZero = validBaseConfig();
        invalidBatchZero.setBatchSize(0);
        assertParamsError(invalidBatchZero::buildConnector);

        CanalConfig invalidBatchTooLarge = validBaseConfig();
        invalidBatchTooLarge.setBatchSize(CanalConfig.MAX_BATCH_SIZE + 1);
        assertParamsError(invalidBatchTooLarge::buildConnector);

        CanalConfig invalidIdleSleep = validBaseConfig();
        invalidIdleSleep.setIdleSleepMs(CanalConfig.MIN_IDLE_SLEEP_MS - 1);
        assertParamsError(invalidIdleSleep::buildConnector);

        CanalConfig invalidInitialBackoff = validBaseConfig();
        invalidInitialBackoff.setInitialBackoffMs(CanalConfig.MIN_INITIAL_BACKOFF_MS - 1);
        assertParamsError(invalidInitialBackoff::buildConnector);

        CanalConfig invalidMaxBackoff = validBaseConfig();
        invalidMaxBackoff.setInitialBackoffMs(2000L);
        invalidMaxBackoff.setMaxBackoffMs(1000L);
        assertParamsError(invalidMaxBackoff::buildConnector);
    }

    @Test
    void wiresDefaultLoggingBatchHandlerAndRespectsCustomHandler() {
        contextRunner
                .withAllowBeanDefinitionOverriding(true)
                .withPropertyValues("mos.canal.enabled=true")
                .withBean("canalConnector", CanalConnector.class, () -> mock(CanalConnector.class))
                .withUserConfiguration(CanalSyncRunner.class)
                .run(context -> {
                    assertTrue(context.containsBean("canalSyncRunner"));
                    assertInstanceOf(LoggingCanalBatchHandler.class, context.getBean(CanalBatchHandler.class));
                });

        CanalBatchHandler customHandler = (batchId, changes) -> {
        };
        contextRunner
                .withAllowBeanDefinitionOverriding(true)
                .withPropertyValues("mos.canal.enabled=true")
                .withBean("canalConnector", CanalConnector.class, () -> mock(CanalConnector.class))
                .withBean("customCanalBatchHandler", CanalBatchHandler.class, () -> customHandler)
                .withUserConfiguration(CanalSyncRunner.class)
                .run(context -> {
                    assertSame(customHandler, context.getBean(CanalBatchHandler.class));
                    assertFalse(context.containsBean("loggingCanalBatchHandler"));
                });
    }

    private static CanalConfig validBaseConfig() {
        CanalConfig cfg = new CanalConfig();
        cfg.setHost("127.0.0.1");
        cfg.setPort(11111);
        cfg.setDestination("example");
        cfg.setUsername("");
        cfg.setPassword("");
        cfg.setSubscribe("mos\\..*");
        cfg.setBatchSize(1000);
        cfg.setIdleSleepMs(100L);
        cfg.setInitialBackoffMs(1000L);
        cfg.setMaxBackoffMs(60000L);
        return cfg;
    }

    private static void assertParamsError(Runnable action) {
        BusinessException ex = assertThrows(BusinessException.class, action::run);
        assertEquals(ErrorCode.PARAMS_ERROR.getCode(), ex.getCode());
    }
}
