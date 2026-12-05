package com.mos.search.config;

import com.mos.testsupport.UnitTest;
import com.mos.search.model.doc.SearchIndexConstants;
import com.mos.search.model.doc.UserDoc;
import com.mos.search.model.doc.VideoDoc;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.data.elasticsearch.annotations.Document;
import org.springframework.data.elasticsearch.annotations.Field;
import org.springframework.data.elasticsearch.annotations.FieldType;
import org.springframework.data.elasticsearch.annotations.MultiField;
import org.springframework.data.elasticsearch.core.ElasticsearchOperations;
import org.springframework.data.elasticsearch.core.IndexOperations;
import org.springframework.data.elasticsearch.core.index.AliasAction;
import org.springframework.data.elasticsearch.core.index.AliasActions;
import org.springframework.data.elasticsearch.core.mapping.IndexCoordinates;

import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@UnitTest
class ElasticsearchIndexInitializerTest {

    @Test
    void createsIndicesWithMappingsAndBindsAliasesWhenMissing() {
        ElasticsearchOperations operations = mock(ElasticsearchOperations.class);
        IndexOperations videoAliasOps = mock(IndexOperations.class);
        IndexOperations videoPhysOps = mock(IndexOperations.class);
        IndexOperations userAliasOps = mock(IndexOperations.class);
        IndexOperations userPhysOps = mock(IndexOperations.class);

        when(operations.indexOps(IndexCoordinates.of(SearchIndexConstants.VIDEO_INDEX_ALIAS))).thenReturn(videoAliasOps);
        when(operations.indexOps(IndexCoordinates.of(SearchIndexConstants.VIDEO_INITIAL_INDEX))).thenReturn(videoPhysOps);
        when(operations.indexOps(IndexCoordinates.of(SearchIndexConstants.USER_INDEX_ALIAS))).thenReturn(userAliasOps);
        when(operations.indexOps(IndexCoordinates.of(SearchIndexConstants.USER_INITIAL_INDEX))).thenReturn(userPhysOps);

        org.springframework.data.elasticsearch.core.document.Document videoMapping =
                org.springframework.data.elasticsearch.core.document.Document.create();
        org.springframework.data.elasticsearch.core.document.Document userMapping =
                org.springframework.data.elasticsearch.core.document.Document.create();

        when(videoAliasOps.exists()).thenReturn(false);
        when(videoPhysOps.exists()).thenReturn(false);
        when(videoPhysOps.createMapping(VideoDoc.class)).thenReturn(videoMapping);
        when(videoPhysOps.create(Map.of(), videoMapping)).thenReturn(true);
        when(videoPhysOps.alias(any(AliasActions.class))).thenReturn(true);

        when(userAliasOps.exists()).thenReturn(false);
        when(userPhysOps.exists()).thenReturn(false);
        when(userPhysOps.createMapping(UserDoc.class)).thenReturn(userMapping);
        when(userPhysOps.create(Map.of(), userMapping)).thenReturn(true);
        when(userPhysOps.alias(any(AliasActions.class))).thenReturn(true);

        ElasticsearchIndexInitializer initializer = new ElasticsearchIndexInitializer(operations);
        initializer.run(new DefaultApplicationArguments());

        verify(videoPhysOps).create(eq(Map.of()), eq(videoMapping));
        verify(userPhysOps).create(eq(Map.of()), eq(userMapping));

        ArgumentCaptor<AliasActions> videoAliasCaptor = ArgumentCaptor.forClass(AliasActions.class);
        verify(videoPhysOps).alias(videoAliasCaptor.capture());
        assertAliasAction(videoAliasCaptor.getValue(),
                SearchIndexConstants.VIDEO_INITIAL_INDEX, SearchIndexConstants.VIDEO_INDEX_ALIAS);

        ArgumentCaptor<AliasActions> userAliasCaptor = ArgumentCaptor.forClass(AliasActions.class);
        verify(userPhysOps).alias(userAliasCaptor.capture());
        assertAliasAction(userAliasCaptor.getValue(),
                SearchIndexConstants.USER_INITIAL_INDEX, SearchIndexConstants.USER_INDEX_ALIAS);
    }

