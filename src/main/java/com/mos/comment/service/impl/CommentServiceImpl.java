package com.mos.comment.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.mos.comment.model.dto.CreateCommentRequest;
import com.mos.comment.model.entity.Comment;
import com.mos.comment.model.vo.CommentVO;
import com.mos.comment.repository.CommentMapper;
import com.mos.comment.service.CommentService;
import com.mos.common.ErrorCode;
import com.mos.common.PageResult;
import com.mos.common.RedisConstants;
import com.mos.common.ThrowUtils;
import com.mos.infra.IdGenerator;
import com.mos.infra.RateLimiter;
import com.mos.interaction.model.dto.CancelVideoActionRequest;
import com.mos.security.CurrentUser;
import com.mos.user.model.entity.User;
import com.mos.user.repository.UserMapper;
import com.mos.video.repository.VideoStatsMapper;
import com.mos.video.service.VideoLookup;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 视频评论服务实现：两级模型（顶层 root_id=0 + 回复归属 root_id），批量装配回复与用户信息避免 N+1 查询
 */
@Service
public class CommentServiceImpl implements CommentService {

    public static final int DEFAULT_PAGE_CURRENT = 1;
    public static final int DEFAULT_PAGE_SIZE = 20;
    public static final int MAX_PAGE_SIZE = 50;
    public static final int PREVIEW_REPLY_LIMIT = 3;
    public static final int MAX_CONTENT_LENGTH = 2000;

    private final CommentMapper commentMapper;
    private final VideoStatsMapper videoStatsMapper;
    private final UserMapper userMapper;
    private final VideoLookup videoLookup;
    private final IdGenerator idGenerator;
    private final RateLimiter rateLimiter;
    private final long commentRateLimitMaxRequests;

