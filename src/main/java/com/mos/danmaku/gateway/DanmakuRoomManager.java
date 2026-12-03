package com.mos.danmaku.gateway;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mos.danmaku.model.vo.DanmakuServerMessage;
import io.netty.channel.Channel;
import io.netty.channel.ChannelFuture;
import io.netty.channel.group.ChannelGroup;
import io.netty.channel.group.ChannelGroupFuture;
import io.netty.channel.group.DefaultChannelGroup;
import io.netty.handler.codec.http.websocketx.TextWebSocketFrame;
import io.netty.util.concurrent.GlobalEventExecutor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * 弹幕房间与连接管理器（按 videoId 隔离房间，空房自动销毁并实时推送在线人数）
 */
@Slf4j
@Component
public class DanmakuRoomManager {

    private final ObjectMapper objectMapper;
    private final DanmakuMetrics metrics;
    private final ConcurrentHashMap<Long, ChannelGroup> rooms = new ConcurrentHashMap<>();

    public DanmakuRoomManager(ObjectMapper objectMapper, DanmakuMetrics metrics) {
        this.objectMapper = objectMapper;
        this.metrics = metrics;
    }

    /**
     * 将连接加入指定视频房间，并返回加入后的当前在线人数
     */
    public int join(long videoId, Channel channel) {
        ChannelGroup group = rooms.compute(videoId, (id, existing) -> {
            ChannelGroup target = existing != null
                    ? existing
                    : new DefaultChannelGroup("danmaku-room-" + id, GlobalEventExecutor.INSTANCE);
            target.add(channel);
            return target;
        });
        return group.size();
    }

    /**
     * 将连接移出视频房间；房间为空时移除房间键防止内存泄漏，否则返回剩余在线人数
     */
    public int leave(long videoId, Channel channel) {
        int[] remainingCount = new int[1];
        rooms.computeIfPresent(videoId, (id, group) -> {
            group.remove(channel);
            if (group.isEmpty()) {
                return null;
            }
            remainingCount[0] = group.size();
            return group;
        });
        return remainingCount[0];
    }

    /**
     * 向指定房间广播在线人数帧
     */
    public void broadcastOnlineCount(long videoId, int count) {
        ChannelGroup group = rooms.get(videoId);
        if (group == null || group.isEmpty()) {
            return;
        }
        try {
            String payload = objectMapper.writeValueAsString(DanmakuServerMessage.onlineCount(count));
            attachWriteFailureListener(group.writeAndFlush(new TextWebSocketFrame(payload)));
        } catch (JsonProcessingException ex) {
            log.warn("Failed to serialize online count payload", ex);
        }
    }

    /**
     * 仅向单个新入房连接立即回推当前在线人数快照
     */
    public void sendOnlineCount(Channel channel, int count) {
        if (channel == null || !channel.isActive()) {
            return;
        }
        try {
            String payload = objectMapper.writeValueAsString(DanmakuServerMessage.onlineCount(count));
            channel.writeAndFlush(new TextWebSocketFrame(payload)).addListener((ChannelFuture future) -> {
                if (!future.isSuccess()) {
                    metrics.recordWriteFailures(1);
                }
            });
        } catch (JsonProcessingException ex) {
            log.warn("Failed to serialize single online count payload", ex);
        }
    }

    /**
     * 向指定房间广播文本帧
     */
    public void broadcastText(long videoId, String payload) {
        if (payload == null) {
            return;
        }
        ChannelGroup group = rooms.get(videoId);
        if (group == null || group.isEmpty()) {
            return;
        }
        int recipients = group.size();
        int unwritable = 0;
        for (Channel channel : group) {
            if (!channel.isWritable()) {
                unwritable++;
            }
        }
        metrics.recordBroadcastRecipients(recipients);
        metrics.recordUnwritableChannels(unwritable);
        attachWriteFailureListener(group.writeAndFlush(new TextWebSocketFrame(payload)));
    }

    public int onlineCount(long videoId) {
        ChannelGroup group = rooms.get(videoId);
        return group == null ? 0 : group.size();
    }

    public int activeRoomCount() {
        return rooms.size();
    }

    /**
     * 统计当前所有房间累计在线连接数
     */
    public int totalOnlineConnections() {
        int total = 0;
        for (ChannelGroup group : rooms.values()) {
            total += group.size();
        }
        return total;
    }

    private void attachWriteFailureListener(ChannelGroupFuture groupFuture) {
        groupFuture.addListener((ChannelGroupFuture future) -> {
            if (future.isSuccess()) {
                return;
            }
            int failed = 0;
            for (ChannelFuture channelFuture : future) {
                if (!channelFuture.isSuccess()) {
                    failed++;
                }
            }
            metrics.recordWriteFailures(failed);
        });
    }

    /**
     * 停机时关闭全部房间连接并清空房间索引
     */
    public void closeAllRooms() {
        for (ChannelGroup group : rooms.values()) {
            group.close().awaitUninterruptibly(2, TimeUnit.SECONDS);
        }
        rooms.clear();
    }
}
