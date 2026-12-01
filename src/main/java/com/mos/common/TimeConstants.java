package com.mos.common;

import java.time.ZoneId;

/**
 * 业务时间与时区常量
 */
public final class TimeConstants {

    public static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Shanghai");

    private TimeConstants() {
    }
}
