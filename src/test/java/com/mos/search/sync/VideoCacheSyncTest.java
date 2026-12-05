package com.mos.search.sync;

import com.mos.testsupport.UnitTest;
import com.alibaba.otter.canal.protocol.CanalEntry;
import com.mos.common.RedisConstants;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

@UnitTest
class VideoCacheSyncTest {

    @Test
    @SuppressWarnings("unchecked")
    void atomicallyUpdatesAll6StatsAndTtlViaLuaScriptWhenCacheExists() {
        StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
        String key = RedisConstants.videoDetailKey(2001L);
        String expectedTtlSeconds = String.valueOf(RedisConstants.VIDEO_DETAIL_CACHE_TTL.toSeconds());

        when(redisTemplate.execute(
                any(RedisScript.class),
                eq(List.of(key)),
                eq("1000"),
                eq("88"),
                eq("15"),
                eq("33"),
                eq("12"),
                eq("45"),
                eq(expectedTtlSeconds)))
                .thenReturn(1L);

        VideoCacheSync cacheSync = new VideoCacheSync(redisTemplate);
        cacheSync.updateStatsIfCacheExists(2001L, 1000L, 88L, 15L, 33L, 12L, 45L);

        ArgumentCaptor<RedisScript<Long>> scriptCaptor = ArgumentCaptor.forClass(RedisScript.class);
        verify(redisTemplate).execute(
                scriptCaptor.capture(),
                eq(List.of(key)),
                eq("1000"),
                eq("88"),
                eq("15"),
                eq("33"),
                eq("12"),
                eq("45"),
                eq(expectedTtlSeconds));
        String lua = scriptCaptor.getValue().getScriptAsString();
        assertTrue(lua.contains("EXISTS"));
        assertTrue(lua.contains("HSET"));
        assertTrue(lua.contains("EXPIRE"));
        assertEquals(Long.class, scriptCaptor.getValue().getResultType());
        verifyNoMoreInteractions(redisTemplate);
    }

    @Test
    @SuppressWarnings("unchecked")
    void executesAtomicScriptAndSkipsWriteWhenCacheKeyAbsent() {
        StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
        String key = RedisConstants.videoDetailKey(2002L);
        when(redisTemplate.execute(any(RedisScript.class), anyList(), any(Object[].class))).thenReturn(0L);

        VideoCacheSync cacheSync = new VideoCacheSync(redisTemplate);
        cacheSync.updateStatsIfCacheExists(2002L, 1L, 2L, 3L, 4L, 5L, 6L);

        verify(redisTemplate).execute(
                any(RedisScript.class),
                eq(List.of(key)),
                eq("1"),
                eq("2"),
                eq("3"),
                eq("4"),
                eq("5"),
                eq("6"),
                eq(String.valueOf(RedisConstants.VIDEO_DETAIL_CACHE_TTL.toSeconds())));
        verifyNoMoreInteractions(redisTemplate);
    }

    @Test
    @SuppressWarnings("unchecked")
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
                .when(redisTemplate).execute(any(RedisScript.class), anyList(), any(Object[].class));
        assertThrows(RuntimeException.class,
                () -> cacheSync.updateStatsIfCacheExists(2004L, 1L, 1L, 0L, 0L, 0L, 0L));
    }
}