    @Test
    void skipsInitializationWhenAliasesAlreadyExist() {
        ElasticsearchOperations operations = mock(ElasticsearchOperations.class);
        IndexOperations videoAliasOps = mock(IndexOperations.class);
        IndexOperations userAliasOps = mock(IndexOperations.class);

        when(operations.indexOps(IndexCoordinates.of(SearchIndexConstants.VIDEO_INDEX_ALIAS))).thenReturn(videoAliasOps);
        when(operations.indexOps(IndexCoordinates.of(SearchIndexConstants.USER_INDEX_ALIAS))).thenReturn(userAliasOps);
        when(videoAliasOps.exists()).thenReturn(true);
        when(userAliasOps.exists()).thenReturn(true);

        ElasticsearchIndexInitializer initializer = new ElasticsearchIndexInitializer(operations);
        initializer.ensureIndicesInitialized();

        verify(operations, never()).indexOps(IndexCoordinates.of(SearchIndexConstants.VIDEO_INITIAL_INDEX));
        verify(operations, never()).indexOps(IndexCoordinates.of(SearchIndexConstants.USER_INITIAL_INDEX));
    }

    @Test
    void bindsAliasesWithoutRecreatingWhenPhysicalIndicesAlreadyExist() {
        ElasticsearchOperations operations = mock(ElasticsearchOperations.class);
        IndexOperations videoAliasOps = mock(IndexOperations.class);
        IndexOperations videoPhysOps = mock(IndexOperations.class);
        IndexOperations userAliasOps = mock(IndexOperations.class);
        IndexOperations userPhysOps = mock(IndexOperations.class);

        when(operations.indexOps(IndexCoordinates.of(SearchIndexConstants.VIDEO_INDEX_ALIAS))).thenReturn(videoAliasOps);
        when(operations.indexOps(IndexCoordinates.of(SearchIndexConstants.VIDEO_INITIAL_INDEX))).thenReturn(videoPhysOps);
        when(operations.indexOps(IndexCoordinates.of(SearchIndexConstants.USER_INDEX_ALIAS))).thenReturn(userAliasOps);
        when(operations.indexOps(IndexCoordinates.of(SearchIndexConstants.USER_INITIAL_INDEX))).thenReturn(userPhysOps);

        when(videoAliasOps.exists()).thenReturn(false);
        when(videoPhysOps.exists()).thenReturn(true);
        when(videoPhysOps.alias(any(AliasActions.class))).thenReturn(true);

        when(userAliasOps.exists()).thenReturn(false);
        when(userPhysOps.exists()).thenReturn(true);
        when(userPhysOps.alias(any(AliasActions.class))).thenReturn(true);

        ElasticsearchIndexInitializer initializer = new ElasticsearchIndexInitializer(operations);
        initializer.ensureIndicesInitialized();

        verify(videoPhysOps, never()).create(any(), any());
        verify(userPhysOps, never()).create(any(), any());
        verify(videoPhysOps).alias(any(AliasActions.class));
        verify(userPhysOps).alias(any(AliasActions.class));
    }

    @Test
    void configuresIkAnalyzersAndDisablesAutoIndexCreationOnDocuments() throws Exception {
        Document videoDocument = VideoDoc.class.getAnnotation(Document.class);
        assertNotNull(videoDocument);
        assertEquals(SearchIndexConstants.VIDEO_INDEX_ALIAS, videoDocument.indexName());
        assertFalse(videoDocument.createIndex());

        assertIkField(VideoDoc.class.getDeclaredField("title").getAnnotation(Field.class));
        assertIkField(VideoDoc.class.getDeclaredField("description").getAnnotation(Field.class));
        assertIkMultiField(VideoDoc.class.getDeclaredField("tags").getAnnotation(MultiField.class));
        assertIkMultiField(VideoDoc.class.getDeclaredField("nickname").getAnnotation(MultiField.class));

        Field coverUrlField = VideoDoc.class.getDeclaredField("coverUrl").getAnnotation(Field.class);
        assertNotNull(coverUrlField);
        assertEquals(FieldType.Keyword, coverUrlField.type());
        assertFalse(coverUrlField.index());

        Document userDocument = UserDoc.class.getAnnotation(Document.class);
        assertNotNull(userDocument);
        assertEquals(SearchIndexConstants.USER_INDEX_ALIAS, userDocument.indexName());
        assertFalse(userDocument.createIndex());

        assertIkMultiField(UserDoc.class.getDeclaredField("nickname").getAnnotation(MultiField.class));
        assertIkField(UserDoc.class.getDeclaredField("description").getAnnotation(Field.class));

        Field avatarField = UserDoc.class.getDeclaredField("avatar").getAnnotation(Field.class);
        assertNotNull(avatarField);
        assertEquals(FieldType.Keyword, avatarField.type());
        assertFalse(avatarField.index());
    }

