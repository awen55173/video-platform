package com.mos.danmaku.service.impl;

import com.mos.common.ErrorCode;
import com.mos.common.ThrowUtils;
import com.mos.danmaku.model.event.DanmakuEvent;
import com.mos.danmaku.service.DanmakuPublisher;
import lombok.extern.slf4j.Slf4j;

/**
 * 默认弹幕发布日志实现（在未接入 RocketMQ 时使用，避免持久化出口空缺）
 */
@Slf4j
public class LoggingDanmakuPublisher implements DanmakuPublisher {

    @Override
    public void publish(DanmakuEvent event) {
        ThrowUtils.throwIf(event == null, ErrorCode.PARAMS_ERROR, "弹幕事件不能为空");
        log.info("Published danmaku event: bulletId={}, videoId={}, userId={}, playbackTime={}, color={}, contentLength={}, createdAt={}",
                event.bulletId(),
                event.videoId(),
                event.userId(),
                event.playbackTime(),
                event.color(),
                event.content().length(),
                event.createdAt());
    }
}
