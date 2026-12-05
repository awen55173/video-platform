package com.mos.config;

import com.mos.testsupport.SliceTest;
import com.mos.common.BusinessException;
import com.mos.common.ErrorCode;
import org.junit.jupiter.api.Test;
import org.redisson.config.Config;
import org.springframework.boot.convert.ApplicationConversionService;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SliceTest
class RedissonConfigTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withInitializer(context ->
                    context.getBeanFactory().setConversionService(ApplicationConversionService.getSharedInstance()))
            .withUserConfiguration(RedissonConfig.class)
            .withPropertyValues(
                    "mos.redisson.enabled=false",
                    "spring.data.redis.host=redis.internal",
                    "spring.data.redis.port=6380",
                    "spring.data.redis.database=2",
                    "spring.data.redis.password=",
                    "spring.data.redis.timeout=3s",
                    "mos.redisson.ssl=false",
                    "mos.redisson.connect-timeout=4s",
                    "mos.redisson.connection-pool-size=32",
                    "mos.redisson.connection-minimum-idle-size=8",
                    "mos.redisson.retry-attempts=5",
                    "mos.redisson.retry-interval=2s"
            );

    @Test
    void injectsAllParametersDynamicallyFromConfiguration() {
        contextRunner.run(context -> {
            assertTrue(context.containsBean("redissonConfig"));
            RedissonConfig redissonConfig = context.getBean(RedissonConfig.class);
            Config config = redissonConfig.buildConfig();

            assertEquals("redis://redis.internal:6380", config.useSingleServer().getAddress());
            assertEquals(2, config.useSingleServer().getDatabase());
            assertEquals(3000, config.useSingleServer().getTimeout());
            assertEquals(4000, config.useSingleServer().getConnectTimeout());
            assertEquals(32, config.useSingleServer().getConnectionPoolSize());
            assertEquals(8, config.useSingleServer().getConnectionMinimumIdleSize());
            assertEquals(5, config.useSingleServer().getRetryAttempts());
            assertEquals(2000, config.useSingleServer().getRetryInterval());
            assertNull(config.useSingleServer().getPassword());
        });
    }

    @Test
    void acceptsVariousDurationFormatsAndSslWithPassword() {
        for (String timeoutValue : new String[]{"5000ms", "5s", "5000"}) {
            contextRunner.withPropertyValues(
                            "spring.data.redis.timeout=" + timeoutValue,
                            "spring.data.redis.password=secret-pass",
                            "mos.redisson.ssl=true")
                    .run(context -> {
                        RedissonConfig redissonConfig = context.getBean(RedissonConfig.class);
                        Config config = redissonConfig.buildConfig();
                        assertEquals("rediss://redis.internal:6380", config.useSingleServer().getAddress());
                        assertEquals(5000, config.useSingleServer().getTimeout());
                        assertEquals("secret-pass", config.useSingleServer().getPassword());
                    });
        }
    }

    @Test
    void rejectsInvalidDynamicProperties() {
        RedissonConfig invalidHost = validBaseConfig();
        invalidHost.setHost(" ");
        assertEquals(ErrorCode.PARAMS_ERROR.getCode(),
                assertThrows(BusinessException.class, invalidHost::buildConfig).getCode());

        RedissonConfig invalidPort = validBaseConfig();
        invalidPort.setPort(70000);
        assertEquals(ErrorCode.PARAMS_ERROR.getCode(),
                assertThrows(BusinessException.class, invalidPort::buildConfig).getCode());

        RedissonConfig invalidIdle = validBaseConfig();
        invalidIdle.setConnectionPoolSize(4);
        invalidIdle.setConnectionMinimumIdleSize(8);
        assertEquals(ErrorCode.PARAMS_ERROR.getCode(),
                assertThrows(BusinessException.class, invalidIdle::buildConfig).getCode());
    }

    private RedissonConfig validBaseConfig() {
        RedissonConfig config = new RedissonConfig();
        config.setHost("127.0.0.1");
        config.setPort(6379);
        config.setDatabase(0);
        config.setPassword("");
        config.setTimeout(Duration.ofSeconds(3));
        config.setSsl(false);
        config.setConnectTimeout(Duration.ofSeconds(3));
        config.setConnectionPoolSize(16);
        config.setConnectionMinimumIdleSize(4);
        config.setRetryAttempts(3);
        config.setRetryInterval(Duration.ofMillis(1500));
        return config;
    }
}
