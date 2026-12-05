package com.mos.video.service.impl;

import com.mos.common.ErrorCode;
import com.mos.common.ThrowUtils;
import com.mos.security.CurrentUser;
import com.mos.user.model.entity.User;
import com.mos.user.repository.UserMapper;
import com.mos.video.model.dto.WatchHistoryReportRequest;
import com.mos.video.model.entity.Video;
import com.mos.video.model.entity.VideoStats;
import com.mos.video.model.enums.VideoStatus;
import com.mos.video.model.vo.WatchHistoryItemVO;
import com.mos.video.model.vo.WatchHistoryPageVO;
import com.mos.video.repository.UserVideoHistoryMapper;
import com.mos.video.repository.UserVideoHistoryMapper.WatchHistoryRow;
import com.mos.video.repository.VideoStatsMapper;
import com.mos.video.service.VideoLookup;
import com.mos.video.service.WatchHistoryService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 用户观看历史服务实现（个人隐私严格隔离，基于主键 UPSERT 原地更新进度）
 */
@Service
public class WatchHistoryServiceImpl implements WatchHistoryService {

    public static final int MAX_PAGE = 500;
    public static final int MAX_PAGE_SIZE = 20;
    private static final double DURATION_TOLERANCE_SECONDS = 1.0;

    private final UserVideoHistoryMapper historyMapper;
    private final VideoLookup videoLookup;
    private final UserMapper userMapper;
    private final VideoStatsMapper videoStatsMapper;
    private final Clock clock;

    public WatchHistoryServiceImpl(
            UserVideoHistoryMapper historyMapper,
            VideoLookup videoLookup,
            UserMapper userMapper,
            VideoStatsMapper videoStatsMapper,
            Clock clock) {
        this.historyMapper = historyMapper;
        this.videoLookup = videoLookup;
        this.userMapper = userMapper;
        this.videoStatsMapper = videoStatsMapper;
        this.clock = clock;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void reportProgress(WatchHistoryReportRequest req) {
        long userId = CurrentUser.requireUserId();
        ThrowUtils.throwIf(req == null || req.getVideoId() == null || req.getVideoId() <= 0,
                ErrorCode.PARAMS_ERROR, "视频ID非法");
        Double rawPosition = req.getPositionSeconds();
        ThrowUtils.throwIf(rawPosition == null || !Double.isFinite(rawPosition) || rawPosition < 0.0,
                ErrorCode.PARAMS_ERROR, "播放进度必须为非负有限数字");

        long videoId = req.getVideoId();
        Video video = videoLookup.requirePublished(videoId);
        double clampedPosition = rawPosition == 0.0 ? 0.0 : rawPosition;
        Double duration = video.getDuration();
        if (duration != null && duration > 0.0) {
            ThrowUtils.throwIf(clampedPosition > duration + DURATION_TOLERANCE_SECONDS,
                    ErrorCode.PARAMS_ERROR, "播放进度超出视频时长");
            clampedPosition = Math.min(clampedPosition, duration);
        }

        LocalDateTime nowUtc = LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
        historyMapper.upsertHistory(userId, videoId, clampedPosition, nowUtc);
    }

    @Override
    public WatchHistoryPageVO listHistory(int page, int pageSize) {
        long userId = CurrentUser.requireUserId();
        ThrowUtils.throwIf(page < 1 || page > MAX_PAGE, ErrorCode.PARAMS_ERROR,
                "页码必须在 1 到 " + MAX_PAGE + " 之间");
        ThrowUtils.throwIf(pageSize < 1 || pageSize > MAX_PAGE_SIZE, ErrorCode.PARAMS_ERROR,
                "每页数量必须在 1 到 " + MAX_PAGE_SIZE + " 之间");

        int offset = (page - 1) * pageSize;
        List<WatchHistoryRow> rows = historyMapper.selectPublishedHistoryPage(
                userId, VideoStatus.PUBLISHED.getCode(), offset, pageSize + 1);
        boolean hasMore = rows.size() > pageSize;
        List<WatchHistoryRow> pageRows = hasMore ? rows.subList(0, pageSize) : rows;
        if (pageRows.isEmpty()) {
            return WatchHistoryPageVO.builder()
                    .page(page)
                    .pageSize(pageSize)
                    .hasMore(false)
                    .items(List.of())
                    .build();
        }

        Set<Long> authorIds = new LinkedHashSet<>();
        List<Long> videoIds = pageRows.stream()
                .peek(row -> {
                    if (row.getAuthorUserId() != null && row.getAuthorUserId() > 0) {
                        authorIds.add(row.getAuthorUserId());
                    }
                })
                .map(WatchHistoryRow::getVideoId)
                .toList();

        Map<Long, User> authorMap = authorIds.isEmpty()
                ? Collections.emptyMap()
                : userMapper.selectByIds(authorIds).stream()
                        .collect(Collectors.toMap(User::getUserId, Function.identity(), (a, b) -> a));
        Map<Long, VideoStats> statsMap = videoStatsMapper.selectBatchIds(videoIds).stream()
                .collect(Collectors.toMap(VideoStats::getVideoId, Function.identity(), (a, b) -> a));

        List<WatchHistoryItemVO> items = pageRows.stream()
                .map(row -> {
                    User author = authorMap.get(row.getAuthorUserId());
                    VideoStats stats = statsMap.get(row.getVideoId());
                    return WatchHistoryItemVO.builder()
                            .videoId(row.getVideoId())
                            .userId(row.getAuthorUserId())
                            .authorNickname(author != null ? author.getNickname() : "")
                            .authorAvatar(author != null ? author.getAvatar() : "")
                            .categoryId(row.getCategoryId())
                            .title(row.getTitle())
                            .coverUrl(row.getCoverUrl())
                            .duration(row.getDuration() != null ? row.getDuration() : 0.0)
                            .positionSeconds(row.getPositionSeconds() != null ? row.getPositionSeconds() : 0.0)
                            .viewCount(stats != null && stats.getViewCount() != null ? stats.getViewCount() : 0L)
                            .watchedAt(row.getWatchedAt())
                            .build();
                })
                .toList();

        return WatchHistoryPageVO.builder()
                .page(page)
                .pageSize(pageSize)
                .hasMore(hasMore)
                .items(items)
                .build();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteHistoryItem(long videoId) {
        long userId = CurrentUser.requireUserId();
        ThrowUtils.throwIf(videoId <= 0, ErrorCode.PARAMS_ERROR, "视频ID非法");
        historyMapper.deleteByUserAndVideo(userId, videoId);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void clearHistory() {
        long userId = CurrentUser.requireUserId();
        historyMapper.deleteAllByUser(userId);
    }
}