    public CommentServiceImpl(
            CommentMapper commentMapper,
            VideoStatsMapper videoStatsMapper,
            UserMapper userMapper,
            VideoLookup videoLookup,
            IdGenerator idGenerator,
            RateLimiter rateLimiter,
            @Value("${mos.rate-limit.comment-per-minute:10}") long commentRateLimitMaxRequests) {
        this.commentMapper = commentMapper;
        this.videoStatsMapper = videoStatsMapper;
        this.userMapper = userMapper;
        this.videoLookup = videoLookup;
        this.idGenerator = idGenerator;
        this.rateLimiter = rateLimiter;
        this.commentRateLimitMaxRequests = commentRateLimitMaxRequests;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public CommentVO createComment(CreateCommentRequest request) {
        ThrowUtils.throwIf(request == null || request.getVideoId() == null || request.getVideoId() <= 0,
                ErrorCode.PARAMS_ERROR, "视频ID不合法");
        ThrowUtils.throwIf(request.getContent() == null || request.getContent().trim().isEmpty(),
                ErrorCode.PARAMS_ERROR, "评论内容不能为空");
        String trimmedContent = request.getContent().trim();
        ThrowUtils.throwIf(trimmedContent.length() > MAX_CONTENT_LENGTH,
                ErrorCode.PARAMS_ERROR, "评论内容不能超过 " + MAX_CONTENT_LENGTH + " 字");

        long userId = CurrentUser.requireMatchingUser(request.getUserId());
        long videoId = request.getVideoId();

        rateLimiter.checkWindowLimit(
                RedisConstants.COMMENT_RATE_LIMIT_KEY_PREFIX + userId + ":" + videoId,
                RedisConstants.COMMENT_RATE_LIMIT_WINDOW,
                RedisConstants.COMMENT_RATE_LIMIT_TTL,
                commentRateLimitMaxRequests,
                "评论发送过于频繁，请稍后再试"
        );
        videoLookup.requirePublished(videoId);

        long parentId = 0L;
        long rootId = 0L;
        long replyToUserId = 0L;
        if (request.getParentId() != null) {
            ThrowUtils.throwIf(request.getParentId() < 0, ErrorCode.PARAMS_ERROR, "父评论ID不合法");
            if (request.getParentId() > 0) {
                Comment parent = commentMapper.selectById(request.getParentId());
                ThrowUtils.throwIf(parent == null, ErrorCode.NOT_FOUND_ERROR, "回复的目标评论不存在");
                ThrowUtils.throwIf(!Objects.equals(parent.getVideoId(), videoId),
                        ErrorCode.PARAMS_ERROR, "父评论不属于当前视频");
                parentId = parent.getCommentId();
                rootId = (parent.getRootId() != null && parent.getRootId() > 0)
                        ? parent.getRootId()
                        : parent.getCommentId();
                replyToUserId = parent.getUserId();
            }
        }

        Comment comment = new Comment();
        comment.setCommentId(idGenerator.nextId());
        comment.setVideoId(videoId);
        comment.setUserId(userId);
        comment.setParentId(parentId);
        comment.setRootId(rootId);
        comment.setReplyToUserId(replyToUserId);
        comment.setContent(trimmedContent);
        comment.setLikeCount(0L);
        comment.setCreateTime(LocalDateTime.now());
        comment.setIsDelete(0);

        int inserted = commentMapper.insert(comment);
        ThrowUtils.throwIf(inserted != 1, ErrorCode.SYSTEM_ERROR, "保存评论失败");

        int updated = videoStatsMapper.incrementCommentCount(videoId);
        ThrowUtils.throwIf(updated != 1, ErrorCode.SYSTEM_ERROR, "更新视频评论统计失败");

        User author = userMapper.selectById(userId);
        User replyToUser = replyToUserId > 0 ? userMapper.selectById(replyToUserId) : null;
        return CommentVO.from(comment, author, replyToUser, 0, List.of());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean deleteComment(CancelVideoActionRequest request) {
        long userId = CurrentUser.requireUserId();
        ThrowUtils.throwIf(request == null
                        || request.getId() == null || request.getId() <= 0
                        || request.getVideoId() == null || request.getVideoId() <= 0,
                ErrorCode.PARAMS_ERROR, "删除评论参数不合法");

        long commentId = request.getId();
        long videoId = request.getVideoId();

        Comment existing = commentMapper.selectById(commentId);
        ThrowUtils.throwIf(existing == null, ErrorCode.NOT_FOUND_ERROR, "评论不存在");
        ThrowUtils.throwIf(!Objects.equals(existing.getUserId(), userId), ErrorCode.NO_AUTH_ERROR, "无权删除他人评论");
        ThrowUtils.throwIf(!Objects.equals(existing.getVideoId(), videoId), ErrorCode.PARAMS_ERROR, "评论与视频不匹配");

        int deleted = commentMapper.delete(
                new LambdaQueryWrapper<Comment>()
                        .eq(Comment::getCommentId, commentId)
                        .eq(Comment::getUserId, userId)
                        .eq(Comment::getVideoId, videoId));
        ThrowUtils.throwIf(deleted != 1, ErrorCode.NOT_FOUND_ERROR, "评论不存在或已删除");

        int updated = videoStatsMapper.decrementCommentCount(videoId);
        ThrowUtils.throwIf(updated != 1, ErrorCode.SYSTEM_ERROR, "更新视频评论统计失败");
        return true;
    }

    @Override
    public PageResult<CommentVO> listComments(Long videoId, Integer rawCurrent, Integer rawPageSize) {
        ThrowUtils.throwIf(videoId == null || videoId <= 0, ErrorCode.PARAMS_ERROR, "视频ID不合法");
        int current = resolvePageCurrent(rawCurrent);
        int pageSize = resolvePageSize(rawPageSize);

        videoLookup.requirePublished(videoId);

        Page<Comment> rootPage = commentMapper.selectPage(
                new Page<>(current, pageSize),
                new LambdaQueryWrapper<Comment>()
                        .eq(Comment::getVideoId, videoId)
                        .eq(Comment::getRootId, 0L)
                        .orderByDesc(Comment::getCreateTime)
                        .orderByDesc(Comment::getCommentId));

        List<Comment> roots = rootPage.getRecords();
        if (roots == null || roots.isEmpty()) {
            return PageResult.<CommentVO>builder()
                    .current(current)
                    .pageSize(pageSize)
                    .total(rootPage.getTotal())
                    .records(List.of())
                    .build();
        }

        List<Long> rootIds = roots.stream().map(Comment::getCommentId).toList();
        List<Comment> allReplies = commentMapper.selectList(
                new LambdaQueryWrapper<Comment>()
                        .eq(Comment::getVideoId, videoId)
                        .in(Comment::getRootId, rootIds)
                        .orderByAsc(Comment::getCreateTime)
                        .orderByAsc(Comment::getCommentId));

        Map<Long, List<Comment>> repliesByRoot = allReplies.stream()
                .collect(Collectors.groupingBy(Comment::getRootId));

        Set<Long> userIds = new LinkedHashSet<>();
        for (Comment root : roots) {
            addValidUserId(userIds, root.getUserId());
            List<Comment> children = repliesByRoot.getOrDefault(root.getCommentId(), List.of());
            int limit = Math.min(children.size(), PREVIEW_REPLY_LIMIT);
            for (int i = 0; i < limit; i++) {
                Comment reply = children.get(i);
                addValidUserId(userIds, reply.getUserId());
                addValidUserId(userIds, reply.getReplyToUserId());
            }
        }

        Map<Long, User> userMap = loadUserMap(userIds);

        List<CommentVO> records = new ArrayList<>(roots.size());
        for (Comment root : roots) {
            List<Comment> children = repliesByRoot.getOrDefault(root.getCommentId(), List.of());
            int totalReplies = children.size();
            List<CommentVO> previewReplies = children.stream()
                    .limit(PREVIEW_REPLY_LIMIT)
                    .map(reply -> CommentVO.from(
                            reply,
                            userMap.get(reply.getUserId()),
                            userMap.get(reply.getReplyToUserId()),
                            0,
                            List.of()))
                    .toList();
            records.add(CommentVO.from(root, userMap.get(root.getUserId()), null, totalReplies, previewReplies));
        }

        return PageResult.<CommentVO>builder()
                .current(current)
                .pageSize(pageSize)
                .total(rootPage.getTotal())
                .records(records)
                .build();
    }

    @Override
    public PageResult<CommentVO> listReplies(Long videoId, Long rootId, Integer rawCurrent, Integer rawPageSize) {
        ThrowUtils.throwIf(videoId == null || videoId <= 0, ErrorCode.PARAMS_ERROR, "视频ID不合法");
        ThrowUtils.throwIf(rootId == null || rootId <= 0, ErrorCode.PARAMS_ERROR, "顶层评论ID不合法");
        int current = resolvePageCurrent(rawCurrent);
        int pageSize = resolvePageSize(rawPageSize);

        videoLookup.requirePublished(videoId);

        Comment root = commentMapper.selectById(rootId);
        ThrowUtils.throwIf(root == null, ErrorCode.NOT_FOUND_ERROR, "顶层评论不存在");
        ThrowUtils.throwIf(!Objects.equals(root.getVideoId(), videoId), ErrorCode.PARAMS_ERROR, "评论与视频不匹配");
        ThrowUtils.throwIf(root.getRootId() != null && root.getRootId() != 0L,
                ErrorCode.PARAMS_ERROR, "目标评论不是顶层评论");

        Page<Comment> replyPage = commentMapper.selectPage(
                new Page<>(current, pageSize),
                new LambdaQueryWrapper<Comment>()
                        .eq(Comment::getVideoId, videoId)
                        .eq(Comment::getRootId, rootId)
                        .orderByAsc(Comment::getCreateTime)
                        .orderByAsc(Comment::getCommentId));

        List<Comment> replies = replyPage.getRecords();
        if (replies == null || replies.isEmpty()) {
            return PageResult.<CommentVO>builder()
                    .current(current)
                    .pageSize(pageSize)
                    .total(replyPage.getTotal())
                    .records(List.of())
                    .build();
        }

        Set<Long> userIds = new LinkedHashSet<>();
        for (Comment reply : replies) {
            addValidUserId(userIds, reply.getUserId());
            addValidUserId(userIds, reply.getReplyToUserId());
        }
        Map<Long, User> userMap = loadUserMap(userIds);

        List<CommentVO> records = replies.stream()
                .map(reply -> CommentVO.from(
                        reply,
                        userMap.get(reply.getUserId()),
                        userMap.get(reply.getReplyToUserId()),
                        0,
                        List.of()))
                .toList();

        return PageResult.<CommentVO>builder()
                .current(current)
                .pageSize(pageSize)
                .total(replyPage.getTotal())
                .records(records)
                .build();
    }

    private int resolvePageCurrent(Integer rawCurrent) {
        int current = rawCurrent == null ? DEFAULT_PAGE_CURRENT : rawCurrent;
        ThrowUtils.throwIf(current < 1, ErrorCode.PARAMS_ERROR, "页码必须大于等于 1");
        return current;
    }

    private int resolvePageSize(Integer rawPageSize) {
        int pageSize = rawPageSize == null ? DEFAULT_PAGE_SIZE : rawPageSize;
        ThrowUtils.throwIf(pageSize < 1 || pageSize > MAX_PAGE_SIZE,
                ErrorCode.PARAMS_ERROR, "每页条数必须在 1 到 " + MAX_PAGE_SIZE + " 之间");
        return pageSize;
    }

    private void addValidUserId(Set<Long> userIds, Long userId) {
        if (userId != null && userId > 0) {
            userIds.add(userId);
        }
    }

    private Map<Long, User> loadUserMap(Set<Long> userIds) {
        if (userIds.isEmpty()) {
            return Collections.emptyMap();
        }
        return userMapper.selectByIds(userIds).stream()
                .collect(Collectors.toMap(User::getUserId, Function.identity(), (a, b) -> a));
    }
}
