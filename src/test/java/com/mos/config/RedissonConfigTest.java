package com.mos.config;

import com.mos.common.BusinessException;
import com.mos.common.ErrorCode;
import org.junit.jupiter.api.Test;
import org.redisson.config.Config;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;

import java.time.Duration;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class RedissonConfigTest {

    @Test
    void acceptsSpringRedisDurationFormats() {
        for (String value : new String[]{"5000ms", "5s", "5000"}) {
            var source = new MapConfigurationPropertySource(Map.of("spring.data.redis.timeout", value));
            RedissonConfig config = new Binder(source)
                    .bind("spring.data.redis", Bindable.of(RedissonConfig.class))
                    .get();
            assertEquals(Duration.ofSeconds(5), config.getTimeout());
        }
    }

    @Test
    void buildsSingleServerConfigAndHandlesBlankVsNonBlankPassword() {
        RedissonConfig withoutPassword = new RedissonConfig();
        withoutPassword.setHost("127.0.0.1");
        withoutPassword.setPort(6379);
        withoutPassword.setDatabase(2);
        withoutPassword.setPassword("   ");
        withoutPassword.setTimeout(Duration.ofSeconds(3));

        Config noAuthConfig = withoutPassword.buildConfig();
        assertEquals("redis://127.0.0.1:6379", noAuthConfig.useSingleServer().getAddress());
        assertEquals(2, noAuthConfig.useSingleServer().getDatabase());
        assertEquals(3000, noAuthConfig.useSingleServer().getTimeout());
        assertNull(noAuthConfig.useSingleServer().getPassword());

        RedissonConfig withPassword = new RedissonConfig();
        withPassword.setHost("redis.internal");
        withPassword.setPort(6380);
        withPassword.setDatabase(1);
        withPassword.setPassword("secret-pass");
        withPassword.setTimeout(Duration.ofMillis(1500));

        Config authConfig = withPassword.buildConfig();
        assertEquals("redis://redis.internal:6380", authConfig.useSingleServer().getAddress());
        assertEquals("secret-pass", authConfig.useSingleServer().getPassword());
    }

    @Test
    void rejectsInvalidRedisProperties() {
        RedissonConfig blankHost = new RedissonConfig();
        blankHost.setHost(" ");
        assertEquals(ErrorCode.PARAMS_ERROR.getCode(),
                assertThrows(BusinessException.class, blankHost::buildConfig).getCode());

        RedissonConfig badPort = new RedissonConfig();
        badPort.setPort(70000);
        assertEquals(ErrorCode.PARAMS_ERROR.getCode(),
                assertThrows(BusinessException.class, badPort::buildConfig).getCode());

        RedissonConfig badDatabase = new RedissonConfig();
        badDatabase.setDatabase(16);
        assertEquals(ErrorCode.PARAMS_ERROR.getCode(),
                assertThrows(BusinessException.class, badDatabase::buildConfig).getCode());
    }
}
