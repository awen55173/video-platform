package com.mos.creator.service.impl;

import com.mos.comment.model.entity.Comment;
import com.mos.comment.repository.CommentMapper;
import com.mos.comment.repository.CommentMapper.CreatorCommentRow;
import com.mos.common.BusinessException;
import com.mos.common.ErrorCode;
import com.mos.common.ThrowUtils;
import com.mos.creator.model.enums.CreatorFeedbackSource;
import com.mos.creator.model.vo.CreatorFeedbackItemVO;
import com.mos.creator.model.vo.CreatorPageVO;
import com.mos.creator.service.CreatorFeedbackService;
import com.mos.danmaku.model.entity.Bullet;
import com.mos.danmaku.repository.BulletMapper;
import com.mos.danmaku.repository.BulletMapper.CreatorBulletRow;
import com.mos.danmaku.service.BulletPayloadHasher;
import com.mos.security.CurrentUser;
import com.mos.user.model.entity.User;
import com.mos.user.repository.UserMapper;
import com.mos.video.model.entity.Video;
import com.mos.video.repository.VideoMapper;
import com.mos.video.repository.VideoStatsMapper;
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
 * 创作者工作台评论/弹幕反馈管理服务实现
 */
@Service
public class CreatorFeedbackServiceImpl implements CreatorFeedbackService {

    public static final int MAX_PAGE = CreatorWorkspaceServiceImpl.MAX_PAGE;
    public static final int MAX_PAGE_SIZE = CreatorWorkspaceServiceImpl.MAX_PAGE_SIZE;

    private final CommentMapper commentMapper;
    private final BulletMapper bulletMapper;
    private final VideoMapper videoMapper;
    private final VideoStatsMapper videoStatsMapper;
    private final UserMapper userMapper;
    private final Clock clock;

    public CreatorFeedbackServiceImpl(
            CommentMapper commentMapper,
            BulletMapper bulletMapper,
            VideoMapper videoMapper,
            VideoStatsMapper videoStatsMapper,
            UserMapper userMapper,
            Clock clock) {
        this.commentMapper = commentMapper;
        this.bulletMapper = bulletMapper;
        this.videoMapper = videoMapper;
        this.videoStatsMapper = videoStatsMapper;
        this.userMapper = userMapper;
        this.clock = clock;
    }

