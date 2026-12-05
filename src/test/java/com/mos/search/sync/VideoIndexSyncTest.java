package com.mos.search.sync;

import com.mos.testsupport.UnitTest;
import com.alibaba.otter.canal.protocol.CanalEntry;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mos.search.config.ElasticsearchIndexInitializer;
import com.mos.search.model.doc.SearchIndexConstants;
import com.mos.search.model.doc.VideoDoc;
import com.mos.user.model.entity.User;
import com.mos.user.repository.UserMapper;
import com.mos.video.model.entity.VideoStats;
import com.mos.video.repository.VideoStatsMapper;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.data.elasticsearch.core.ElasticsearchOperations;
import org.springframework.data.elasticsearch.core.mapping.IndexCoordinates;
import org.springframework.data.elasticsearch.core.query.UpdateQuery;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@UnitTest
class VideoIndexSyncTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void indexesPublishedVideoWithAuthorNicknameTagsAndStats() {
        ElasticsearchOperations esOps = mock(ElasticsearchOperations.class);
        UserMapper userMapper = mock(UserMapper.class);
        VideoStatsMapper videoStatsMapper = mock(VideoStatsMapper.class);

        User author = new User();
        author.setUserId(1001L);
        author.setNickname("UP主测试");
        when(userMapper.selectById(1001L)).thenReturn(author);

        VideoStats stats = new VideoStats();
        stats.setVideoId(2001L);
        stats.setViewCount(4500L);
        stats.setBulletCount(128L);
        when(videoStatsMapper.selectById(2001L)).thenReturn(stats);

        VideoIndexSync sync = new VideoIndexSync(esOps, userMapper, videoStatsMapper, objectMapper);
        Map<String, String> cols = new LinkedHashMap<>();
        cols.put("video_id", "2001");
        cols.put("user_id", "1001");
        cols.put("title", "高能弹幕视频演示");
        cols.put("description", "Canal 实时同步测试");
        cols.put("tags", "[\"弹幕\",\"Java\",\"Spring\"]");
        cols.put("cover_url", "/media/cover.png");
        cols.put("duration", "125.5");
        cols.put("status", "2");
        cols.put("is_delete", "0");
        cols.put("create_time", "2026-12-05 12:30:45.123");

        sync.handleVideoChange(new CanalRowChange("mos", "video", CanalEntry.EventType.INSERT, Map.of(), cols));

