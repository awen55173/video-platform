package com.mos.search.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mos.common.BusinessException;
import com.mos.common.ErrorCode;
import com.mos.common.ThrowUtils;
import com.mos.search.model.doc.SearchIndexConstants;
import com.mos.search.model.doc.UserDoc;
import com.mos.search.model.doc.VideoDoc;
import com.mos.search.model.vo.SearchRebuildResultVO;
import com.mos.search.service.SearchIndexRebuildService;
import com.mos.security.CurrentUser;
import com.mos.user.model.entity.User;
import com.mos.user.model.entity.UserStats;
import com.mos.user.repository.UserMapper;
import com.mos.user.repository.UserStatsMapper;
import com.mos.video.model.entity.Video;
import com.mos.video.model.entity.VideoStats;
import com.mos.video.model.enums.VideoStatus;
import com.mos.video.repository.VideoMapper;
import com.mos.video.repository.VideoStatsMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.elasticsearch.core.ElasticsearchOperations;
import org.springframework.data.elasticsearch.core.IndexOperations;
import org.springframework.data.elasticsearch.core.document.Document;
import org.springframework.data.elasticsearch.core.index.AliasAction;
import org.springframework.data.elasticsearch.core.index.AliasActionParameters;
import org.springframework.data.elasticsearch.core.index.AliasActions;
import org.springframework.data.elasticsearch.core.index.AliasData;
import org.springframework.data.elasticsearch.core.mapping.IndexCoordinates;
import org.springframework.data.elasticsearch.core.query.IndexQuery;
import org.springframework.data.elasticsearch.core.query.IndexQueryBuilder;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * 零停机 Elasticsearch 全量重建实现：按主键游标分页读取 MySQL 写入全新带时间戳索引后原子切换别名
 *
 * <p>增量窗口边界：全量扫描期间若已扫过的历史记录恰好发生更新，Canal 在别名切换前仍会把增量写入旧索引；当前中小数据量下全量重建秒级完成，该窗口期可接受，大规模生产场景可扩展为“双写或按重建起点重放 Binlog/增量补偿”。
 */
@Slf4j
@Service
public class SearchIndexRebuildServiceImpl implements SearchIndexRebuildService {

    private static final String ADMIN_ROLE = "admin";
    private static final TypeReference<List<String>> STRING_LIST_TYPE = new TypeReference<>() {
    };
    private static final DateTimeFormatter INDEX_SUFFIX_FORMATTER =
            DateTimeFormatter.ofPattern("yyyyMMddHHmmssSSS").withZone(ZoneOffset.UTC);

    private final Supplier<ElasticsearchOperations> elasticsearchOperationsSupplier;
    private final VideoMapper videoMapper;
    private final VideoStatsMapper videoStatsMapper;
    private final UserMapper userMapper;
    private final UserStatsMapper userStatsMapper;
    private final ObjectMapper objectMapper;
    private final AtomicBoolean rebuilding = new AtomicBoolean(false);

    @Autowired
    public SearchIndexRebuildServiceImpl(
            ObjectProvider<ElasticsearchOperations> elasticsearchOperationsProvider,
            VideoMapper videoMapper,
            VideoStatsMapper videoStatsMapper,
            UserMapper userMapper,
            UserStatsMapper userStatsMapper,
            ObjectMapper objectMapper) {
        this(
                elasticsearchOperationsProvider::getIfAvailable,
                videoMapper,
                videoStatsMapper,
                userMapper,
                userStatsMapper,
                objectMapper
        );
    }

    SearchIndexRebuildServiceImpl(
            ElasticsearchOperations elasticsearchOperations,
            VideoMapper videoMapper,
            VideoStatsMapper videoStatsMapper,
            UserMapper userMapper,
            UserStatsMapper userStatsMapper,
            ObjectMapper objectMapper) {
        this(
                () -> elasticsearchOperations,
                videoMapper,
                videoStatsMapper,
                userMapper,
                userStatsMapper,
                objectMapper
        );
    }

