package com.mos.search.sync;

import com.alibaba.otter.canal.protocol.CanalEntry;
import com.mos.search.config.ElasticsearchIndexInitializer;
import com.mos.search.model.doc.SearchIndexConstants;
import com.mos.search.model.doc.UserDoc;
import com.mos.user.model.entity.UserStats;
import com.mos.user.repository.UserStatsMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.elasticsearch.core.ElasticsearchOperations;
import org.springframework.data.elasticsearch.core.mapping.IndexCoordinates;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * 将 `user` 与 `user_stats` 表的 Binlog 变更同步到 Elasticsearch 用户索引
 *
 * <p>变更传播边界：用户改昵称仅覆盖 `mos_user` 文档，不扇出重刷历史 `VideoDoc.nickname` 与视频详情缓存 `authorNickname`（避免大 UP 主改名引发写放大），如需全量对齐可通过搜索重建接口刷新。
 */
@Slf4j
@Component
@ConditionalOnProperty(prefix = "mos.elasticsearch", name = "enabled", havingValue = "true", matchIfMissing = true)
public class UserIndexSync {

    private final ElasticsearchOperations elasticsearchOperations;
    private final UserStatsMapper userStatsMapper;
    private final ElasticsearchIndexInitializer indexInitializer;

    public UserIndexSync(ElasticsearchOperations elasticsearchOperations, UserStatsMapper userStatsMapper) {
        this(elasticsearchOperations, userStatsMapper, (ElasticsearchIndexInitializer) null);
    }

    @Autowired
    public UserIndexSync(
            ElasticsearchOperations elasticsearchOperations,
            UserStatsMapper userStatsMapper,
            ObjectProvider<ElasticsearchIndexInitializer> indexInitializerProvider) {
        this(elasticsearchOperations, userStatsMapper,
                indexInitializerProvider == null ? null : indexInitializerProvider.getIfAvailable());
    }

    UserIndexSync(
            ElasticsearchOperations elasticsearchOperations,
            UserStatsMapper userStatsMapper,
            ElasticsearchIndexInitializer indexInitializer) {
        this.elasticsearchOperations = elasticsearchOperations;
        this.userStatsMapper = userStatsMapper;
        this.indexInitializer = indexInitializer;
    }

    /**
     * 处理 `user` 表的 INSERT / UPDATE / DELETE 事件
     */
    public void handleUserChange(CanalRowChange change) {
        Long userId = change.getLong("user_id");
        if (userId == null) {
            return;
        }
        ElasticsearchSyncSupport.ensureInitializedIfNeeded(indexInitializer);
        if (change.eventType() == CanalEntry.EventType.DELETE
                || Integer.valueOf(1).equals(change.getInt("is_delete"))) {
            ElasticsearchSyncSupport.deleteById(elasticsearchOperations, SearchIndexConstants.USER_INDEX_ALIAS, userId);
            log.debug("Deleted UserDoc from ES userId={}", userId);
            return;
        }

        UserStats stats = userStatsMapper.selectById(userId);
        long followers = stats != null && stats.getFollowers() != null ? stats.getFollowers() : 0L;
        long videoCount = stats != null && stats.getVideoCount() != null ? stats.getVideoCount() : 0L;

        UserDoc doc = UserDoc.builder()
                .id(userId)
                .nickname(nonNull(change.getString("nickname")))
                .avatar(nonNull(change.getString("avatar")))
                .description(nonNull(change.getString("description")))
                .followers(followers)
                .videoCount(videoCount)
                .build();

        elasticsearchOperations.save(doc, IndexCoordinates.of(SearchIndexConstants.USER_INDEX_ALIAS));
        log.debug("Saved UserDoc to ES userId={}, nickname={}", userId, doc.getNickname());
    }

    /**
     * 仅当用户文档已在 ES 中存在时，局部更新粉丝数与作品数
     */
    public void updateStatsIfExists(long userId, long followers, long videoCount) {
        ElasticsearchSyncSupport.ensureInitializedIfNeeded(indexInitializer);
        boolean updated = ElasticsearchSyncSupport.partialUpdateIfExists(
                elasticsearchOperations,
                SearchIndexConstants.USER_INDEX_ALIAS,
                userId,
                Map.of("followers", followers, "videoCount", videoCount)
        );
        if (updated) {
            log.debug("Updated UserDoc stats in ES userId={}, followers={}, videoCount={}",
                    userId, followers, videoCount);
        } else {
            log.debug("Skipped UserDoc stats update because document missing userId={}", userId);
        }
    }

    private static String nonNull(String value) {
        return value == null ? "" : value;
    }
}