    @Override
    public CreatorPageVO<CreatorFeedbackItemVO> listFeedback(String rawSource, int page, int pageSize) {
        long actorUserId = CurrentUser.requireUserId();
        CreatorFeedbackSource source = CreatorFeedbackSource.parse(rawSource);
        ThrowUtils.throwIf(page < 1 || page > MAX_PAGE, ErrorCode.PARAMS_ERROR,
                "页码必须在 1 到 " + MAX_PAGE + " 之间");
        ThrowUtils.throwIf(pageSize < 1 || pageSize > MAX_PAGE_SIZE, ErrorCode.PARAMS_ERROR,
                "每页数量必须在 1 到 " + MAX_PAGE_SIZE + " 之间");

        int offset = (page - 1) * pageSize;
        int limit = pageSize + 1;

        return switch (source) {
            case COMMENT -> buildCommentPage(actorUserId, page, pageSize, offset, limit);
            case DANMAKU -> buildDanmakuPage(actorUserId, page, pageSize, offset, limit);
        };
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteFeedback(String rawSource, long itemId) {
        long actorUserId = CurrentUser.requireUserId();
        CreatorFeedbackSource source = CreatorFeedbackSource.parse(rawSource);
        ThrowUtils.throwIf(itemId <= 0, ErrorCode.PARAMS_ERROR, "反馈ID非法");

        switch (source) {
            case COMMENT -> deleteCreatorComment(actorUserId, itemId);
            case DANMAKU -> deleteCreatorDanmaku(actorUserId, itemId);
        }
    }

    private CreatorPageVO<CreatorFeedbackItemVO> buildCommentPage(
            long actorUserId, int page, int pageSize, int offset, int limit) {
        List<CreatorCommentRow> rows = commentMapper.selectCreatorCommentsPage(actorUserId, offset, limit);
        boolean hasMore = rows.size() > pageSize;
        List<CreatorCommentRow> pageRows = hasMore ? rows.subList(0, pageSize) : rows;
        if (pageRows.isEmpty()) {
            return emptyPage(page, pageSize);
        }

        Set<Long> userIds = new LinkedHashSet<>();
        for (CreatorCommentRow row : pageRows) {
            if (row.getUserId() != null && row.getUserId() > 0) {
                userIds.add(row.getUserId());
            }
        }
        Map<Long, User> userMap = loadUserMap(userIds);
        List<CreatorFeedbackItemVO> items = pageRows.stream()
                .map(row -> {
                    User author = userMap.get(row.getUserId());
                    return CreatorFeedbackItemVO.builder()
                            .source(CreatorFeedbackSource.COMMENT.name())
                            .itemId(row.getCommentId())
                            .videoId(row.getVideoId())
                            .videoTitle(row.getVideoTitle())
                            .userId(row.getUserId())
                            .authorNickname(author != null ? author.getNickname() : "")
                            .authorAvatar(author != null ? author.getAvatar() : "")
                            .content(row.getContent())
                            .likeCount(row.getLikeCount() != null ? row.getLikeCount() : 0L)
                            .parentId(row.getParentId())
                            .createTime(row.getCreateTime())
                            .build();
                })
                .toList();

        return CreatorPageVO.<CreatorFeedbackItemVO>builder()
                .page(page)
                .pageSize(pageSize)
                .hasMore(hasMore)
                .items(items)
                .build();
    }

    private CreatorPageVO<CreatorFeedbackItemVO> buildDanmakuPage(
            long actorUserId, int page, int pageSize, int offset, int limit) {
        List<CreatorBulletRow> rows = bulletMapper.selectCreatorBulletsPage(actorUserId, offset, limit);
        boolean hasMore = rows.size() > pageSize;
        List<CreatorBulletRow> pageRows = hasMore ? rows.subList(0, pageSize) : rows;
        if (pageRows.isEmpty()) {
            return emptyPage(page, pageSize);
        }

        Set<Long> userIds = new LinkedHashSet<>();
        for (CreatorBulletRow row : pageRows) {
            if (row.getUserId() != null && row.getUserId() > 0) {
                userIds.add(row.getUserId());
            }
        }
        Map<Long, User> userMap = loadUserMap(userIds);
        List<CreatorFeedbackItemVO> items = pageRows.stream()
                .map(row -> {
                    User author = userMap.get(row.getUserId());
                    return CreatorFeedbackItemVO.builder()
                            .source(CreatorFeedbackSource.DANMAKU.name())
                            .itemId(row.getBulletId())
                            .videoId(row.getVideoId())
                            .videoTitle(row.getVideoTitle())
                            .userId(row.getUserId())
                            .authorNickname(author != null ? author.getNickname() : "")
                            .authorAvatar(author != null ? author.getAvatar() : "")
                            .content(row.getContent())
                            .likeCount(row.getLikeCount() != null ? row.getLikeCount() : 0L)
                            .playbackTime(row.getPlaybackTime())
                            .color(row.getColor())
                            .createTime(row.getCreateTime())
                            .build();
                })
                .toList();

        return CreatorPageVO.<CreatorFeedbackItemVO>builder()
                .page(page)
                .pageSize(pageSize)
                .hasMore(hasMore)
                .items(items)
                .build();
    }

    private void deleteCreatorComment(long actorUserId, long commentId) {
        Comment existing = commentMapper.selectById(commentId);
        if (existing == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND_ERROR, "反馈不存在");
        }
        lockOwnedVideoOrNotFound(existing.getVideoId(), actorUserId);

        // 持锁后复查，防止并发下已被其他请求删除
        Comment lockedComment = commentMapper.selectById(commentId);
        if (lockedComment == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND_ERROR, "反馈不存在");
        }
        long videoId = lockedComment.getVideoId();
        boolean isRootComment = lockedComment.getRootId() == null || lockedComment.getRootId() == 0L;
        int deletedCount = isRootComment
                ? commentMapper.softDeleteCommentTree(commentId, videoId)
                : commentMapper.softDeleteSingleComment(commentId, videoId);
        if (deletedCount <= 0) {
            throw new BusinessException(ErrorCode.NOT_FOUND_ERROR, "反馈不存在");
        }
        int statsUpdated = videoStatsMapper.decrementCommentCountBy(videoId, deletedCount);
        ThrowUtils.throwIf(statsUpdated != 1, ErrorCode.OPERATION_ERROR, "更新视频评论计数失败");
    }

    private void deleteCreatorDanmaku(long actorUserId, long bulletId) {
        Bullet existing = bulletMapper.selectById(bulletId);
        if (existing == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND_ERROR, "反馈不存在");
        }
        lockOwnedVideoOrNotFound(existing.getVideoId(), actorUserId);

        // 锁住视频行后复查，与弹幕消费入库完全串行化
        Bullet lockedBullet = bulletMapper.selectById(bulletId);
        if (lockedBullet == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND_ERROR, "反馈不存在");
        }
        long videoId = lockedBullet.getVideoId();
        long senderUserId = lockedBullet.getUserId();
        double playbackTime = lockedBullet.getPlaybackTime() != null ? lockedBullet.getPlaybackTime() : 0.0;
        String payloadHash = BulletPayloadHasher.sha256Hex(
                videoId,
                senderUserId,
                lockedBullet.getContent(),
                lockedBullet.getColor(),
                playbackTime
        );
        LocalDateTime nowUtc = LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);

        int tombstoneInserted = bulletMapper.insertDeletedBulletTombstone(
                bulletId, videoId, senderUserId, payloadHash, nowUtc);
        ThrowUtils.throwIf(tombstoneInserted != 1, ErrorCode.OPERATION_ERROR, "写入弹幕墓碑失败");

        int deleted = bulletMapper.deleteByIdAndVideoId(bulletId, videoId);
        ThrowUtils.throwIf(deleted != 1, ErrorCode.NOT_FOUND_ERROR, "反馈不存在");

        int statsUpdated = videoStatsMapper.decrementBulletCountAndBumpRevision(videoId);
        ThrowUtils.throwIf(statsUpdated != 1, ErrorCode.OPERATION_ERROR, "更新视频弹幕统计失败");
    }

    private void lockOwnedVideoOrNotFound(Long videoId, long actorUserId) {
        Video ownedVideo = videoId == null ? null : videoMapper.selectOwnedForUpdate(videoId, actorUserId);
        // 与反馈不存在返回完全一致的提示，防止探测他人稿件下的评论/弹幕
        if (ownedVideo == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND_ERROR, "反馈不存在");
        }
    }

    private Map<Long, User> loadUserMap(Set<Long> userIds) {
        if (userIds.isEmpty()) {
            return Collections.emptyMap();
        }
        return userMapper.selectByIds(userIds).stream()
                .collect(Collectors.toMap(User::getUserId, Function.identity(), (a, b) -> a));
    }

    private static CreatorPageVO<CreatorFeedbackItemVO> emptyPage(int page, int pageSize) {
        return CreatorPageVO.<CreatorFeedbackItemVO>builder()
                .page(page)
                .pageSize(pageSize)
                .hasMore(false)
                .items(List.of())
                .build();
    }
}