    @Test
    void toleratesEsOutageOnStartupAndLazilyInitializesOnRecovery() {
        ElasticsearchOperations operations = mock(ElasticsearchOperations.class);
        IndexOperations videoAliasOps = mock(IndexOperations.class);
        IndexOperations videoPhysOps = mock(IndexOperations.class);
        IndexOperations userAliasOps = mock(IndexOperations.class);
        IndexOperations userPhysOps = mock(IndexOperations.class);

        when(operations.indexOps(IndexCoordinates.of(SearchIndexConstants.VIDEO_INDEX_ALIAS))).thenReturn(videoAliasOps);
        when(operations.indexOps(IndexCoordinates.of(SearchIndexConstants.VIDEO_INITIAL_INDEX))).thenReturn(videoPhysOps);
        when(operations.indexOps(IndexCoordinates.of(SearchIndexConstants.USER_INDEX_ALIAS))).thenReturn(userAliasOps);
        when(operations.indexOps(IndexCoordinates.of(SearchIndexConstants.USER_INITIAL_INDEX))).thenReturn(userPhysOps);

        AtomicBoolean esDown = new AtomicBoolean(true);
        when(videoAliasOps.exists()).thenAnswer(invocation -> {
            if (esDown.get()) {
                throw new IllegalStateException("ES cold start not ready");
            }
            return false;
        });
        when(userAliasOps.exists()).thenReturn(false);

        org.springframework.data.elasticsearch.core.document.Document mapping =
                org.springframework.data.elasticsearch.core.document.Document.create();
        when(videoPhysOps.exists()).thenReturn(false);
        when(videoPhysOps.createMapping(VideoDoc.class)).thenReturn(mapping);
        when(videoPhysOps.create(Map.of(), mapping)).thenReturn(true);
        when(videoPhysOps.alias(any(AliasActions.class))).thenReturn(true);

        when(userPhysOps.exists()).thenReturn(false);
        when(userPhysOps.createMapping(UserDoc.class)).thenReturn(mapping);
        when(userPhysOps.create(Map.of(), mapping)).thenReturn(true);
        when(userPhysOps.alias(any(AliasActions.class))).thenReturn(true);

        ElasticsearchIndexInitializer initializer = new ElasticsearchIndexInitializer(operations);

        // 启动期 ES 不可用：记录告警放行启动，不抛异常，initialized 保持 false
        initializer.run(new DefaultApplicationArguments());
        assertFalse(initializer.isInitialized());

        // ES 仍未就绪期间：写入前懒检查抛异常，触发 Canal 回滚重试
        assertThrows(IllegalStateException.class, initializer::ensureInitializedIfNeeded);
        assertFalse(initializer.isInitialized());

        // ES 恢复后：首次写入前自动创建带 IK 的索引并绑定别名，此后跳过重复检查
        esDown.set(false);
        initializer.ensureInitializedIfNeeded();
        assertTrue(initializer.isInitialized());
        initializer.ensureInitializedIfNeeded();

        verify(videoPhysOps, times(1)).create(eq(Map.of()), eq(mapping));
        verify(userPhysOps, times(1)).create(eq(Map.of()), eq(mapping));
        verify(operations, times(3)).indexOps(IndexCoordinates.of(SearchIndexConstants.VIDEO_INDEX_ALIAS));
    }

    private static void assertAliasAction(AliasActions actions, String expectedIndex, String expectedAlias) {
        assertEquals(1, actions.getActions().size());
        AliasAction action = actions.getActions().get(0);
        AliasAction.Add add = (AliasAction.Add) action;
        assertArrayEquals(new String[]{expectedIndex}, add.getParameters().getIndices());
        assertArrayEquals(new String[]{expectedAlias}, add.getParameters().getAliases());
    }

    private static void assertIkField(Field field) {
        assertNotNull(field);
        assertEquals(FieldType.Text, field.type());
        assertEquals(SearchIndexConstants.IK_INDEX_ANALYZER, field.analyzer());
        assertEquals(SearchIndexConstants.IK_SEARCH_ANALYZER, field.searchAnalyzer());
    }

    private static void assertIkMultiField(MultiField multiField) {
        assertNotNull(multiField);
        assertIkField(multiField.mainField());
        assertEquals(1, multiField.otherFields().length);
        assertEquals("keyword", multiField.otherFields()[0].suffix());
        assertEquals(FieldType.Keyword, multiField.otherFields()[0].type());
    }
}
