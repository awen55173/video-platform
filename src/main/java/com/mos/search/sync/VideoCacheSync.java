package com.mos.search.sync;

import com.alibaba.otter.canal.protocol.CanalEntry;
import com.mos.common.RedisConstants;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Canal Binlog 驱动的视频详情 Redis Hash 缓存同步（统计仅通过 Lua 原子校验存在后原地更新，实体变更直接失效缓存）
 */
@Slf4j
@Component
public class VideoCacheSync {

    private static final DefaultRedisScript<Long> UPDATE_STATS_IF_EXISTS_SCRIPT;

    static {
        UPDATE_STATS_IF_EXISTS_SCRIPT = new DefaultRedisScript<>();
        UPDATE_STATS_IF_EXISTS_SCRIPT.setResultType(Long.class);
        UPDATE_STATS_IF_EXISTS_SCRIPT.setScriptText("""
                if redis.call('EXISTS', KEYS[1]) == 0 then
                    return 0
                end
                redis.call('HSET', KEYS[1],
                    'viewCount', ARGV[1],
                    'likeCount', ARGV[2],
                    'coinCount', ARGV[3],
                    'favoriteCount', ARGV[4],
                    'commentCount', ARGV[5],
                    'bulletCount', ARGV[6])
                redis.call('EXPIRE', KEYS[1], tonumber(ARGV[7]))
                return 1
                """);
    }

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
     * 通过 Lua 原子执行 EXISTS + HSET + EXPIRE，仅当 `video:detail:{id}` 已存在时刷新 6 个统计计数并续期，避免竞态写入残缺 Hash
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
        Long updated = stringRedisTemplate.execute(
                UPDATE_STATS_IF_EXISTS_SCRIPT,
                List.of(key),
                String.valueOf(viewCount),
                String.valueOf(likeCount),
                String.valueOf(coinCount),
                String.valueOf(favoriteCount),
                String.valueOf(commentCount),
                String.valueOf(bulletCount),
                String.valueOf(RedisConstants.VIDEO_DETAIL_CACHE_TTL.toSeconds())
        );
        if (Long.valueOf(1L).equals(updated)) {
            log.debug("Updated video detail cache stats key={}, viewCount={}, likeCount={}, coinCount={}, favoriteCount={}, commentCount={}, bulletCount={}",
                    key, viewCount, likeCount, coinCount, favoriteCount, commentCount, bulletCount);
        } else {
            log.debug("Skipped video detail cache stats update because key absent key={}", key);
        }
    }
}
