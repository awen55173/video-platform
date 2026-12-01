package com.mos.config;

import com.mos.common.TimeConstants;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

/**
 * 全局业务时钟配置
 */
@Configuration
public class TimeConfig {

    @Bean
    public Clock businessClock() {
        return Clock.system(TimeConstants.BUSINESS_ZONE);
    }
}
