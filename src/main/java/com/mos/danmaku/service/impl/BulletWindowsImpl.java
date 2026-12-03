package com.mos.danmaku.service.impl;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mos.common.BusinessException;
import com.mos.common.ErrorCode;
import com.mos.common.RedisConstants;
import com.mos.common.ThrowUtils;
import com.mos.danmaku.model.vo.BulletItemVO;
import com.mos.danmaku.model.vo.BulletWindowVO;
import com.mos.danmaku.service.BulletWindows;
import com.mos.video.model.enums.VideoStatus;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;

/**
 * 历史弹幕窗口读取实现：按 60 秒时间桶分页读取 MySQL，首屏走带 bullet_revision 校验的 Redis 缓存
 */
@Slf4j
@Service
public class BulletWindowsImpl implements BulletWindows {

    private static final String SQL_VIDEO_STATUS_AND_REVISION = """
            SELECT v.status, s.bullet_revision
            FROM video v
            INNER JOIN video_stats s ON v.video_id = s.video_id
            WHERE v.video_id = ? AND v.is_delete = 0 AND s.is_delete = 0
            """;

    private static final String SQL_VIDEO_REVISION = """
            SELECT bullet_revision
            FROM video_stats
            WHERE video_id = ? AND is_delete = 0
            """;

    private static final String SQL_FIRST_PAGE = """
            SELECT bullet_id, user_id, content, color, playback_time, like_count, create_time
            FROM bullet
            WHERE video_id = ? AND playback_time >= ? AND playback_time < ?
            ORDER BY playback_time ASC, bullet_id ASC
            LIMIT ?
            """;

    private static final String SQL_CURSOR_PAGE = """
            SELECT bullet_id, user_id, content, color, playback_time, like_count, create_time
            FROM bullet
            WHERE video_id = ?
              AND playback_time >= ?
              AND playback_time < ?
              AND (playback_time > ? OR (playback_time = ? AND bullet_id > ?))
            ORDER BY playback_time ASC, bullet_id ASC
            LIMIT ?
            """;

    private static final RowMapper<BulletItemVO> BULLET_ROW_MAPPER = (rs, rowNum) -> {
        Timestamp ts = rs.getTimestamp("create_time");
        LocalDateTime createTime = ts != null ? ts.toLocalDateTime() : null;
        return new BulletItemVO(
                rs.getLong("bullet_id"),
                rs.getLong("user_id"),
                rs.getString("content"),
                rs.getString("color"),
                rs.getDouble("playback_time"),
                rs.getLong("like_count"),
                createTime
        );
    };

    private final JdbcTemplate jdbcTemplate;
    private final StringRedisTemplate stringRedisTemplate;
    private final ObjectMapper objectMapper;

    public BulletWindowsImpl(
            JdbcTemplate jdbcTemplate,
            StringRedisTemplate stringRedisTemplate,
            ObjectMapper objectMapper
    ) {
        this.jdbcTemplate = jdbcTemplate;
        this.stringRedisTemplate = stringRedisTemplate;
        this.objectMapper = objectMapper;
    }

    @Override
    public BulletWindowVO getWindow(
            Long videoId,
            Integer bucket,
            Double afterTime,
            Long afterId,
            Integer limit
    ) {
        ThrowUtils.throwIf(videoId == null || videoId <= 0, ErrorCode.PARAMS_ERROR, "videoId 非法");

        int resolvedBucket = bucket == null ? 0 : bucket;
        ThrowUtils.throwIf(resolvedBucket < 0 || resolvedBucket > MAX_BUCKET,
                ErrorCode.PARAMS_ERROR, "bucket 非法");

        boolean hasCursorTime = afterTime != null;
        boolean hasCursorId = afterId != null;
        ThrowUtils.throwIf(hasCursorTime != hasCursorId,
                ErrorCode.PARAMS_ERROR, "afterTime 与 afterId 必须成对传入");
        if (hasCursorTime) {
            ThrowUtils.throwIf(!Double.isFinite(afterTime) || afterTime < 0,
                    ErrorCode.PARAMS_ERROR, "afterTime 非法");
            ThrowUtils.throwIf(afterId <= 0, ErrorCode.PARAMS_ERROR, "afterId 非法");
        }

        int pageSize = limit == null ? DEFAULT_PAGE_SIZE : limit;
        ThrowUtils.throwIf(pageSize < 1 || pageSize > MAX_PAGE_SIZE,
                ErrorCode.PARAMS_ERROR, "limit 必须在 1 到 " + MAX_PAGE_SIZE + " 之间");

        long currentRevision = requirePublishedVideoRevision(videoId);

        // 仅首屏默认分页读写版本化缓存；游标翻页或自定义小页直查数据库避免污染首屏缓存
        boolean cacheEligible = !hasCursorTime && pageSize == DEFAULT_PAGE_SIZE;
        String cacheKey = RedisConstants.bulletWindowKey(videoId, resolvedBucket);
        if (cacheEligible) {
            BulletWindowVO cached = tryReadCachedWindow(cacheKey, videoId, resolvedBucket, currentRevision);
            if (cached != null) {
                return cached;
            }
        }

        double startTime = (double) resolvedBucket * WINDOW_SECONDS;
        double endTime = (double) (resolvedBucket + 1) * WINDOW_SECONDS;
        List<BulletItemVO> rows = queryBullets(videoId, startTime, endTime, afterTime, afterId, pageSize + 1);

        boolean hasMore = rows.size() > pageSize;
        List<BulletItemVO> items = hasMore ? List.copyOf(rows.subList(0, pageSize)) : List.copyOf(rows);
        Double nextAfterTime = null;
        Long nextAfterId = null;
        if (hasMore && !items.isEmpty()) {
            BulletItemVO last = items.get(items.size() - 1);
            nextAfterTime = last.playbackTime();
            nextAfterId = last.bulletId();
        }

        BulletWindowVO result = new BulletWindowVO(
                videoId,
                resolvedBucket,
                startTime,
                endTime,
                currentRevision,
                items,
                hasMore,
                nextAfterTime,
                nextAfterId
        );

        if (cacheEligible) {
            tryCacheFirstPageWindow(cacheKey, videoId, currentRevision, result);
        }
        return result;
    }

