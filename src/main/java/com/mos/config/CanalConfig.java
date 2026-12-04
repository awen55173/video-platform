package com.mos.config;

import com.alibaba.otter.canal.client.CanalConnector;
import com.alibaba.otter.canal.client.CanalConnectors;
import com.mos.common.ErrorCode;
import com.mos.common.ThrowUtils;
import com.mos.search.sync.CanalBatchHandler;
import com.mos.search.sync.LoggingCanalBatchHandler;
import lombok.Data;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.net.InetSocketAddress;

/**
 * Canal Binlog 客户端连接配置（所有连接与拉取参数均从配置文件动态注入）
 */
@Data
@Configuration
public class CanalConfig {

    public static final int MAX_BATCH_SIZE = 10_000;
    public static final long MIN_IDLE_SLEEP_MS = 10L;
    public static final long MIN_INITIAL_BACKOFF_MS = 100L;

    @Value("${mos.canal.host}")
    private String host;

    @Value("${mos.canal.port}")
    private Integer port;

    @Value("${mos.canal.destination}")
    private String destination;

    @Value("${mos.canal.username:}")
    private String username;

    @Value("${mos.canal.password:}")
    private String password;

    @Value("${mos.canal.subscribe}")
    private String subscribe;

    @Value("${mos.canal.batch-size}")
    private Integer batchSize;

    @Value("${mos.canal.idle-sleep-ms}")
    private Long idleSleepMs;

    @Value("${mos.canal.initial-backoff-ms}")
    private Long initialBackoffMs;

    @Value("${mos.canal.max-backoff-ms}")
    private Long maxBackoffMs;

    /**
     * 校验 Canal 动态配置合法性
     */
    public void validateProperties() {
        ThrowUtils.throwIf(host == null || host.isBlank(),
                ErrorCode.PARAMS_ERROR, "Canal 服务地址未配置");
        ThrowUtils.throwIf(port == null || port < 1 || port > 65535,
                ErrorCode.PARAMS_ERROR, "Canal 端口配置非法");
        ThrowUtils.throwIf(destination == null || destination.isBlank(),
                ErrorCode.PARAMS_ERROR, "Canal destination 未配置");
        ThrowUtils.throwIf(subscribe == null || subscribe.isBlank(),
                ErrorCode.PARAMS_ERROR, "Canal 订阅过滤表达式未配置");
        ThrowUtils.throwIf(batchSize == null || batchSize < 1 || batchSize > MAX_BATCH_SIZE,
                ErrorCode.PARAMS_ERROR, "Canal 批拉取上限必须在 1 到 " + MAX_BATCH_SIZE + " 之间");
        ThrowUtils.throwIf(idleSleepMs == null || idleSleepMs < MIN_IDLE_SLEEP_MS,
                ErrorCode.PARAMS_ERROR, "Canal 空轮询休眠时间不能小于 " + MIN_IDLE_SLEEP_MS + "ms");
        ThrowUtils.throwIf(initialBackoffMs == null || initialBackoffMs < MIN_INITIAL_BACKOFF_MS,
                ErrorCode.PARAMS_ERROR, "Canal 初始重试退避时间不能小于 " + MIN_INITIAL_BACKOFF_MS + "ms");
        ThrowUtils.throwIf(maxBackoffMs == null || maxBackoffMs < initialBackoffMs,
                ErrorCode.PARAMS_ERROR, "Canal 最大重试退避时间不能小于初始退避时间");
    }

    /**
     * 基于校验通过的动态参数构造单实例 CanalConnector（生命周期由同步器管理）
     */
    public CanalConnector buildConnector() {
        validateProperties();
        String resolvedUsername = username == null ? "" : username.trim();
        String resolvedPassword = password == null ? "" : password;
        return CanalConnectors.newSingleConnector(
                new InetSocketAddress(host.trim(), port),
                destination.trim(),
                resolvedUsername,
                resolvedPassword
        );
    }

    @Bean
    @ConditionalOnProperty(prefix = "mos.canal", name = "enabled", havingValue = "true", matchIfMissing = true)
    public CanalConnector canalConnector() {
        return buildConnector();
    }

    @Bean
    @ConditionalOnMissingBean(CanalBatchHandler.class)
    public CanalBatchHandler loggingCanalBatchHandler() {
        return new LoggingCanalBatchHandler();
    }
}
