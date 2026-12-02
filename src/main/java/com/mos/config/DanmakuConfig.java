package com.mos.config;

import com.mos.danmaku.service.DanmakuPublisher;
import com.mos.danmaku.service.impl.LoggingDanmakuPublisher;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 弹幕域基础配置（未接入外部 MQ 时默认装配日志发布器）
 */
@Configuration
public class DanmakuConfig {

    @Bean
    @ConditionalOnMissingBean(DanmakuPublisher.class)
    public DanmakuPublisher loggingDanmakuPublisher() {
        return new LoggingDanmakuPublisher();
    }
}