        ArgumentCaptor<VideoDoc> captor = ArgumentCaptor.forClass(VideoDoc.class);
        verify(esOps).save(captor.capture(), eq(IndexCoordinates.of(SearchIndexConstants.VIDEO_INDEX_ALIAS)));
        VideoDoc saved = captor.getValue();
        assertEquals(2001L, saved.getId());
        assertEquals(1001L, saved.getUserId());
        assertEquals("UP主测试", saved.getNickname());
        assertEquals("高能弹幕视频演示", saved.getTitle());
        assertEquals("Canal 实时同步测试", saved.getDescription());
        assertEquals(List.of("弹幕", "Java", "Spring"), saved.getTags());
        assertEquals("/media/cover.png", saved.getCoverUrl());
        assertEquals(125.5, saved.getDuration());
        assertEquals(4500L, saved.getViewCount());
        assertEquals(128L, saved.getBulletCount());
        assertEquals(LocalDateTime.of(2026, 12, 5, 12, 30, 45, 123_000_000), saved.getCreateTime());
    }

    @Test
    void removesNonPublishedSoftDeletedAndHardDeletedVideosFromIndex() {
        ElasticsearchOperations esOps = mock(ElasticsearchOperations.class);
        UserMapper userMapper = mock(UserMapper.class);
        VideoStatsMapper videoStatsMapper = mock(VideoStatsMapper.class);
        VideoIndexSync sync = new VideoIndexSync(esOps, userMapper, videoStatsMapper, objectMapper);
        IndexCoordinates index = IndexCoordinates.of(SearchIndexConstants.VIDEO_INDEX_ALIAS);

        // 下架 status=0 / 待审核 status=1 / 逻辑删除 is_delete=1 / 物理删除 DELETE
        sync.handleVideoChange(new CanalRowChange(
                "mos", "video", CanalEntry.EventType.UPDATE,
                Map.of(), Map.of("video_id", "2001", "status", "0", "is_delete", "0")));
        sync.handleVideoChange(new CanalRowChange(
                "mos", "video", CanalEntry.EventType.UPDATE,
                Map.of(), Map.of("video_id", "2002", "status", "1", "is_delete", "0")));
        sync.handleVideoChange(new CanalRowChange(
                "mos", "video", CanalEntry.EventType.UPDATE,
                Map.of(), Map.of("video_id", "2003", "status", "2", "is_delete", "1")));
        sync.handleVideoChange(new CanalRowChange(
                "mos", "video", CanalEntry.EventType.DELETE,
                Map.of("video_id", "2004", "status", "2", "is_delete", "0"), Map.of()));

        verify(esOps).delete("2001", index);
        verify(esOps).delete("2002", index);
        verify(esOps).delete("2003", index);
        verify(esOps).delete("2004", index);
        verify(esOps, never()).save(any(VideoDoc.class), any());
    }

    @Test
    void updatesStatsIfExistsAndPropagatesFailures() {
        ElasticsearchOperations esOps = mock(ElasticsearchOperations.class);
        UserMapper userMapper = mock(UserMapper.class);
        VideoStatsMapper videoStatsMapper = mock(VideoStatsMapper.class);
        VideoIndexSync sync = new VideoIndexSync(esOps, userMapper, videoStatsMapper, objectMapper);
        IndexCoordinates index = IndexCoordinates.of(SearchIndexConstants.VIDEO_INDEX_ALIAS);

        when(esOps.exists("2001", index)).thenReturn(false);
        sync.updateStatsIfExists(2001L, 10L, 5L);
        verify(esOps, never()).update(any(UpdateQuery.class), eq(index));

        when(esOps.exists("2002", index)).thenReturn(true);
        sync.updateStatsIfExists(2002L, 999L, 66L);
        verify(esOps).update(any(UpdateQuery.class), eq(index));

        doThrow(new RuntimeException("ES unavailable")).when(esOps).update(any(UpdateQuery.class), eq(index));
        assertThrows(RuntimeException.class, () -> sync.updateStatsIfExists(2002L, 1000L, 67L));
    }

    @Test
    void ensuresIkIndicesInitializedBeforeWritingToElasticsearch() {
        ElasticsearchOperations esOps = mock(ElasticsearchOperations.class);
        UserMapper userMapper = mock(UserMapper.class);
        VideoStatsMapper videoStatsMapper = mock(VideoStatsMapper.class);
        ElasticsearchIndexInitializer initializer = mock(ElasticsearchIndexInitializer.class);
        VideoIndexSync sync = new VideoIndexSync(esOps, userMapper, videoStatsMapper, objectMapper, initializer);

        CanalRowChange videoChange = new CanalRowChange(
                "mos", "video", CanalEntry.EventType.INSERT,
                Map.of(), Map.of("video_id", "2001", "user_id", "1001", "title", "测试视频", "status", "2", "is_delete", "0"));

        sync.handleVideoChange(videoChange);
        InOrder order = inOrder(initializer, esOps);
        order.verify(initializer).ensureInitializedIfNeeded();
        order.verify(esOps).save(any(VideoDoc.class), eq(IndexCoordinates.of(SearchIndexConstants.VIDEO_INDEX_ALIAS)));

        ElasticsearchOperations esOpsBlocked = mock(ElasticsearchOperations.class);
        doThrow(new IllegalStateException("ES unavailable")).when(initializer).ensureInitializedIfNeeded();
        VideoIndexSync blockedSync = new VideoIndexSync(
                esOpsBlocked, userMapper, videoStatsMapper, objectMapper, initializer);
        assertThrows(IllegalStateException.class, () -> blockedSync.handleVideoChange(videoChange));
        verifyNoInteractions(esOpsBlocked);
    }
}
