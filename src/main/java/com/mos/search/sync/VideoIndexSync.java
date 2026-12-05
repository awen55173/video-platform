package com.mos.search.sync;

import com.alibaba.otter.canal.protocol.CanalEntry;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mos.search.config.ElasticsearchIndexInitializer;
import com.mos.search.model.doc.SearchIndexConstants;
import com.mos.search.model.doc.VideoDoc;
import com.mos.user.model.entity.User;
import com.mos.user.repository.UserMapper;
import com.mos.video.model.entity.VideoStats;
import com.mos.video.model.enums.VideoStatus;
import com.mos.video.repository.VideoStatsMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.elasticsearch.core.ElasticsearchOperations;
import org.springframework.data.elasticsearch.core.mapping.IndexCoordinates;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.temporal.ChronoField;
import java.util.List;
import java.util.Map;

/**
 * 将 `video` 与 `video_stats` 表的 Binlog 变更同步到 Elasticsearch 视频索引
 */
@Slf4j
@Component
@ConditionalOnProperty(prefix = "mos.elasticsearch", name = "enabled", havingValue = "true", matchIfMissing = true)
public class VideoIndexSync {

    private static final TypeReference<List<String>> STRING_LIST_TYPE = new TypeReference<>() {
    };
    private static final DateTimeFormatter BINLOG_DATE_TIME_FORMATTER = new DateTimeFormatterBuilder()
            .appendPattern("yyyy-MM-dd")
            .optionalStart().appendLiteral(' ').optionalEnd()
            .optionalStart().appendLiteral('T').optionalEnd()
            .appendPattern("HH:mm:ss")
            .optionalStart().appendFraction(ChronoField.NANO_OF_SECOND, 1, 9, true).optionalEnd()
            .toFormatter();

    private final ElasticsearchOperations elasticsearchOperations;
    private final UserMapper userMapper;
    private final VideoStatsMapper videoStatsMapper;
    private final ObjectMapper objectMapper;
    private final ElasticsearchIndexInitializer indexInitializer;

    public VideoIndexSync(
            ElasticsearchOperations elasticsearchOperations,
            UserMapper userMapper,
            VideoStatsMapper videoStatsMapper,
            ObjectMapper objectMapper) {
        this(elasticsearchOperations, userMapper, videoStatsMapper, objectMapper, (ElasticsearchIndexInitializer) null);
    }

    @Autowired
    public VideoIndexSync(
            ElasticsearchOperations elasticsearchOperations,
            UserMapper userMapper,
            VideoStatsMapper videoStatsMapper,
            ObjectMapper objectMapper,
            ObjectProvider<ElasticsearchIndexInitializer> indexInitializerProvider) {
        this(elasticsearchOperations, userMapper, videoStatsMapper, objectMapper,
                indexInitializerProvider == null ? null : indexInitializerProvider.getIfAvailable());
    }

    VideoIndexSync(
            ElasticsearchOperations elasticsearchOperations,
            UserMapper userMapper,
            VideoStatsMapper videoStatsMapper,
            ObjectMapper objectMapper,
            ElasticsearchIndexInitializer indexInitializer) {
        this.elasticsearchOperations = elasticsearchOperations;
        this.userMapper = userMapper;
        this.videoStatsMapper = videoStatsMapper;
        this.objectMapper = objectMapper;
        this.indexInitializer = indexInitializer;
    }

    /**
     * 处理 `video` 表的 INSERT / UPDATE / DELETE 事件（非发布状态或逻辑删除移出索引）
     */
    public void handleVideoChange(CanalRowChange change) {
        Long videoId = change.getLong("video_id");
        if (videoId == null) {
            return;
        }
        ElasticsearchSyncSupport.ensureInitializedIfNeeded(indexInitializer);
        boolean removed = change.eventType() == CanalEntry.EventType.DELETE
                || Integer.valueOf(1).equals(change.getInt("is_delete"))
                || !VideoStatus.isPublished(change.getInt("status"));
        if (removed) {
            ElasticsearchSyncSupport.deleteById(elasticsearchOperations, SearchIndexConstants.VIDEO_INDEX_ALIAS, videoId);
            log.debug("Deleted VideoDoc from ES videoId={}, event={}, status={}, isDelete={}",
                    videoId, change.eventType(), change.getInt("status"), change.getInt("is_delete"));
            return;
        }

        Long userId = change.getLong("user_id");
        User author = userId != null ? userMapper.selectById(userId) : null;
        String nickname = author != null && author.getNickname() != null ? author.getNickname() : "";

        VideoStats stats = videoStatsMapper.selectById(videoId);
        long viewCount = stats != null && stats.getViewCount() != null ? stats.getViewCount() : 0L;
        long bulletCount = stats != null && stats.getBulletCount() != null ? stats.getBulletCount() : 0L;

        VideoDoc doc = VideoDoc.builder()
                .id(videoId)
                .title(nonNull(change.getString("title")))
                .description(nonNull(change.getString("description")))
                .tags(parseTags(videoId, change.getString("tags")))
                .userId(userId)
                .nickname(nickname)
                .coverUrl(nonNull(change.getString("cover_url")))
                .duration(parseDouble(change.getString("duration")))
                .viewCount(viewCount)
                .bulletCount(bulletCount)
                .createTime(parseDateTime(change.getString("create_time")))
                .build();

        elasticsearchOperations.save(doc, IndexCoordinates.of(SearchIndexConstants.VIDEO_INDEX_ALIAS));
        log.debug("Saved VideoDoc to ES videoId={}, title={}", videoId, doc.getTitle());
    }

    /**
     * 仅当视频文档已在 ES 中存在时，局部更新播放量与弹幕数
     */
    public void updateStatsIfExists(long videoId, long viewCount, long bulletCount) {
        ElasticsearchSyncSupport.ensureInitializedIfNeeded(indexInitializer);
        boolean updated = ElasticsearchSyncSupport.partialUpdateIfExists(
                elasticsearchOperations,
                SearchIndexConstants.VIDEO_INDEX_ALIAS,
                videoId,
                Map.of("viewCount", viewCount, "bulletCount", bulletCount)
        );
        if (updated) {
            log.debug("Updated VideoDoc stats in ES videoId={}, viewCount={}, bulletCount={}",
                    videoId, viewCount, bulletCount);
        } else {
            log.debug("Skipped VideoDoc stats update because document missing videoId={}", videoId);
        }
    }

    private List<String> parseTags(Long videoId, String rawTags) {
        if (rawTags == null || rawTags.isBlank()) {
            return List.of();
        }
        try {
            List<String> parsed = objectMapper.readValue(rawTags, STRING_LIST_TYPE);
            return parsed != null ? parsed : List.of();
        } catch (Exception ex) {
            log.warn("Failed to parse tags JSON for videoId={}, raw={}", videoId, rawTags, ex);
            return List.of();
        }
    }

    private static double parseDouble(String raw) {
        if (raw == null || raw.isBlank()) {
            return 0.0;
        }
        return Double.parseDouble(raw.trim());
    }

    private static LocalDateTime parseDateTime(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        return LocalDateTime.parse(raw.trim(), BINLOG_DATE_TIME_FORMATTER);
    }

    private static String nonNull(String value) {
        return value == null ? "" : value;
    }
}
