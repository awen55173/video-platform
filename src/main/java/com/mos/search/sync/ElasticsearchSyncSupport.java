package com.mos.search.sync;

import co.elastic.clients.elasticsearch._types.ElasticsearchException;
import com.mos.search.config.ElasticsearchIndexInitializer;
import org.springframework.data.elasticsearch.core.ElasticsearchOperations;
import org.springframework.data.elasticsearch.core.document.Document;
import org.springframework.data.elasticsearch.core.mapping.IndexCoordinates;
import org.springframework.data.elasticsearch.core.query.UpdateQuery;

import java.util.Locale;
import java.util.Map;

/**
 * Elasticsearch 索引写入、存在性局更新与 404 文档缺失判定共享辅助类
 */
final class ElasticsearchSyncSupport {

    private ElasticsearchSyncSupport() {
    }

    static void ensureInitializedIfNeeded(ElasticsearchIndexInitializer initializer) {
        if (initializer != null) {
            initializer.ensureInitializedIfNeeded();
        }
    }

    static void deleteById(ElasticsearchOperations operations, String indexAlias, long id) {
        String docId = String.valueOf(id);
        try {
            operations.delete(docId, IndexCoordinates.of(indexAlias));
        } catch (RuntimeException ex) {
            if (isDocumentMissingException(ex)) {
                return;
            }
            throw ex;
        }
    }

    static boolean partialUpdateIfExists(
            ElasticsearchOperations operations,
            String indexAlias,
            long id,
            Map<String, Object> fields) {
        String docId = String.valueOf(id);
        IndexCoordinates index = IndexCoordinates.of(indexAlias);
        if (!operations.exists(docId, index)) {
            return false;
        }
        UpdateQuery updateQuery = UpdateQuery.builder(docId)
                .withDocument(Document.from(fields))
                .withDocAsUpsert(false)
                .build();
        try {
            operations.update(updateQuery, index);
            return true;
        } catch (RuntimeException ex) {
            // 并发删档场景下文档刚被移除，仅吞掉 document_missing_exception；其余 ES 异常继续上抛触发回滚
            if (isDocumentMissingException(ex)) {
                return false;
            }
            throw ex;
        }
    }

    static boolean isDocumentMissingException(Throwable throwable) {
        Throwable cursor = throwable;
        while (cursor != null) {
            if (cursor instanceof ElasticsearchException esEx) {
                String errorType = esEx.error() != null ? esEx.error().type() : null;
                if ("document_missing_exception".equals(errorType)) {
                    return true;
                }
            }
            String message = cursor.getMessage();
            if (message != null && message.toLowerCase(Locale.ROOT).contains("document_missing_exception")) {
                return true;
            }
            cursor = cursor.getCause();
        }
        return false;
    }
}
