package com.mos.search.config;

import com.mos.search.model.doc.SearchIndexConstants;
import com.mos.search.model.doc.UserDoc;
import com.mos.search.model.doc.VideoDoc;
import com.mos.search.service.SearchIndexRebuildService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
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
 * 启动期自动初始化 Elasticsearch 物理索引、IK Mapping 与查询别名，或按配置触发全量重建
 */
@Slf4j
@Component
@ConditionalOnProperty(
        prefix = "mos.elasticsearch",
        name = {"enabled", "init-indices"},
        havingValue = "true",
        matchIfMissing = true
)
public class ElasticsearchIndexInitializer implements ApplicationRunner {

    private final ElasticsearchOperations elasticsearchOperations;
    private final ObjectProvider<SearchIndexRebuildService> rebuildServiceProvider;
    private final boolean rebuildOnStartup;
    private final Object initLock = new Object();
    private volatile boolean initialized;

    public ElasticsearchIndexInitializer(ElasticsearchOperations elasticsearchOperations) {
        this(elasticsearchOperations, null, false);
    }

    @Autowired
    public ElasticsearchIndexInitializer(
            ElasticsearchOperations elasticsearchOperations,
            ObjectProvider<SearchIndexRebuildService> rebuildServiceProvider,
            @Value("${mos.elasticsearch.rebuild-on-startup:false}") boolean rebuildOnStartup) {
        this.elasticsearchOperations = elasticsearchOperations;
        this.rebuildServiceProvider = rebuildServiceProvider;
        this.rebuildOnStartup = rebuildOnStartup;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (rebuildOnStartup) {
            SearchIndexRebuildService rebuildService =
                    rebuildServiceProvider == null ? null : rebuildServiceProvider.getIfAvailable();
            if (rebuildService == null) {
                throw new IllegalStateException(
                        "SearchIndexRebuildService bean missing while mos.elasticsearch.rebuild-on-startup=true");
            }
            log.info("mos.elasticsearch.rebuild-on-startup=true, executing full Elasticsearch index rebuild");
            try {
                rebuildService.rebuildAll();
                initialized = true;
            } catch (RuntimeException ex) {
                // 启动期允许 ES 尚未就绪：记录告警并放行启动，后续写入前由 ensureInitializedIfNeeded() 补建带 IK 的索引与别名
                log.warn("Elasticsearch unavailable during startup full rebuild; deferring index initialization until ES recovers", ex);
            }
            return;
        }
        try {
            ensureInitializedIfNeeded();
        } catch (RuntimeException ex) {
            log.warn("Elasticsearch unavailable during startup index check; deferring IK index/alias initialization until first sync", ex);
        }
    }

    /**
     * 写前懒检查：已就绪时仅一次 volatile 读零开销；若启动期 ES 不可用，则在此补建带 IK Mapping 的物理索引与别名
     */
    public void ensureInitializedIfNeeded() {
        if (initialized) {
            return;
        }
        synchronized (initLock) {
            if (initialized) {
                return;
            }
            ensureIndicesInitialized();
            initialized = true;
        }
    }

    /**
     * 返回当前是否已完成 ES 索引与别名初始化检查
     */
    public boolean isInitialized() {
        return initialized;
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
