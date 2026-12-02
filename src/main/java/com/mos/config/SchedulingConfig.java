package com.mos.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * 定时任务调度配置（测试环境可通过 mos.scheduling.enabled=false 关闭）
 */
@Configuration
@EnableScheduling
@ConditionalOnProperty(prefix = "mos.scheduling", name = "enabled", havingValue = "true", matchIfMissing = true)
public class SchedulingConfig {
}
