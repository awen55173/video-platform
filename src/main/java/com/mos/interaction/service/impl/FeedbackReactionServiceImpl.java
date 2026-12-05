package com.mos.interaction.service.impl;

import com.mos.comment.model.entity.Comment;
import com.mos.comment.repository.CommentMapper;
import com.mos.common.BusinessException;
import com.mos.common.ErrorCode;
import com.mos.common.ThrowUtils;
import com.mos.danmaku.model.entity.Bullet;
import com.mos.danmaku.repository.BulletMapper;
import com.mos.infra.IdGenerator;
import com.mos.interaction.model.dto.FeedbackReactionRequest;
import com.mos.interaction.model.enums.FeedbackReactionSource;
import com.mos.interaction.model.vo.FeedbackReactionVO;
import com.mos.interaction.repository.FeedbackReactionMapper;
import com.mos.interaction.repository.FeedbackReactionMapper.ReactionSummaryRow;
import com.mos.interaction.service.FeedbackReactionService;
import com.mos.security.CurrentUser;
import com.mos.video.model.enums.VideoStatus;
import com.mos.video.service.VideoLookup;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 评论/弹幕点赞表态服务实现（唯一约束幂等写入、实时聚合统计与已发布视频校验）
 */
@Service
public class FeedbackReactionServiceImpl implements FeedbackReactionService {

    public static final int MAX_BATCH_QUERY_SIZE = 100;

    private final FeedbackReactionMapper reactionMapper;
    private final CommentMapper commentMapper;
    private final BulletMapper bulletMapper;
    private final VideoLookup videoLookup;
    private final IdGenerator idGenerator;
    private final Clock clock;

    public FeedbackReactionServiceImpl(
            FeedbackReactionMapper reactionMapper,
            CommentMapper commentMapper,
            BulletMapper bulletMapper,
            VideoLookup videoLookup,
            IdGenerator idGenerator,
            Clock clock) {
        this.reactionMapper = reactionMapper;
        this.commentMapper = commentMapper;
        this.bulletMapper = bulletMapper;
        this.videoLookup = videoLookup;
        this.idGenerator = idGenerator;
        this.clock = clock;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public FeedbackReactionVO setReaction(FeedbackReactionRequest req) {
        long userId = CurrentUser.requireUserId();
        ThrowUtils.throwIf(req == null || req.getItemId() == null || req.getItemId() <= 0
                        || req.getLiked() == null,
                ErrorCode.PARAMS_ERROR, "表态参数非法");
        FeedbackReactionSource source = FeedbackReactionSource.parse(req.getSource());
        long itemId = req.getItemId();

        long videoId = resolveTargetVideoId(source, itemId);
        // 仅允许对已发布视频下的评论或弹幕进行表态
        videoLookup.requirePublished(videoId);

        if (Boolean.TRUE.equals(req.getLiked())) {
            LocalDateTime nowUtc = LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
            reactionMapper.upsertLike(idGenerator.nextId(), source.dbValue(), itemId, userId, nowUtc);
        } else {
            reactionMapper.deleteReaction(source.dbValue(), itemId, userId);
        }

        List<ReactionSummaryRow> summaries = queryReactionSummaries(source, List.of(itemId), userId);
        ReactionSummaryRow summary = summaries.isEmpty() ? null : summaries.get(0);
        return toVo(source, itemId, summary);
    }

    @Override
    public List<FeedbackReactionVO> getReactions(String rawSource, List<Long> itemIds) {
        FeedbackReactionSource source = FeedbackReactionSource.parse(rawSource);
        ThrowUtils.throwIf(itemIds == null || itemIds.isEmpty(), ErrorCode.PARAMS_ERROR, "itemIds 不能为空");

        LinkedHashSet<Long> uniqueIds = new LinkedHashSet<>();
        for (Long id : itemIds) {
            ThrowUtils.throwIf(id == null || id <= 0, ErrorCode.PARAMS_ERROR, "目标ID必须大于 0");
            uniqueIds.add(id);
        }
        ThrowUtils.throwIf(uniqueIds.size() > MAX_BATCH_QUERY_SIZE, ErrorCode.PARAMS_ERROR,
                "单次最多查询 " + MAX_BATCH_QUERY_SIZE + " 条表态统计");

        long viewerUserId = CurrentUser.getUserId().orElse(-1L);
        List<Long> queryIds = new ArrayList<>(uniqueIds);
        Map<Long, ReactionSummaryRow> summaryMap = queryReactionSummaries(source, queryIds, viewerUserId)
                .stream()
                .collect(Collectors.toMap(ReactionSummaryRow::getItemId, Function.identity(), (a, b) -> a));

        return queryIds.stream()
                .map(id -> toVo(source, id, summaryMap.get(id)))
                .toList();
    }

    private List<ReactionSummaryRow> queryReactionSummaries(
            FeedbackReactionSource source, List<Long> itemIds, long viewerUserId) {
        int published = VideoStatus.PUBLISHED.getCode();
        return switch (source) {
            case COMMENT -> reactionMapper.selectCommentReactionSummaries(itemIds, published, viewerUserId);
            case BULLET -> reactionMapper.selectBulletReactionSummaries(itemIds, published, viewerUserId);
        };
    }

    private long resolveTargetVideoId(FeedbackReactionSource source, long itemId) {
        return switch (source) {
            case COMMENT -> {
                Comment comment = commentMapper.selectById(itemId);
                if (comment == null) {
                    throw new BusinessException(ErrorCode.NOT_FOUND_ERROR, "目标评论不存在");
                }
                yield comment.getVideoId();
            }
            case BULLET -> {
                Bullet bullet = bulletMapper.selectById(itemId);
                if (bullet == null) {
                    throw new BusinessException(ErrorCode.NOT_FOUND_ERROR, "目标弹幕不存在");
                }
                yield bullet.getVideoId();
            }
        };
    }

    private static FeedbackReactionVO toVo(
            FeedbackReactionSource source, long itemId, ReactionSummaryRow row) {
        long likeCount = row != null && row.getLikeCount() != null ? row.getLikeCount() : 0L;
        boolean liked = row != null && Integer.valueOf(1).equals(row.getViewerLiked());
        return FeedbackReactionVO.builder()
                .source(source.dbValue())
                .itemId(itemId)
                .likeCount(likeCount)
                .liked(liked)
                .build();
    }
}
