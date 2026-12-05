package com.mos.search.sync;

import com.alibaba.otter.canal.protocol.CanalEntry;
import com.mos.common.RedisConstants;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.core.HashOperations;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class VideoCacheSyncTest {

    @Test
    @SuppressWarnings("unchecked")
    void updatesAll6StatsAndRefreshesTtlWhenCacheExists() {
        StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
        HashOperations<String, Object, Object> hashOps = mock(HashOperations.class);
        when(redisTemplate.opsForHash()).thenReturn(hashOps);

        String key = RedisConstants.videoDetailKey(2001L);
        when(redisTemplate.hasKey(key)).thenReturn(true);

        VideoCacheSync cacheSync = new VideoCacheSync(redisTemplate);
        cacheSync.updateStatsIfCacheExists(2001L, 1000L, 88L, 15L, 33L, 12L, 45L);

        ArgumentCaptor<Map<Object, Object>> mapCaptor = ArgumentCaptor.forClass(Map.class);
        verify(hashOps).putAll(eq(key), mapCaptor.capture());
        Map<Object, Object> written = mapCaptor.getValue();
        assertEquals("1000", written.get("viewCount"));
        assertEquals("88", written.get("likeCount"));
        assertEquals("15", written.get("coinCount"));
        assertEquals("33", written.get("favoriteCount"));
        assertEquals("12", written.get("commentCount"));
        assertEquals("45", written.get("bulletCount"));
        verify(redisTemplate).expire(key, RedisConstants.VIDEO_DETAIL_CACHE_TTL);
    }

    @Test
    @SuppressWarnings("unchecked")
    void skipsStatsUpdateWhenCacheKeyDoesNotExist() {
        StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
        HashOperations<String, Object, Object> hashOps = mock(HashOperations.class);
        when(redisTemplate.opsForHash()).thenReturn(hashOps);

        String key = RedisConstants.videoDetailKey(2002L);
        when(redisTemplate.hasKey(key)).thenReturn(false);

        VideoCacheSync cacheSync = new VideoCacheSync(redisTemplate);
        cacheSync.updateStatsIfCacheExists(2002L, 1L, 2L, 3L, 4L, 5L, 6L);

        verifyNoInteractions(hashOps);
        verify(redisTemplate, never()).expire(anyString(), any());
    }

    @Test
    void evictsCacheOnVideoUpdateOrDeleteAndPropagatesRedisExceptions() {
        StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
        VideoCacheSync cacheSync = new VideoCacheSync(redisTemplate);

        cacheSync.handleVideoChange(new CanalRowChange(
                "mos", "video", CanalEntry.EventType.UPDATE,
                Map.of(), Map.of("video_id", "2001", "status", "2")));
        cacheSync.handleVideoChange(new CanalRowChange(
                "mos", "video", CanalEntry.EventType.DELETE,
                Map.of("video_id", "2002"), Map.of()));
        cacheSync.handleVideoChange(new CanalRowChange(
                "mos", "video", CanalEntry.EventType.INSERT,
                Map.of(), Map.of("video_id", "2003", "status", "2")));

        verify(redisTemplate).delete(RedisConstants.videoDetailKey(2001L));
        verify(redisTemplate).delete(RedisConstants.videoDetailKey(2002L));
        verify(redisTemplate, never()).delete(RedisConstants.videoDetailKey(2003L));

        doThrow(new RuntimeException("redis unreachable"))
                .when(redisTemplate).hasKey(RedisConstants.videoDetailKey(2004L));
        assertThrows(RuntimeException.class,
                () -> cacheSync.updateStatsIfCacheExists(2004L, 1L, 1L, 0L, 0L, 0L, 0L));
    }
}
