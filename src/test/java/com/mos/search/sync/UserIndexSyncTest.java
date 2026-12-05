package com.mos.search.sync;

import com.mos.testsupport.UnitTest;
import co.elastic.clients.elasticsearch._types.ElasticsearchException;
import co.elastic.clients.elasticsearch._types.ErrorCause;
import co.elastic.clients.elasticsearch._types.ErrorResponse;
import com.alibaba.otter.canal.protocol.CanalEntry;
import com.mos.search.config.ElasticsearchIndexInitializer;
import com.mos.search.model.doc.SearchIndexConstants;
import com.mos.search.model.doc.UserDoc;
import com.mos.user.model.entity.UserStats;
import com.mos.user.repository.UserStatsMapper;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.data.elasticsearch.core.ElasticsearchOperations;
import org.springframework.data.elasticsearch.core.mapping.IndexCoordinates;
import org.springframework.data.elasticsearch.core.query.UpdateQuery;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
class UserIndexSyncTest {

    @Test
    void savesUserDocWithStatsOnInsertAndUpdate() {
        ElasticsearchOperations esOps = mock(ElasticsearchOperations.class);
        UserStatsMapper userStatsMapper = mock(UserStatsMapper.class);

        UserStats stats = new UserStats();
        stats.setUserId(1001L);
        stats.setFollowers(320L);
        stats.setVideoCount(12L);
        when(userStatsMapper.selectById(1001L)).thenReturn(stats);

        UserIndexSync sync = new UserIndexSync(esOps, userStatsMapper);
        Map<String, String> cols = new LinkedHashMap<>();
        cols.put("user_id", "1001");
        cols.put("nickname", "新昵称");
        cols.put("avatar", "/media/avatar.png");
        cols.put("description", "个人简介");
        cols.put("is_delete", "0");

        sync.handleUserChange(new CanalRowChange("mos", "user", CanalEntry.EventType.UPDATE, Map.of(), cols));

        ArgumentCaptor<UserDoc> captor = ArgumentCaptor.forClass(UserDoc.class);
        verify(esOps).save(captor.capture(), eq(IndexCoordinates.of(SearchIndexConstants.USER_INDEX_ALIAS)));
        UserDoc saved = captor.getValue();
        assertEquals(1001L, saved.getId());
        assertEquals("新昵称", saved.getNickname());
        assertEquals("/media/avatar.png", saved.getAvatar());
        assertEquals("个人简介", saved.getDescription());
        assertEquals(320L, saved.getFollowers());
        assertEquals(12L, saved.getVideoCount());
    }

    @Test
    void deletesUserDocOnDeleteOrSoftDelete() {
        ElasticsearchOperations esOps = mock(ElasticsearchOperations.class);
        UserStatsMapper userStatsMapper = mock(UserStatsMapper.class);
        UserIndexSync sync = new UserIndexSync(esOps, userStatsMapper);

        sync.handleUserChange(new CanalRowChange(
                "mos", "user", CanalEntry.EventType.UPDATE,
                Map.of(), Map.of("user_id", "1001", "is_delete", "1")));
        sync.handleUserChange(new CanalRowChange(
                "mos", "user", CanalEntry.EventType.DELETE,
                Map.of("user_id", "1002"), Map.of()));

        verify(esOps).delete("1001", IndexCoordinates.of(SearchIndexConstants.USER_INDEX_ALIAS));
        verify(esOps).delete("1002", IndexCoordinates.of(SearchIndexConstants.USER_INDEX_ALIAS));
    }

    @Test
    void updatesStatsOnlyWhenDocExistsAndPropagatesNon404Errors() {
        ElasticsearchOperations esOps = mock(ElasticsearchOperations.class);
        UserStatsMapper userStatsMapper = mock(UserStatsMapper.class);
        UserIndexSync sync = new UserIndexSync(esOps, userStatsMapper);
        IndexCoordinates index = IndexCoordinates.of(SearchIndexConstants.USER_INDEX_ALIAS);

        when(esOps.exists("1001", index)).thenReturn(false);
        sync.updateStatsIfExists(1001L, 10L, 2L);
        verify(esOps, never()).update(any(UpdateQuery.class), eq(index));

        when(esOps.exists("1002", index)).thenReturn(true);
        sync.updateStatsIfExists(1002L, 88L, 9L);
        ArgumentCaptor<UpdateQuery> updateCaptor = ArgumentCaptor.forClass(UpdateQuery.class);
        verify(esOps).update(updateCaptor.capture(), eq(index));
        assertEquals("1002", updateCaptor.getValue().getId());
        assertFalse(Boolean.TRUE.equals(updateCaptor.getValue().getDocAsUpsert()));

        // 文档不存在异常在并发删档下安全忽略
        ElasticsearchException missingDoc = new ElasticsearchException(
                "update",
                ErrorResponse.of(r -> r.status(404)
                        .error(ErrorCause.of(c -> c.type("document_missing_exception").reason("missing"))))
        );
        when(esOps.update(any(UpdateQuery.class), eq(index))).thenThrow(missingDoc);
        sync.updateStatsIfExists(1002L, 89L, 9L);

        // 其他 ES 异常必须上抛以触发 Canal 批次回滚
        ElasticsearchException outage = new ElasticsearchException(
                "search/phase_execution_exception",
                ErrorResponse.of(r -> r.status(503).error(ErrorCause.of(c -> c.type("es_rejected").reason("down"))))
        );
        doThrow(outage).when(esOps).update(any(UpdateQuery.class), eq(index));
        assertThrows(ElasticsearchException.class, () -> sync.updateStatsIfExists(1002L, 90L, 9L));
    }

    @Test
    void ensuresIkIndicesInitializedBeforeWritingToElasticsearch() {
        ElasticsearchOperations esOps = mock(ElasticsearchOperations.class);
        UserStatsMapper userStatsMapper = mock(UserStatsMapper.class);
        ElasticsearchIndexInitializer initializer = mock(ElasticsearchIndexInitializer.class);
        UserIndexSync sync = new UserIndexSync(esOps, userStatsMapper, initializer);

        CanalRowChange userChange = new CanalRowChange(
                "mos", "user", CanalEntry.EventType.INSERT,
                Map.of(), Map.of("user_id", "1001", "nickname", "测试UP", "is_delete", "0"));

        sync.handleUserChange(userChange);
        InOrder order = inOrder(initializer, esOps);
        order.verify(initializer).ensureInitializedIfNeeded();
        order.verify(esOps).save(any(UserDoc.class), eq(IndexCoordinates.of(SearchIndexConstants.USER_INDEX_ALIAS)));

        ElasticsearchOperations esOpsBlocked = mock(ElasticsearchOperations.class);
        doThrow(new IllegalStateException("ES unavailable")).when(initializer).ensureInitializedIfNeeded();
        UserIndexSync blockedSync = new UserIndexSync(esOpsBlocked, userStatsMapper, initializer);
        assertThrows(IllegalStateException.class, () -> blockedSync.handleUserChange(userChange));
        verifyNoInteractions(esOpsBlocked);
    }
}
