package com.mos.config;

import com.mos.common.ErrorCode;
import com.mos.common.ThrowUtils;
import lombok.Data;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;

/**
 * Netty WebSocket 弹幕网关配置（所有参数均从配置文件动态注入）
 */
@Data
@Configuration
public class NettyDanmakuConfig {

    @Value("${mos.danmaku.netty.host}")
    private String host;

    @Value("${mos.danmaku.netty.port}")
    private Integer port;

    @Value("${mos.danmaku.netty.websocket-path}")
    private String websocketPath;

    @Value("${mos.danmaku.netty.boss-threads}")
    private Integer bossThreads;

    @Value("${mos.danmaku.netty.worker-threads}")
    private Integer workerThreads;

    @Value("${mos.danmaku.netty.max-http-content-length}")
    private Integer maxHttpContentLength;

    @Value("${mos.danmaku.netty.max-frame-payload-length}")
    private Integer maxFramePayloadLength;

    @Value("${mos.danmaku.netty.business-threads}")
    private Integer businessThreads;

    @Value("${mos.danmaku.netty.business-queue-capacity}")
    private Integer businessQueueCapacity;

    @Value("${mos.danmaku.netty.batch-window-ms}")
    private Integer batchWindowMs;

    @Value("${mos.danmaku.netty.batch-max-items}")
    private Integer batchMaxItems;

    @Value("${mos.danmaku.netty.batch-max-bytes}")
    private Integer batchMaxBytes;

    @Value("${mos.danmaku.netty.online-count-coalesce-ms}")
    private Integer onlineCountCoalesceMs;

    @Value("${mos.danmaku.netty.reader-idle-seconds}")
    private Integer readerIdleSeconds;

    @Value("${mos.danmaku.netty.channel-write-limit-bytes-per-sec}")
    private Long channelWriteLimitBytesPerSec;

    @Value("${mos.danmaku.netty.channel-read-limit-bytes-per-sec}")
    private Long channelReadLimitBytesPerSec;

    @Value("${mos.danmaku.netty.traffic-check-interval-ms}")
    private Long trafficCheckIntervalMs;

    @Value("${mos.danmaku.netty.metrics-sample-interval-ms}")
    private Long metricsSampleIntervalMs;

    @Value("${mos.danmaku.netty.shutdown-quiet-period-seconds}")
    private Integer shutdownQuietPeriodSeconds;

    @Value("${mos.danmaku.netty.shutdown-timeout-seconds}")
    private Integer shutdownTimeoutSeconds;

    /**
     * 校验 Netty 网关配置合法性
     */
    public void validateProperties() {
        ThrowUtils.throwIf(host == null || host.isBlank(),
                ErrorCode.PARAMS_ERROR, "Netty 监听主机未配置");
        ThrowUtils.throwIf(port == null || port < 0 || port > 65535,
                ErrorCode.PARAMS_ERROR, "Netty 监听端口配置非法");
        ThrowUtils.throwIf(websocketPath == null || websocketPath.isBlank() || !websocketPath.trim().startsWith("/"),
                ErrorCode.PARAMS_ERROR, "WebSocket 路径必须以 / 开头");
        ThrowUtils.throwIf(bossThreads == null || bossThreads < 1,
                ErrorCode.PARAMS_ERROR, "Netty boss 线程数必须大于等于 1");
        ThrowUtils.throwIf(workerThreads == null || workerThreads < 0,
                ErrorCode.PARAMS_ERROR, "Netty worker 线程数不能为负数");
        ThrowUtils.throwIf(maxHttpContentLength == null || maxHttpContentLength < 1024,
                ErrorCode.PARAMS_ERROR, "HTTP 聚合最大字节数不能小于 1024");
        ThrowUtils.throwIf(maxFramePayloadLength == null || maxFramePayloadLength < 1024,
                ErrorCode.PARAMS_ERROR, "WebSocket 单帧最大字节数不能小于 1024");
        ThrowUtils.throwIf(businessThreads == null || businessThreads < 1,
                ErrorCode.PARAMS_ERROR, "业务处理线程数必须大于等于 1");
        ThrowUtils.throwIf(businessQueueCapacity == null || businessQueueCapacity < 1,
                ErrorCode.PARAMS_ERROR, "业务处理队列容量必须大于等于 1");
        ThrowUtils.throwIf(batchWindowMs == null || batchWindowMs < 1,
                ErrorCode.PARAMS_ERROR, "弹幕合批时间窗口必须大于等于 1ms");
        ThrowUtils.throwIf(batchMaxItems == null || batchMaxItems < 1,
                ErrorCode.PARAMS_ERROR, "弹幕单批最大条数必须大于等于 1");
        ThrowUtils.throwIf(batchMaxBytes == null || batchMaxBytes < 2048,
                ErrorCode.PARAMS_ERROR, "弹幕单批最大字节数不能小于 2048");
        ThrowUtils.throwIf(onlineCountCoalesceMs == null || onlineCountCoalesceMs < 0,
                ErrorCode.PARAMS_ERROR, "在线人数合批间隔不能为负数");
        ThrowUtils.throwIf(readerIdleSeconds == null || readerIdleSeconds < 0,
                ErrorCode.PARAMS_ERROR, "读空闲检测秒数不能为负数");
        ThrowUtils.throwIf(channelWriteLimitBytesPerSec == null || channelWriteLimitBytesPerSec < 0,
                ErrorCode.PARAMS_ERROR, "单连接写限速字节数不能为负数");
        ThrowUtils.throwIf(channelReadLimitBytesPerSec == null || channelReadLimitBytesPerSec < 0,
                ErrorCode.PARAMS_ERROR, "单连接读限速字节数不能为负数");
        ThrowUtils.throwIf(trafficCheckIntervalMs == null || trafficCheckIntervalMs < 100,
                ErrorCode.PARAMS_ERROR, "流量整形检查间隔不能小于 100ms");
        ThrowUtils.throwIf(metricsSampleIntervalMs == null || metricsSampleIntervalMs < 100,
                ErrorCode.PARAMS_ERROR, "网关指标采样间隔不能小于 100ms");
        ThrowUtils.throwIf(shutdownQuietPeriodSeconds == null || shutdownQuietPeriodSeconds < 0,
                ErrorCode.PARAMS_ERROR, "优雅关闭静默期不能为负数");
        ThrowUtils.throwIf(shutdownTimeoutSeconds == null || shutdownTimeoutSeconds < 1,
                ErrorCode.PARAMS_ERROR, "优雅关闭超时时间必须至少为 1 秒");
    }
}
