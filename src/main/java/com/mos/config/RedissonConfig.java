package com.mos.config;

import com.mos.common.ErrorCode;
import com.mos.common.ThrowUtils;
import lombok.Data;
import org.redisson.Redisson;
import org.redisson.api.RedissonClient;
import org.redisson.config.Config;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;

/**
 * Redisson 单节点客户端配置，所有连接参数均从配置文件动态注入
 */
@Data
@Configuration
public class RedissonConfig {

    @Value("${spring.data.redis.host}")
    private String host;

    @Value("${spring.data.redis.port}")
    private Integer port;

    @Value("${spring.data.redis.database}")
    private Integer database;

    @Value("${spring.data.redis.password:}")
    private String password;

    @Value("${spring.data.redis.timeout}")
    private Duration timeout;

    @Value("${mos.redisson.ssl}")
    private Boolean ssl;

    @Value("${mos.redisson.connect-timeout}")
    private Duration connectTimeout;

    @Value("${mos.redisson.connection-pool-size}")
    private Integer connectionPoolSize;

    @Value("${mos.redisson.connection-minimum-idle-size}")
    private Integer connectionMinimumIdleSize;

    @Value("${mos.redisson.retry-attempts}")
    private Integer retryAttempts;

    @Value("${mos.redisson.retry-interval}")
    private Duration retryInterval;

    public Config buildConfig() {
        ThrowUtils.throwIf(host == null || host.isBlank(), ErrorCode.PARAMS_ERROR, "Redis 地址未配置");
        ThrowUtils.throwIf(port == null || port < 1 || port > 65535, ErrorCode.PARAMS_ERROR, "Redis 端口配置非法");
        ThrowUtils.throwIf(database == null || database < 0 || database > 15, ErrorCode.PARAMS_ERROR, "Redis 数据库编号非法");
        ThrowUtils.throwIf(timeout == null || timeout.isZero() || timeout.isNegative(),
                ErrorCode.PARAMS_ERROR, "Redis 超时配置非法");
        ThrowUtils.throwIf(connectTimeout == null || connectTimeout.isZero() || connectTimeout.isNegative(),
                ErrorCode.PARAMS_ERROR, "Redis 连接超时配置非法");
        ThrowUtils.throwIf(connectionPoolSize == null || connectionPoolSize < 1,
                ErrorCode.PARAMS_ERROR, "Redis 连接池大小配置非法");
        ThrowUtils.throwIf(connectionMinimumIdleSize == null || connectionMinimumIdleSize < 0
                        || connectionMinimumIdleSize > connectionPoolSize,
                ErrorCode.PARAMS_ERROR, "Redis 最小空闲连接数配置非法");
        ThrowUtils.throwIf(retryAttempts == null || retryAttempts < 0,
                ErrorCode.PARAMS_ERROR, "Redis 重试次数配置非法");
        ThrowUtils.throwIf(retryInterval == null || retryInterval.isNegative(),
                ErrorCode.PARAMS_ERROR, "Redis 重试间隔配置非法");

        String scheme = Boolean.TRUE.equals(ssl) ? "rediss://" : "redis://";
        Config config = new Config();
        var singleServerConfig = config.useSingleServer()
                .setAddress(scheme + host.trim() + ":" + port)
                .setDatabase(database)
                .setTimeout(Math.toIntExact(timeout.toMillis()))
                .setConnectTimeout(Math.toIntExact(connectTimeout.toMillis()))
                .setConnectionPoolSize(connectionPoolSize)
                .setConnectionMinimumIdleSize(connectionMinimumIdleSize)
                .setRetryAttempts(retryAttempts)
                .setRetryInterval(Math.toIntExact(retryInterval.toMillis()));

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