    private long requirePublishedVideoRevision(Long videoId) {
        List<VideoRevisionRow> rows = jdbcTemplate.query(
                SQL_VIDEO_STATUS_AND_REVISION,
                (rs, rowNum) -> new VideoRevisionRow(rs.getInt("status"), rs.getLong("bullet_revision")),
                videoId
        );
        if (rows.isEmpty()) {
            throw new BusinessException(ErrorCode.NOT_FOUND_ERROR, "视频不存在或未发布");
        }
        VideoRevisionRow row = rows.get(0);
        if (!VideoStatus.isPublished(row.status())) {
            throw new BusinessException(ErrorCode.NOT_FOUND_ERROR, "视频不存在或未发布");
        }
        return row.bulletRevision();
    }

    private BulletWindowVO tryReadCachedWindow(
            String cacheKey,
            Long videoId,
            int bucket,
            long currentRevision
    ) {
        try {
            String raw = stringRedisTemplate.opsForValue().get(cacheKey);
            if (raw == null || raw.isBlank()) {
                return null;
            }
            BulletWindowVO cached = objectMapper.readValue(raw, BulletWindowVO.class);
            if (cached == null || cached.items() == null) {
                return null;
            }
            if (!Objects.equals(cached.videoId(), videoId) || cached.bucket() != bucket) {
                return null;
            }
            if (cached.version() != currentRevision) {
                return null;
            }
            return cached;
        } catch (RuntimeException | JsonProcessingException ex) {
            log.warn("Failed to read bullet window cache key={}, falling back to MySQL", cacheKey, ex);
            return null;
        }
    }

    private List<BulletItemVO> queryBullets(
            Long videoId,
            double startTime,
            double endTime,
            Double afterTime,
            Long afterId,
            int fetchLimit
    ) {
        if (afterTime == null) {
            return jdbcTemplate.query(
                    SQL_FIRST_PAGE,
                    BULLET_ROW_MAPPER,
                    videoId,
                    startTime,
                    endTime,
                    fetchLimit
            );
        }
        return jdbcTemplate.query(
                SQL_CURSOR_PAGE,
                BULLET_ROW_MAPPER,
                videoId,
                startTime,
                endTime,
                afterTime,
                afterTime,
                afterId,
                fetchLimit
        );
    }

    private void tryCacheFirstPageWindow(
            String cacheKey,
            Long videoId,
            long expectedRevision,
            BulletWindowVO result
    ) {
        // 回填前复查版本号，避免查询期间新弹幕入库导致把旧快照写入 Redis
        Long recheckedRevision = readCurrentRevision(videoId);
        if (recheckedRevision == null || recheckedRevision != expectedRevision) {
            log.debug("Skipped caching stale bullet window key={}, expectedRev={}, actualRev={}",
                    cacheKey, expectedRevision, recheckedRevision);
            return;
        }
        try {
            String json = objectMapper.writeValueAsString(result);
            stringRedisTemplate.opsForValue().set(cacheKey, json, RedisConstants.BULLET_WINDOW_CACHE_TTL);
        } catch (RuntimeException | JsonProcessingException ex) {
            log.warn("Failed to write bullet window cache key={}, serving DB result directly", cacheKey, ex);
        }
    }

    private Long readCurrentRevision(Long videoId) {
        List<Long> revisions = jdbcTemplate.query(
                SQL_VIDEO_REVISION,
                (rs, rowNum) -> rs.getLong("bullet_revision"),
                videoId
        );
        return revisions.isEmpty() ? null : revisions.get(0);
    }

    private record VideoRevisionRow(int status, long bulletRevision) {
    }
}
