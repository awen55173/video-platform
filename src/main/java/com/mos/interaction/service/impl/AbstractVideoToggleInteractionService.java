package com.mos.interaction.service.impl;

import com.mos.common.BusinessException;
import com.mos.common.ErrorCode;
import com.mos.common.ThrowUtils;
import com.mos.infra.IdGenerator;
import com.mos.infra.RateLimiter;
import com.mos.interaction.model.dto.CancelVideoActionRequest;
import com.mos.interaction.model.dto.VideoActionRequest;
import com.mos.security.CurrentUser;
import com.mos.video.service.VideoLookup;
import org.springframework.dao.DuplicateKeyException;

import java.time.Duration;
import java.util.Objects;

/**
 * 幂等切换型视频互动公共模板（抽取点赞与收藏共用的限流、发布态校验、唯一索引冲突映射、归属校验与原子计数守卫）
 */
abstract class AbstractVideoToggleInteractionService<T> {

    private final VideoLookup videoLookup;
    private final IdGenerator idGenerator;
    private final RateLimiter rateLimiter;
    private final String rateLimitKeyPrefix;
    private final Duration rateLimitWindow;
    private final Duration rateLimitTtl;
    private final long rateLimitMaxRequests;
    private final String actionLabel;

    protected AbstractVideoToggleInteractionService(
            VideoLookup videoLookup,
            IdGenerator idGenerator,
            RateLimiter rateLimiter,
            String rateLimitKeyPrefix,
            Duration rateLimitWindow,
            Duration rateLimitTtl,
            long rateLimitMaxRequests,
            String actionLabel) {
        this.videoLookup = videoLookup;
        this.idGenerator = idGenerator;
        this.rateLimiter = rateLimiter;
        this.rateLimitKeyPrefix = rateLimitKeyPrefix;
        this.rateLimitWindow = rateLimitWindow;
        this.rateLimitTtl = rateLimitTtl;
        this.rateLimitMaxRequests = rateLimitMaxRequests;
        this.actionLabel = actionLabel;
    }

    protected Long doAdd(VideoActionRequest request) {
        ThrowUtils.throwIf(request == null || request.getVideoId() == null || request.getVideoId() <= 0,
                ErrorCode.PARAMS_ERROR, "视频ID不合法");
        long userId = CurrentUser.requireMatchingUser(request.getUserId());
        long videoId = request.getVideoId();

        checkRateLimit(userId, videoId);
        videoLookup.requirePublished(videoId);

        long recordId = idGenerator.nextId();
        T record = buildRecord(recordId, userId, videoId);

        try {
            int inserted = insertRecord(record);
            ThrowUtils.throwIf(inserted != 1, ErrorCode.SYSTEM_ERROR, "保存" + actionLabel + "记录失败");
        } catch (DuplicateKeyException ex) {
            throw new BusinessException(ErrorCode.CONFLICT_ERROR, "已" + actionLabel + "该视频");
        }

        int updated = incrementStats(videoId);
        ThrowUtils.throwIf(updated != 1, ErrorCode.SYSTEM_ERROR, "更新视频" + actionLabel + "统计失败");
        return recordId;
    }

    protected boolean doCancel(CancelVideoActionRequest request) {
        long userId = CurrentUser.requireUserId();
        ThrowUtils.throwIf(request == null
                        || request.getId() == null || request.getId() <= 0
                        || request.getVideoId() == null || request.getVideoId() <= 0,
                ErrorCode.PARAMS_ERROR, "取消" + actionLabel + "参数不合法");

        long recordId = request.getId();
        long videoId = request.getVideoId();
        checkRateLimit(userId, videoId);

        T existing = findById(recordId);
        ThrowUtils.throwIf(existing == null, ErrorCode.NOT_FOUND_ERROR, actionLabel + "记录不存在");
        ThrowUtils.throwIf(!Objects.equals(extractUserId(existing), userId),
                ErrorCode.NO_AUTH_ERROR, "无权取消他人" + actionLabel);
        ThrowUtils.throwIf(!Objects.equals(extractVideoId(existing), videoId),
                ErrorCode.PARAMS_ERROR, actionLabel + "记录与视频不匹配");

        int deleted = deleteRecord(recordId, userId, videoId);
        ThrowUtils.throwIf(deleted != 1, ErrorCode.NOT_FOUND_ERROR, actionLabel + "记录不存在或已取消");

        int updated = decrementStats(videoId);
        ThrowUtils.throwIf(updated != 1, ErrorCode.SYSTEM_ERROR, "更新视频" + actionLabel + "统计失败");
        return true;
    }

    private void checkRateLimit(long userId, long videoId) {
        rateLimiter.checkWindowLimit(
                rateLimitKeyPrefix + userId + ":" + videoId,
                rateLimitWindow,
                rateLimitTtl,
                rateLimitMaxRequests,
                "操作过于频繁，请稍后再试"
        );
    }

    protected abstract T buildRecord(long id, long userId, long videoId);

    protected abstract int insertRecord(T record);

    protected abstract int incrementStats(long videoId);

    protected abstract T findById(long id);

    protected abstract Long extractUserId(T record);

    protected abstract Long extractVideoId(T record);

    protected abstract int deleteRecord(long id, long userId, long videoId);

    protected abstract int decrementStats(long videoId);
}
