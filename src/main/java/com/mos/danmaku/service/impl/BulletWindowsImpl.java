package com.mos.danmaku.service.impl;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mos.common.BusinessException;
import com.mos.common.ErrorCode;
import com.mos.common.RedisConstants;
import com.mos.common.ThrowUtils;
import com.mos.danmaku.model.entity.Bullet;
import com.mos.danmaku.model.vo.BulletItemVO;
import com.mos.danmaku.model.vo.BulletWindowVO;
import com.mos.danmaku.repository.BulletMapper;
import com.mos.danmaku.repository.BulletMapper.VideoRevisionRow;
import com.mos.danmaku.service.BulletWindows;
import com.mos.video.model.enums.VideoStatus;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Objects;

/**
 * 历史弹幕窗口读取实现：按 60 秒时间桶分页读取 MySQL，首屏走带 bullet_revision 校验的 Redis 缓存
 */
@Slf4j
@Service
public class BulletWindowsImpl implements BulletWindows {

    private final BulletMapper bulletMapper;
    private final StringRedisTemplate stringRedisTemplate;
    private final ObjectMapper objectMapper;

    public BulletWindowsImpl(
            BulletMapper bulletMapper,
            StringRedisTemplate stringRedisTemplate,
            ObjectMapper objectMapper
    ) {
        this.bulletMapper = bulletMapper;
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

        double startTime = (double) resolvedBucket * WINDOW_SECONDS;
        double endTime = (double) (resolvedBucket + 1) * WINDOW_SECONDS;

        boolean hasCursorTime = afterTime != null;
        boolean hasCursorId = afterId != null;
        ThrowUtils.throwIf(hasCursorTime != hasCursorId,
                ErrorCode.PARAMS_ERROR, "afterTime 与 afterId 必须成对传入");
        if (hasCursorTime) {
            ThrowUtils.throwIf(!Double.isFinite(afterTime) || afterTime < startTime || afterTime >= endTime,
                    ErrorCode.PARAMS_ERROR, "afterTime 必须落在当前分段 [" + startTime + ", " + endTime + ") 内");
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
        VideoRevisionRow row = bulletMapper.selectVideoStatusAndRevision(videoId);
        if (row == null || !VideoStatus.isPublished(row.getStatus())) {
            throw new BusinessException(ErrorCode.NOT_FOUND_ERROR, "视频不存在或未发布");
        }
        return row.getBulletRevision() != null ? row.getBulletRevision() : 0L;
    }

    /**
     * 尝试读取首屏缓存，若缓存不存在、版本不匹配或反序列化失败则返回 null
     */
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
        List<Bullet> bullets = afterTime == null
                ? bulletMapper.selectWindowFirstPage(videoId, startTime, endTime, fetchLimit)
                : bulletMapper.selectWindowCursorPage(videoId, startTime, endTime, afterTime, afterId, fetchLimit);
        return bullets.stream().map(BulletWindowsImpl::toItemVO).toList();
    }

    private static BulletItemVO toItemVO(Bullet bullet) {
        return new BulletItemVO(
                bullet.getBulletId(),
                bullet.getUserId(),
                bullet.getContent(),
                bullet.getColor(),
                bullet.getPlaybackTime() != null ? bullet.getPlaybackTime() : 0.0,
                bullet.getLikeCount() != null ? bullet.getLikeCount() : 0L,
                bullet.getCreateTime()
        );
    }

    private void tryCacheFirstPageWindow(
            String cacheKey,
            Long videoId,
            long expectedRevision,
            BulletWindowVO result
    ) {
        // 回填前复查版本号，避免查询期间新弹幕入库导致把旧快照写入 Redis
        Long recheckedRevision = bulletMapper.selectBulletRevision(videoId);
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
}
