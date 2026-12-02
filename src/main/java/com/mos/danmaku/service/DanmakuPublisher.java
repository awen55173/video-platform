package com.mos.danmaku.service;

import com.mos.danmaku.model.event.DanmakuEvent;

/**
 * 弹幕事件发布出口（第 07 步默认仅记录日志，第 08 步替换为 RocketMQ 实现）
 */
public interface DanmakuPublisher {

    /**
     * 发布一条已通过鉴权与校验的弹幕事件
     */
    void publish(DanmakuEvent event);
}
