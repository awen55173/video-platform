package com.mos.creator.service.impl;

import com.mos.common.BusinessException;
import com.mos.common.ErrorCode;
import com.mos.common.RedisConstants;
import com.mos.common.ThrowUtils;
import com.mos.creator.model.dto.CreatorVideoEditRequest;
import com.mos.creator.model.dto.CreatorVideoStatusRequest;
import com.mos.creator.model.vo.CreatorPageVO;
import com.mos.creator.model.vo.CreatorVideoItemVO;
import com.mos.creator.service.CreatorWorkspaceService;
import com.mos.security.CurrentUser;
import com.mos.user.repository.UserStatsMapper;
import com.mos.video.model.entity.Video;
import com.mos.video.model.entity.VideoStats;
import com.mos.video.model.enums.VideoStatus;
import com.mos.video.repository.VideoMapper;
import com.mos.video.repository.VideoStatsMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 创作者工作台服务实现
 */
@Slf4j
@Service
public class CreatorWorkspaceServiceImpl implements CreatorWorkspaceService {

    public static final int DEFAULT_PAGE_SIZE = 20;
    public static final int MAX_PAGE_SIZE = 20;
    public static final int MAX_PAGE = 500;
    public static final int MAX_TITLE_LENGTH = 255;
    public static final int MAX_DESCRIPTION_LENGTH = 4096;

    private final VideoMapper videoMapper;
    private final VideoStatsMapper videoStatsMapper;
    private final UserStatsMapper userStatsMapper;
    private final StringRedisTemplate stringRedisTemplate;

    @Autowired
    public CreatorWorkspaceServiceImpl(
            VideoMapper videoMapper,
            VideoStatsMapper videoStatsMapper,
            UserStatsMapper userStatsMapper,
            ObjectProvider<StringRedisTemplate> stringRedisTemplateProvider) {
        this(videoMapper, videoStatsMapper, userStatsMapper,
                stringRedisTemplateProvider == null ? null : stringRedisTemplateProvider.getIfAvailable());
    }

    public CreatorWorkspaceServiceImpl(
            VideoMapper videoMapper,
            VideoStatsMapper videoStatsMapper,
            UserStatsMapper userStatsMapper,
            StringRedisTemplate stringRedisTemplate) {
        this.videoMapper = videoMapper;
        this.videoStatsMapper = videoStatsMapper;
        this.userStatsMapper = userStatsMapper;
        this.stringRedisTemplate = stringRedisTemplate;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Video owned(long actorUserId, long videoId) {
        ThrowUtils.throwIf(actorUserId <= 0 || videoId <= 0, ErrorCode.PARAMS_ERROR, "参数非法");
        Video video = videoMapper.selectOwnedForUpdate(videoId, actorUserId);
        // 刻意不区分“不存在”和“不是你的”，防止探测他人稿件 ID
        if (video == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND_ERROR, "视频不存在");
        }
        return video;
    }