    private SearchIndexRebuildServiceImpl(
            Supplier<ElasticsearchOperations> elasticsearchOperationsSupplier,
            VideoMapper videoMapper,
            VideoStatsMapper videoStatsMapper,
            UserMapper userMapper,
            UserStatsMapper userStatsMapper,
            ObjectMapper objectMapper) {
        this.elasticsearchOperationsSupplier = elasticsearchOperationsSupplier;
        this.videoMapper = videoMapper;
        this.videoStatsMapper = videoStatsMapper;
        this.userMapper = userMapper;
        this.userStatsMapper = userStatsMapper;
        this.objectMapper = objectMapper;
    }

    @Override
    public SearchRebuildResultVO rebuildAllAsAdmin() {
        long currentUserId = CurrentUser.requireUserId();
        User currentUser = userMapper.selectById(currentUserId);
        if (currentUser == null || !ADMIN_ROLE.equalsIgnoreCase(currentUser.getRole())) {
            throw new BusinessException(ErrorCode.NO_AUTH_ERROR, "仅管理员可执行索引全量重建");
        }
        return rebuildAll();
    }

    @Override
    public SearchRebuildResultVO rebuildAll() {
        ElasticsearchOperations esOps = elasticsearchOperationsSupplier.get();
        ThrowUtils.throwIf(esOps == null, ErrorCode.SYSTEM_ERROR, "搜索服务未启用");
        if (!rebuilding.compareAndSet(false, true)) {
            throw new BusinessException(ErrorCode.CONFLICT_ERROR, "全量索引重建正在执行中");
        }
        long startNs = System.nanoTime();
        try {
            String suffix = INDEX_SUFFIX_FORMATTER.format(Instant.now());
            String videoTargetIndex = SearchIndexConstants.VIDEO_INDEX_ALIAS + "_" + suffix;
            String userTargetIndex = SearchIndexConstants.USER_INDEX_ALIAS + "_" + suffix;

            long videoCount = rebuildVideoIndex(esOps, videoTargetIndex);
            long userCount = rebuildUserIndex(esOps, userTargetIndex);
            long durationMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNs);

            log.info("Completed ES full index rebuild: videoIndex={} ({}), userIndex={} ({}), durationMs={}",
                    videoTargetIndex, videoCount, userTargetIndex, userCount, durationMs);
            return new SearchRebuildResultVO(videoTargetIndex, videoCount, userTargetIndex, userCount, durationMs);
        } finally {
            rebuilding.set(false);
        }
    }

    private long rebuildVideoIndex(ElasticsearchOperations esOps, String newIndexName) {
        IndexCoordinates newIndex = IndexCoordinates.of(newIndexName);
        IndexOperations newIndexOps = esOps.indexOps(newIndex);
        boolean created = createIndexWithMapping(newIndexOps, newIndexName, VideoDoc.class);
        try {
            long total = 0L;
            long lastVideoId = 0L;
            while (true) {
                List<Video> batch = videoMapper.selectList(
                        new LambdaQueryWrapper<Video>()
                                .eq(Video::getStatus, VideoStatus.PUBLISHED.getCode())
                                .gt(Video::getVideoId, lastVideoId)
                                .orderByAsc(Video::getVideoId)
                                .last("LIMIT " + BATCH_SIZE)
                );
                if (batch == null || batch.isEmpty()) {
                    break;
                }
                List<IndexQuery> queries = toVideoIndexQueries(batch);
                if (!queries.isEmpty()) {
                    esOps.bulkIndex(queries, newIndex);
                    total += queries.size();
                }
                lastVideoId = batch.get(batch.size() - 1).getVideoId();
                if (batch.size() < BATCH_SIZE) {
                    break;
                }
            }
            newIndexOps.refresh();
            switchAliasAndCleanupOldIndices(esOps, SearchIndexConstants.VIDEO_INDEX_ALIAS, newIndexName);
            return total;
        } catch (RuntimeException ex) {
            if (created) {
                deleteIndexQuietly(newIndexOps, newIndexName);
            }
            throw ex;
        }
    }

    private long rebuildUserIndex(ElasticsearchOperations esOps, String newIndexName) {
        IndexCoordinates newIndex = IndexCoordinates.of(newIndexName);
        IndexOperations newIndexOps = esOps.indexOps(newIndex);
        boolean created = createIndexWithMapping(newIndexOps, newIndexName, UserDoc.class);
        try {
            long total = 0L;
            long lastUserId = 0L;
            while (true) {
                List<User> batch = userMapper.selectList(
                        new LambdaQueryWrapper<User>()
                                .gt(User::getUserId, lastUserId)
                                .orderByAsc(User::getUserId)
                                .last("LIMIT " + BATCH_SIZE)
                );
                if (batch == null || batch.isEmpty()) {
                    break;
                }
                List<IndexQuery> queries = toUserIndexQueries(batch);
                if (!queries.isEmpty()) {
                    esOps.bulkIndex(queries, newIndex);
                    total += queries.size();
                }
                lastUserId = batch.get(batch.size() - 1).getUserId();
                if (batch.size() < BATCH_SIZE) {
                    break;
                }
            }
            newIndexOps.refresh();
            switchAliasAndCleanupOldIndices(esOps, SearchIndexConstants.USER_INDEX_ALIAS, newIndexName);
            return total;
        } catch (RuntimeException ex) {
            if (created) {
                deleteIndexQuietly(newIndexOps, newIndexName);
            }
            throw ex;
        }
    }

    private boolean createIndexWithMapping(IndexOperations indexOps, String indexName, Class<?> docClass) {
        Document mapping = indexOps.createMapping(docClass);
        boolean created = indexOps.create(Map.of(), mapping);
        if (!created) {
            throw new IllegalStateException("Failed to create Elasticsearch rebuild index: " + indexName);
        }
        return true;
    }

    private void switchAliasAndCleanupOldIndices(
            ElasticsearchOperations esOps,
            String aliasName,
            String newIndexName) {
        IndexOperations aliasOps = esOps.indexOps(IndexCoordinates.of(aliasName));
        Set<String> oldIndices = Set.of();
        if (aliasOps.exists()) {
            Map<String, Set<AliasData>> existing = aliasOps.getAliases(aliasName);
            oldIndices = existing != null ? existing.keySet() : Set.of();
        }

        AliasActions actions = new AliasActions();
        List<String> indicesToDelete = new ArrayList<>();
        for (String oldIndex : oldIndices) {
            if (oldIndex != null && !oldIndex.equals(newIndexName)) {
                actions.add(new AliasAction.Remove(
                        AliasActionParameters.builder()
                                .withIndices(oldIndex)
                                .withAliases(aliasName)
                                .build()
                ));
                indicesToDelete.add(oldIndex);
            }
        }
        actions.add(new AliasAction.Add(
                AliasActionParameters.builder()
                        .withIndices(newIndexName)
                        .withAliases(aliasName)
                        .build()
        ));

        boolean switched = esOps.indexOps(IndexCoordinates.of(newIndexName)).alias(actions);
        if (!switched) {
            throw new IllegalStateException(
                    "Failed to switch Elasticsearch alias '" + aliasName + "' to '" + newIndexName + "'");
        }
        log.info("Atomically switched alias '{}' -> '{}' (removed old indices={})",
                aliasName, newIndexName, indicesToDelete);

        for (String oldIndex : indicesToDelete) {
            deleteIndexQuietly(esOps.indexOps(IndexCoordinates.of(oldIndex)), oldIndex);
        }
    }

    private List<IndexQuery> toVideoIndexQueries(List<Video> videos) {
        List<Long> userIds = videos.stream()
                .map(Video::getUserId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        List<Long> videoIds = videos.stream()
                .map(Video::getVideoId)
                .filter(Objects::nonNull)
                .toList();

        Map<Long, User> userMap = userIds.isEmpty()
                ? Collections.emptyMap()
                : userMapper.selectByIds(userIds).stream()
                        .collect(Collectors.toMap(User::getUserId, Function.identity(), (a, b) -> a));
        Map<Long, VideoStats> statsMap = videoIds.isEmpty()
                ? Collections.emptyMap()
                : videoStatsMapper.selectByIds(videoIds).stream()
                        .collect(Collectors.toMap(VideoStats::getVideoId, Function.identity(), (a, b) -> a));

        List<IndexQuery> queries = new ArrayList<>(videos.size());
        for (Video video : videos) {
            User author = userMap.get(video.getUserId());
            VideoStats stats = statsMap.get(video.getVideoId());
            VideoDoc doc = VideoDoc.builder()
                    .id(video.getVideoId())
                    .title(nonNull(video.getTitle()))
                    .description(nonNull(video.getDescription()))
                    .tags(parseTags(video.getVideoId(), video.getTags()))
                    .userId(video.getUserId())
                    .nickname(author != null && author.getNickname() != null ? author.getNickname() : "")
                    .coverUrl(nonNull(video.getCoverUrl()))
                    .duration(video.getDuration() != null ? video.getDuration() : 0.0)
                    .viewCount(stats != null && stats.getViewCount() != null ? stats.getViewCount() : 0L)
                    .bulletCount(stats != null && stats.getBulletCount() != null ? stats.getBulletCount() : 0L)
                    .createTime(video.getCreateTime())
                    .build();
            queries.add(new IndexQueryBuilder()
                    .withId(String.valueOf(doc.getId()))
                    .withObject(doc)
                    .build());
        }
        return queries;
    }

    private List<IndexQuery> toUserIndexQueries(List<User> users) {
        List<Long> userIds = users.stream()
                .map(User::getUserId)
                .filter(Objects::nonNull)
                .toList();
        Map<Long, UserStats> statsMap = userIds.isEmpty()
                ? Collections.emptyMap()
                : userStatsMapper.selectByIds(userIds).stream()
                        .collect(Collectors.toMap(UserStats::getUserId, Function.identity(), (a, b) -> a));

        List<IndexQuery> queries = new ArrayList<>(users.size());
        for (User user : users) {
            UserStats stats = statsMap.get(user.getUserId());
            UserDoc doc = UserDoc.builder()
                    .id(user.getUserId())
                    .nickname(nonNull(user.getNickname()))
                    .avatar(nonNull(user.getAvatar()))
                    .description(nonNull(user.getDescription()))
                    .followers(stats != null && stats.getFollowers() != null ? stats.getFollowers() : 0L)
                    .videoCount(stats != null && stats.getVideoCount() != null ? stats.getVideoCount() : 0L)
                    .build();
            queries.add(new IndexQueryBuilder()
                    .withId(String.valueOf(doc.getId()))
                    .withObject(doc)
                    .build());
        }
        return queries;
    }

    private List<String> parseTags(Long videoId, String rawTags) {
        if (rawTags == null || rawTags.isBlank()) {
            return List.of();
        }
        try {
            List<String> parsed = objectMapper.readValue(rawTags, STRING_LIST_TYPE);
            return parsed != null ? parsed : List.of();
        } catch (Exception ex) {
            log.warn("Failed to parse tags JSON during rebuild for videoId={}, raw={}", videoId, rawTags, ex);
            return List.of();
        }
    }

    private static void deleteIndexQuietly(IndexOperations indexOps, String indexName) {
        try {
            indexOps.delete();
        } catch (Exception ex) {
            log.warn("Best-effort cleanup failed for Elasticsearch index '{}'", indexName, ex);
        }
    }

    private static String nonNull(String value) {
        return value == null ? "" : value;
    }
}
