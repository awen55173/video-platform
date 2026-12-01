package com.mos.config;

import com.mos.common.ErrorCode;
import com.mos.common.ThrowUtils;
import lombok.Data;
import org.redisson.Redisson;
import org.redisson.api.RedissonClient;
import org.redisson.config.Config;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;

/**
 * Redisson 单节点客户端配置，复用 spring.data.redis 连接属性
 */
@Data
@Configuration
@ConfigurationProperties(prefix = "spring.data.redis")
public class RedissonConfig {

    private String host = "127.0.0.1";
    private Integer port = 6379;
    private Integer database = 0;
    private String password = "";
    private Duration timeout = Duration.ofSeconds(3);

    public Config buildConfig() {
        ThrowUtils.throwIf(host == null || host.isBlank(), ErrorCode.PARAMS_ERROR, "Redis 地址未配置");
        ThrowUtils.throwIf(port == null || port < 1 || port > 65535, ErrorCode.PARAMS_ERROR, "Redis 端口配置非法");
        ThrowUtils.throwIf(database == null || database < 0 || database > 15, ErrorCode.PARAMS_ERROR, "Redis 数据库编号非法");
        ThrowUtils.throwIf(timeout == null || timeout.isZero() || timeout.isNegative(),
                ErrorCode.PARAMS_ERROR, "Redis 超时配置非法");

        Config config = new Config();
        var singleServerConfig = config.useSingleServer()
                .setAddress("redis://" + host.trim() + ":" + port)
                .setDatabase(database)
                .setTimeout(Math.toIntExact(timeout.toMillis()));

        if (password != null && !password.isBlank()) {
            singleServerConfig.setPassword(password);
        }
        return config;
    }

    @Bean(destroyMethod = "shutdown")
    @ConditionalOnProperty(prefix = "mos.redisson", name = "enabled", havingValue = "true", matchIfMissing = true)
    public RedissonClient redissonClient() {
        return Redisson.create(buildConfig());
    }
}
