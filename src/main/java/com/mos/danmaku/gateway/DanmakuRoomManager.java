package com.mos.danmaku.gateway;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mos.danmaku.model.vo.DanmakuServerMessage;
import io.netty.channel.Channel;
import io.netty.channel.group.ChannelGroup;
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
    private final ConcurrentHashMap<Long, ChannelGroup> rooms = new ConcurrentHashMap<>();

    public DanmakuRoomManager(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    /**
     * 将连接加入指定视频房间，并向房间内全部连接推送最新在线人数
     */
    public int join(long videoId, Channel channel) {
        ChannelGroup group = rooms.compute(videoId, (id, existing) -> {
            ChannelGroup target = existing != null
                    ? existing
                    : new DefaultChannelGroup("danmaku-room-" + id, GlobalEventExecutor.INSTANCE);
            target.add(channel);
            return target;
        });
        int count = group.size();
        broadcastOnlineCount(group, count);
        return count;
    }

    /**
     * 将连接移出视频房间；房间为空时移除房间键防止内存泄漏，否则向剩余连接推送最新人数
     */
    public int leave(long videoId, Channel channel) {
        ChannelGroup[] remainingGroup = new ChannelGroup[1];
        int[] remainingCount = new int[1];
        rooms.computeIfPresent(videoId, (id, group) -> {
            group.remove(channel);
            if (group.isEmpty()) {
                return null;
            }
            remainingGroup[0] = group;
            remainingCount[0] = group.size();
            return group;
        });
        if (remainingGroup[0] != null) {
            broadcastOnlineCount(remainingGroup[0], remainingCount[0]);
            return remainingCount[0];
        }
        return 0;
    }

    /**
     * 向指定房间广播文本帧
     */
    public void broadcastText(long videoId, String payload) {
        if (payload == null) {
            return;
        }
        ChannelGroup group = rooms.get(videoId);
        if (group != null && !group.isEmpty()) {
            group.writeAndFlush(new TextWebSocketFrame(payload));
        }
    }

    public int onlineCount(long videoId) {
        ChannelGroup group = rooms.get(videoId);
        return group == null ? 0 : group.size();
    }

    public int activeRoomCount() {
        return rooms.size();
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

    private void broadcastOnlineCount(ChannelGroup group, int count) {
        try {
            String payload = objectMapper.writeValueAsString(DanmakuServerMessage.onlineCount(count));
            group.writeAndFlush(new TextWebSocketFrame(payload));
        } catch (JsonProcessingException ex) {
            log.warn("Failed to serialize online count payload", ex);
        }
    }
}
