package com.mos.search.sync;

import com.alibaba.otter.canal.protocol.CanalEntry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Canal Binlog 变更分发器：按表分发并在批次内对频繁统计更新做合并，遇到实体表或非 UPDATE 事件触发顺序屏障
 */
@Slf4j
@Component
@ConditionalOnProperty(prefix = "mos.elasticsearch", name = "enabled", havingValue = "true", matchIfMissing = true)
public class CanalDataSyncDispatcher implements CanalBatchHandler {

    private final UserIndexSync userIndexSync;
    private final VideoIndexSync videoIndexSync;
    private final VideoCacheSync videoCacheSync;

    public CanalDataSyncDispatcher(
            UserIndexSync userIndexSync,
            VideoIndexSync videoIndexSync,
            VideoCacheSync videoCacheSync) {
        this.userIndexSync = userIndexSync;
        this.videoIndexSync = videoIndexSync;
        this.videoCacheSync = videoCacheSync;
    }

    @Override
    public void handleBatch(long batchId, List<CanalRowChange> changes) {
        if (changes == null || changes.isEmpty()) {
            return;
        }
        Map<Long, VideoStatsSnapshot> pendingVideoStats = new LinkedHashMap<>();
        Map<Long, UserStatsSnapshot> pendingUserStats = new LinkedHashMap<>();

        for (CanalRowChange change : changes) {
            if (change == null || change.table() == null) {
                continue;
            }
            String table = change.table().toLowerCase(Locale.ROOT);
            switch (table) {
                case "video_stats" -> handleVideoStatsRow(change, pendingVideoStats);
                case "video" -> {
                    flushVideoStats(pendingVideoStats);
                    videoIndexSync.handleVideoChange(change);
                    videoCacheSync.handleVideoChange(change);
                }
                case "user_stats" -> handleUserStatsRow(change, pendingUserStats);
                case "user" -> {
                    flushUserStats(pendingUserStats);
                    userIndexSync.handleUserChange(change);
                }
                default -> log.debug("Ignored unindexed table change: batchId={}, table={}.{}, event={}",
                        batchId, change.schema(), change.table(), change.eventType());
            }
        }

        flushVideoStats(pendingVideoStats);
        flushUserStats(pendingUserStats);
    }

    private void handleVideoStatsRow(CanalRowChange change, Map<Long, VideoStatsSnapshot> pendingVideoStats) {
        if (change.eventType() == CanalEntry.EventType.UPDATE
                && !Integer.valueOf(1).equals(change.getInt("is_delete"))) {
            Long videoId = change.getLong("video_id");
            if (videoId != null) {
                pendingVideoStats.put(videoId, new VideoStatsSnapshot(
                        longOrZero(change, "view_count"),
                        longOrZero(change, "like_count"),
                        longOrZero(change, "coin_count"),
                        longOrZero(change, "favorite_count"),
                        longOrZero(change, "comment_count"),
                        longOrZero(change, "bullet_count")
                ));
            }
            return;
        }
        flushVideoStats(pendingVideoStats);
    }

    private void handleUserStatsRow(CanalRowChange change, Map<Long, UserStatsSnapshot> pendingUserStats) {
        if (change.eventType() == CanalEntry.EventType.UPDATE
                && !Integer.valueOf(1).equals(change.getInt("is_delete"))) {
            Long userId = change.getLong("user_id");
            if (userId != null) {
                pendingUserStats.put(userId, new UserStatsSnapshot(
                        longOrZero(change, "followers"),
                        longOrZero(change, "video_count")
                ));
            }
            return;
        }
        flushUserStats(pendingUserStats);
    }

    private void flushVideoStats(Map<Long, VideoStatsSnapshot> pendingVideoStats) {
        if (pendingVideoStats.isEmpty()) {
            return;
        }
        for (Map.Entry<Long, VideoStatsSnapshot> entry : pendingVideoStats.entrySet()) {
            long videoId = entry.getKey();
            VideoStatsSnapshot snapshot = entry.getValue();
            videoIndexSync.updateStatsIfExists(videoId, snapshot.viewCount(), snapshot.bulletCount());
            videoCacheSync.updateStatsIfCacheExists(
                    videoId,
                    snapshot.viewCount(),
                    snapshot.likeCount(),
                    snapshot.coinCount(),
                    snapshot.favoriteCount(),
                    snapshot.commentCount(),
                    snapshot.bulletCount()
            );
        }
        pendingVideoStats.clear();
    }

    private void flushUserStats(Map<Long, UserStatsSnapshot> pendingUserStats) {
        if (pendingUserStats.isEmpty()) {
            return;
        }
        for (Map.Entry<Long, UserStatsSnapshot> entry : pendingUserStats.entrySet()) {
            UserStatsSnapshot snapshot = entry.getValue();
            userIndexSync.updateStatsIfExists(entry.getKey(), snapshot.followers(), snapshot.videoCount());
        }
        pendingUserStats.clear();
    }

    private static long longOrZero(CanalRowChange change, String column) {
        Long value = change.getLong(column);
        return value != null ? value : 0L;
    }

    private record VideoStatsSnapshot(
            long viewCount,
            long likeCount,
            long coinCount,
            long favoriteCount,
            long commentCount,
            long bulletCount) {
    }

    private record UserStatsSnapshot(long followers, long videoCount) {
    }
}
