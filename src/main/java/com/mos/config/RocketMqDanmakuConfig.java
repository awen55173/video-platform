package com.mos.config;

import com.mos.common.ErrorCode;
import com.mos.common.ThrowUtils;
import com.mos.danmaku.service.BulletIngestionService;
import lombok.Data;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;

/**
 * 弹幕 RocketMQ 异步投递与消费配置（所有参数均从配置文件动态注入）
 */
@Data
@Configuration
public class RocketMqDanmakuConfig {

    @Value("${mos.danmaku.mq.topic}")
    private String topic;

    @Value("${mos.danmaku.mq.consumer-group}")
    private String consumerGroup;

    @Value("${mos.danmaku.mq.send-timeout-ms}")
    private Long sendTimeoutMs;

    @Value("${mos.danmaku.mq.consume-batch-size}")
    private Integer consumeBatchSize;

    @Value("${mos.danmaku.mq.consume-threads}")
    private Integer consumeThreads;

    @Value("${mos.danmaku.mq.pull-interval-ms}")
    private Long pullIntervalMs;

    /**
     * 校验弹幕 RocketMQ 配置合法性
     */
    public void validateProperties() {
        ThrowUtils.throwIf(topic == null || topic.isBlank(),
                ErrorCode.PARAMS_ERROR, "弹幕 RocketMQ 主题未配置");
        ThrowUtils.throwIf(consumerGroup == null || consumerGroup.isBlank(),
                ErrorCode.PARAMS_ERROR, "弹幕 RocketMQ 消费组未配置");
        ThrowUtils.throwIf(sendTimeoutMs == null || sendTimeoutMs < 100,
                ErrorCode.PARAMS_ERROR, "弹幕 RocketMQ 发送超时时间不能小于 100ms");
        ThrowUtils.throwIf(consumeBatchSize == null
                        || consumeBatchSize < 1
                        || consumeBatchSize > BulletIngestionService.MAX_BATCH_SIZE,
                ErrorCode.PARAMS_ERROR,
                "弹幕消费批大小必须在 1 到 " + BulletIngestionService.MAX_BATCH_SIZE + " 之间");
        ThrowUtils.throwIf(consumeThreads == null || consumeThreads < 1,
                ErrorCode.PARAMS_ERROR, "弹幕消费线程数必须大于等于 1");
        ThrowUtils.throwIf(pullIntervalMs == null || pullIntervalMs < 0,
                ErrorCode.PARAMS_ERROR, "弹幕消费拉取间隔不能为负数");
    }
}
