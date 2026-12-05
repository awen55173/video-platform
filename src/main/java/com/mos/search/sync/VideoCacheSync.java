package com.mos.search.sync;

import com.alibaba.otter.canal.protocol.CanalEntry;
import com.mos.common.RedisConstants;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Canal Binlog 驱动的视频详情 Redis Hash 缓存同步（统计仅原地更新已存在 Key，实体变更直接失效缓存）
 */
@Slf4j
@Component
public class VideoCacheSync {

    private final StringRedisTemplate stringRedisTemplate;

    public VideoCacheSync(StringRedisTemplate stringRedisTemplate) {
        this.stringRedisTemplate = stringRedisTemplate;
    }

    /**
     * `video` 表发生 UPDATE / DELETE 时直接删除视频详情缓存，由下次查询按 MySQL 权威状态重建
     */
    public void handleVideoChange(CanalRowChange change) {
        Long videoId = change.getLong("video_id");
        if (videoId == null) {
            return;
        }
        if (change.eventType() == CanalEntry.EventType.DELETE
                || change.eventType() == CanalEntry.EventType.UPDATE) {
            String key = RedisConstants.videoDetailKey(videoId);
            stringRedisTemplate.delete(key);
            log.debug("Evicted video detail cache key={}, event={}", key, change.eventType());
        }
    }

    /**
     * 仅当 `video:detail:{id}` 已存在时刷新 6 个统计计数与过期时间，避免为冷门视频提前建缓存
     */
    public void updateStatsIfCacheExists(
            long videoId,
            long viewCount,
            long likeCount,
            long coinCount,
            long favoriteCount,
            long commentCount,
            long bulletCount) {
        String key = RedisConstants.videoDetailKey(videoId);
        if (!Boolean.TRUE.equals(stringRedisTemplate.hasKey(key))) {
            log.debug("Skipped video detail cache stats update because key absent key={}", key);
            return;
        }
        Map<String, String> fields = new LinkedHashMap<>(6);
        fields.put("viewCount", String.valueOf(viewCount));
        fields.put("likeCount", String.valueOf(likeCount));
        fields.put("coinCount", String.valueOf(coinCount));
        fields.put("favoriteCount", String.valueOf(favoriteCount));
        fields.put("commentCount", String.valueOf(commentCount));
        fields.put("bulletCount", String.valueOf(bulletCount));
        stringRedisTemplate.opsForHash().putAll(key, fields);
        stringRedisTemplate.expire(key, RedisConstants.VIDEO_DETAIL_CACHE_TTL);
        log.debug("Updated video detail cache stats key={}, viewCount={}, likeCount={}, coinCount={}, favoriteCount={}, commentCount={}, bulletCount={}",
                key, viewCount, likeCount, coinCount, favoriteCount, commentCount, bulletCount);
    }
}
