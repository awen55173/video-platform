package com.mos.search.config;

import com.mos.search.model.doc.SearchIndexConstants;
import com.mos.search.model.doc.UserDoc;
import com.mos.search.model.doc.VideoDoc;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.elasticsearch.core.ElasticsearchOperations;
import org.springframework.data.elasticsearch.core.IndexOperations;
import org.springframework.data.elasticsearch.core.document.Document;
import org.springframework.data.elasticsearch.core.index.AliasAction;
import org.springframework.data.elasticsearch.core.index.AliasActionParameters;
import org.springframework.data.elasticsearch.core.index.AliasActions;
import org.springframework.data.elasticsearch.core.mapping.IndexCoordinates;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * 启动期自动初始化 Elasticsearch 物理索引、IK Mapping 与查询别名（支持零停机别名切换重建）
 */
@Slf4j
@Component
@ConditionalOnBean(ElasticsearchOperations.class)
@ConditionalOnProperty(prefix = "mos.elasticsearch", name = "init-indices", havingValue = "true", matchIfMissing = true)
public class ElasticsearchIndexInitializer implements ApplicationRunner {

    private final ElasticsearchOperations elasticsearchOperations;

    public ElasticsearchIndexInitializer(ElasticsearchOperations elasticsearchOperations) {
        this.elasticsearchOperations = elasticsearchOperations;
    }

    @Override
    public void run(ApplicationArguments args) {
        ensureIndicesInitialized();
    }

    /**
     * 幂等确保视频与用户索引别名、物理索引及 IK Mapping 均已就绪
     */
    public void ensureIndicesInitialized() {
        ensureIndexWithAlias(
                SearchIndexConstants.VIDEO_INDEX_ALIAS,
                SearchIndexConstants.VIDEO_INITIAL_INDEX,
                VideoDoc.class
        );
        ensureIndexWithAlias(
                SearchIndexConstants.USER_INDEX_ALIAS,
                SearchIndexConstants.USER_INITIAL_INDEX,
                UserDoc.class
        );
    }

    private void ensureIndexWithAlias(String aliasName, String initialIndexName, Class<?> docClass) {
        IndexOperations aliasOps = elasticsearchOperations.indexOps(IndexCoordinates.of(aliasName));
        if (aliasOps.exists()) {
            log.info("Elasticsearch alias '{}' already exists, skipping index initialization", aliasName);
            return;
        }

        IndexOperations physicalOps = elasticsearchOperations.indexOps(IndexCoordinates.of(initialIndexName));
        if (!physicalOps.exists()) {
            Document mapping = physicalOps.createMapping(docClass);
            boolean created = physicalOps.create(Map.of(), mapping);
            if (!created) {
                throw new IllegalStateException("Failed to create Elasticsearch index: " + initialIndexName);
            }
            log.info("Created Elasticsearch index '{}' with IK mapping for {}",
                    initialIndexName, docClass.getSimpleName());
        } else {
            log.info("Elasticsearch physical index '{}' already exists without alias '{}'",
                    initialIndexName, aliasName);
        }

        AliasActions aliasActions = new AliasActions(new AliasAction.Add(
                AliasActionParameters.builder()
                        .withIndices(initialIndexName)
                        .withAliases(aliasName)
                        .build()
        ));
        boolean aliased = physicalOps.alias(aliasActions);
        if (!aliased) {
            throw new IllegalStateException(
                    "Failed to bind Elasticsearch alias '" + aliasName + "' to index '" + initialIndexName + "'");
        }
        log.info("Bound Elasticsearch alias '{}' -> '{}'", aliasName, initialIndexName);
    }
}