    @Override
    public CreatorPageVO<CreatorVideoItemVO> listVideos(int page, int pageSize) {
        long actorUserId = CurrentUser.requireUserId();
        ThrowUtils.throwIf(page < 1 || page > MAX_PAGE, ErrorCode.PARAMS_ERROR,
                "页码必须在 1 到 " + MAX_PAGE + " 之间");
        ThrowUtils.throwIf(pageSize < 1 || pageSize > MAX_PAGE_SIZE, ErrorCode.PARAMS_ERROR,
                "每页数量必须在 1 到 " + MAX_PAGE_SIZE + " 之间");

        int offset = (page - 1) * pageSize;
        List<Video> rows = videoMapper.selectCreatorVideosPage(actorUserId, offset, pageSize + 1);
        boolean hasMore = rows.size() > pageSize;
        List<Video> pageRows = hasMore ? rows.subList(0, pageSize) : rows;
        if (pageRows.isEmpty()) {
            return CreatorPageVO.<CreatorVideoItemVO>builder()
                    .page(page)
                    .pageSize(pageSize)
                    .hasMore(false)
                    .items(List.of())
                    .build();
        }

        List<Long> videoIds = pageRows.stream().map(Video::getVideoId).toList();
        Map<Long, VideoStats> statsMap = videoStatsMapper.selectBatchIds(videoIds).stream()
                .collect(Collectors.toMap(VideoStats::getVideoId, Function.identity(), (a, b) -> a));

        List<CreatorVideoItemVO> items = pageRows.stream()
                .map(video -> CreatorVideoItemVO.from(video, statsMap.get(video.getVideoId())))
                .toList();

        return CreatorPageVO.<CreatorVideoItemVO>builder()
                .page(page)
                .pageSize(pageSize)
                .hasMore(hasMore)
                .items(items)
                .build();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public CreatorVideoItemVO editVideo(long videoId, CreatorVideoEditRequest req) {
        long actorUserId = CurrentUser.requireUserId();
        ThrowUtils.throwIf(videoId <= 0 || req == null, ErrorCode.PARAMS_ERROR, "参数非法");
        ThrowUtils.throwIf(req.getExpectedTitle() == null || req.getExpectedDescription() == null,
                ErrorCode.PARAMS_ERROR, "请携带当前稿件标题和简介后重试");

        String newTitle = req.getTitle() == null ? "" : req.getTitle().trim();
        ThrowUtils.throwIf(newTitle.isEmpty(), ErrorCode.PARAMS_ERROR, "视频标题不能为空");
        ThrowUtils.throwIf(newTitle.length() > MAX_TITLE_LENGTH, ErrorCode.PARAMS_ERROR,
                "视频标题不能超过 " + MAX_TITLE_LENGTH + " 个字符");

        String newDescription = req.getDescription() == null ? "" : req.getDescription().trim();
        ThrowUtils.throwIf(newDescription.length() > MAX_DESCRIPTION_LENGTH, ErrorCode.PARAMS_ERROR,
                "视频简介不能超过 " + MAX_DESCRIPTION_LENGTH + " 个字符");

        Video video = owned(actorUserId, videoId);
        String currentTitle = nonNull(video.getTitle());
        String currentDescription = nonNull(video.getDescription());
        if (!currentTitle.equals(req.getExpectedTitle())
                || !currentDescription.equals(req.getExpectedDescription())) {
            throw new BusinessException(ErrorCode.CONFLICT_ERROR, "稿件已更新，请刷新后编辑");
        }

        boolean changed = !currentTitle.equals(newTitle) || !currentDescription.equals(newDescription);
        if (changed) {
            int currentStatus = video.getStatus() == null
                    ? VideoStatus.PENDING_REVIEW.getCode()
                    : video.getStatus();
            // 已发布稿件编辑内容后需回退待审核，防止绕过审核篡改线上内容
            int nextStatus = VideoStatus.isPublished(currentStatus)
                    ? VideoStatus.PENDING_REVIEW.getCode()
                    : currentStatus;
            int updated = videoMapper.updateCreatorVideoContent(
                    videoId, actorUserId, newTitle, newDescription, nextStatus);
            ThrowUtils.throwIf(updated != 1, ErrorCode.OPERATION_ERROR, "更新稿件失败");
            video.setTitle(newTitle);
            video.setDescription(newDescription);
            video.setStatus(nextStatus);
            evictVideoDetailCacheAfterCommit(videoId);
        }

        VideoStats stats = videoStatsMapper.selectById(videoId);
        return CreatorVideoItemVO.from(video, stats);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public CreatorVideoItemVO updateVideoStatus(long videoId, CreatorVideoStatusRequest req) {
        long actorUserId = CurrentUser.requireUserId();
        ThrowUtils.throwIf(videoId <= 0 || req == null
                        || req.getTargetStatus() == null || req.getExpectedStatus() == null,
                ErrorCode.PARAMS_ERROR, "参数非法");
        int targetStatus = req.getTargetStatus();
        int expectedStatus = req.getExpectedStatus();
        ThrowUtils.throwIf(!isValidStatusCode(targetStatus) || !isValidStatusCode(expectedStatus),
                ErrorCode.PARAMS_ERROR, "非法的视频状态码");

        Video video = owned(actorUserId, videoId);
        if (!Objects.equals(video.getStatus(), expectedStatus)) {
            throw new BusinessException(ErrorCode.CONFLICT_ERROR, "稿件状态已变更，请刷新后重试");
        }
        if (!isAllowedCreatorTransition(expectedStatus, targetStatus)) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "不允许从当前状态变更为目标状态");
        }

        int updated = videoMapper.updateCreatorVideoStatus(videoId, actorUserId, targetStatus);
        ThrowUtils.throwIf(updated != 1, ErrorCode.OPERATION_ERROR, "更新稿件状态失败");
        video.setStatus(targetStatus);
        evictVideoDetailCacheAfterCommit(videoId);

        VideoStats stats = videoStatsMapper.selectById(videoId);
        return CreatorVideoItemVO.from(video, stats);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteVideo(long videoId) {
        long actorUserId = CurrentUser.requireUserId();
        ThrowUtils.throwIf(videoId <= 0, ErrorCode.PARAMS_ERROR, "参数非法");

        owned(actorUserId, videoId);
        int deleted = videoMapper.softDeleteCreatorVideo(videoId, actorUserId);
        ThrowUtils.throwIf(deleted != 1, ErrorCode.OPERATION_ERROR, "删除稿件失败");

        int decremented = userStatsMapper.decrementVideoCount(actorUserId);
        ThrowUtils.throwIf(decremented != 1, ErrorCode.OPERATION_ERROR, "更新作品计数失败");

        evictVideoDetailCacheAfterCommit(videoId);
    }

    private void evictVideoDetailCacheAfterCommit(long videoId) {
        if (stringRedisTemplate == null) {
            return;
        }
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    safeEvictVideoDetailCache(videoId);
                }
            });
            return;
        }
        safeEvictVideoDetailCache(videoId);
    }

    private void safeEvictVideoDetailCache(long videoId) {
        String cacheKey = RedisConstants.videoDetailKey(videoId);
        try {
            stringRedisTemplate.delete(cacheKey);
        } catch (RuntimeException ex) {
            log.warn("Failed to evict video detail cache key={} after creator mutation", cacheKey, ex);
        }
    }

    private static boolean isValidStatusCode(int status) {
        for (VideoStatus value : VideoStatus.values()) {
            if (value.getCode() == status) {
                return true;
            }
        }
        return false;
    }

    private static boolean isAllowedCreatorTransition(int currentStatus, int targetStatus) {
        // 创作者端仅允许：已发布 -> 已下架、已下架 -> 待审核
        return (currentStatus == VideoStatus.PUBLISHED.getCode() && targetStatus == VideoStatus.OFFLINE.getCode())
                || (currentStatus == VideoStatus.OFFLINE.getCode()
                && targetStatus == VideoStatus.PENDING_REVIEW.getCode());
    }

    private static String nonNull(String value) {
        return value == null ? "" : value;
    }
}
