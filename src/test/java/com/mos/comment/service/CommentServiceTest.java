package com.mos.comment.service;

import com.mos.testsupport.UnitTest;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.mos.comment.model.dto.CreateCommentRequest;
import com.mos.comment.model.entity.Comment;
import com.mos.comment.model.vo.CommentVO;
import com.mos.comment.repository.CommentMapper;
import com.mos.comment.service.impl.CommentServiceImpl;
import com.mos.common.BusinessException;
import com.mos.common.ErrorCode;
import com.mos.common.PageResult;
import com.mos.common.RedisConstants;
import com.mos.infra.IdGenerator;
import com.mos.infra.RateLimiter;
import com.mos.interaction.model.dto.CancelVideoActionRequest;
import com.mos.security.CurrentUser;
import com.mos.user.model.entity.User;
import com.mos.user.repository.UserMapper;
import com.mos.video.model.entity.Video;
import com.mos.video.repository.VideoStatsMapper;
import com.mos.video.service.VideoLookup;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.ArgumentMatchers;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Collection;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@UnitTest
class CommentServiceTest {

    @Mock
    private CommentMapper commentMapper;

    @Mock
    private VideoStatsMapper videoStatsMapper;

    @Mock
    private UserMapper userMapper;

    @Mock
    private VideoLookup videoLookup;

    @Mock
    private RateLimiter rateLimiter;

    private TransactionOperations transactionOperations;
    private Clock fixedShanghaiClock;
    private CommentService commentService;

    @BeforeAll
    static void initMybatisPlusLambdaCache() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), Comment.class);
    }

    @BeforeEach
    void setUp() {
        transactionOperations = spy(TransactionOperations.withoutTransaction());
        // 上海时区 +08:00 对应 16:00:00，写入评论 create_time 必须统一转换为 UTC 08:00:00
        fixedShanghaiClock = Clock.fixed(Instant.parse("2026-12-01T08:00:00Z"), ZoneId.of("Asia/Shanghai"));
        commentService = new CommentServiceImpl(
                commentMapper, videoStatsMapper, userMapper, videoLookup,
                new IdGenerator(1, 1), rateLimiter, transactionOperations, fixedShanghaiClock, 10L);
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setAttribute(CurrentUser.REQUEST_USER_ID_ATTR, 100001L);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

    @AfterEach
    void tearDown() {
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    void createTopLevelAndNestedRepliesInheritRootAndIncrementStats() {
        Video published = new Video();
        published.setVideoId(200001L);
        when(videoLookup.requirePublished(200001L)).thenReturn(published);
        when(commentMapper.insert(any(Comment.class))).thenReturn(1);
        when(videoStatsMapper.incrementCommentCount(200001L)).thenReturn(1);
        when(userMapper.selectById(100001L)).thenReturn(buildUser(100001L, "评论者"));

        CreateCommentRequest rootReq = new CreateCommentRequest();
        rootReq.setVideoId(200001L);
        rootReq.setContent("  第一条顶层评论  ");
        CommentVO rootVo = commentService.createComment(rootReq);

        assertNotNull(rootVo.getCommentId());
        assertEquals(0L, rootVo.getParentId());
        assertEquals(0L, rootVo.getRootId());
        assertEquals(0L, rootVo.getReplyToUserId());
        assertEquals("第一条顶层评论", rootVo.getContent());
        assertEquals("评论者", rootVo.getAuthorNickname());
        assertEquals(LocalDateTime.of(2026, 12, 1, 8, 0, 0), rootVo.getCreateTime());

        Comment firstReply = buildComment(800002L, 200001L, 100002L, 800001L, 800001L, 100001L, "一级回复");
        when(commentMapper.selectById(800002L)).thenReturn(firstReply);
        when(userMapper.selectById(100002L)).thenReturn(buildUser(100002L, "原回复者"));

        CreateCommentRequest nestedReq = new CreateCommentRequest();
        nestedReq.setVideoId(200001L);
        nestedReq.setParentId(800002L);
        nestedReq.setContent("楼中楼回复");
        CommentVO nestedVo = commentService.createComment(nestedReq);

        assertEquals(800002L, nestedVo.getParentId());
        assertEquals(800001L, nestedVo.getRootId());
        assertEquals(100002L, nestedVo.getReplyToUserId());
        assertEquals("原回复者", nestedVo.getReplyToNickname());
        verify(rateLimiter, times(2)).checkWindowLimit(
                RedisConstants.COMMENT_RATE_LIMIT_KEY_PREFIX + "100001:200001",
                RedisConstants.COMMENT_RATE_LIMIT_WINDOW,
                RedisConstants.COMMENT_RATE_LIMIT_TTL,
                10L,
                "评论发送过于频繁，请稍后再试"
        );
    }

    @Test
    void createCommentRejectsCrossVideoParentAndRateLimit() {
        Comment otherVideoParent = buildComment(800009L, 200002L, 100002L, 0L, 0L, 0L, "其他视频评论");
        when(commentMapper.selectById(800009L)).thenReturn(otherVideoParent);

        CreateCommentRequest crossVideoReq = new CreateCommentRequest();
        crossVideoReq.setVideoId(200001L);
        crossVideoReq.setParentId(800009L);
        crossVideoReq.setContent("非法跨视频回复");

        BusinessException mismatch = assertThrows(BusinessException.class, () -> commentService.createComment(crossVideoReq));
        assertEquals(ErrorCode.PARAMS_ERROR.getCode(), mismatch.getCode());

        doThrow(new BusinessException(ErrorCode.TOO_MANY_REQUESTS, "评论发送过于频繁"))
                .when(rateLimiter)
                .checkWindowLimit(anyString(), any(), any(), anyLong(), anyString());

        BusinessException limited = assertThrows(BusinessException.class, () -> commentService.createComment(crossVideoReq));
        assertEquals(ErrorCode.TOO_MANY_REQUESTS.getCode(), limited.getCode());
        verify(transactionOperations, times(1)).execute(any());
    }

    @Test
    void deleteCommentValidatesOwnershipVideoMatchAndConcurrentDelete() {
        when(commentMapper.selectById(800001L)).thenReturn(null);
        assertEquals(ErrorCode.NOT_FOUND_ERROR.getCode(),
                assertThrows(BusinessException.class,
                        () -> commentService.deleteComment(cancelRequest(800001L, 200001L))).getCode());

        Comment otherComment = buildComment(800002L, 200001L, 100002L, 0L, 0L, 0L, "他人评论");
        when(commentMapper.selectById(800002L)).thenReturn(otherComment);
        assertEquals(ErrorCode.NO_AUTH_ERROR.getCode(),
                assertThrows(BusinessException.class,
                        () -> commentService.deleteComment(cancelRequest(800002L, 200001L))).getCode());

        Comment wrongVideo = buildComment(800003L, 200002L, 100001L, 0L, 0L, 0L, "其他视频");
        when(commentMapper.selectById(800003L)).thenReturn(wrongVideo);
        assertEquals(ErrorCode.PARAMS_ERROR.getCode(),
                assertThrows(BusinessException.class,
                        () -> commentService.deleteComment(cancelRequest(800003L, 200001L))).getCode());

        Comment own = buildComment(800004L, 200001L, 100001L, 0L, 0L, 0L, "自己顶层评论");
        when(commentMapper.selectById(800004L)).thenReturn(own);
        when(commentMapper.softDeleteCommentTree(800004L, 200001L)).thenReturn(0);
        assertEquals(ErrorCode.NOT_FOUND_ERROR.getCode(),
                assertThrows(BusinessException.class,
                        () -> commentService.deleteComment(cancelRequest(800004L, 200001L))).getCode());
        verify(videoStatsMapper, never()).decrementCommentCountBy(anyLong(), anyInt());

        // 顶层评论含 2 条回复 -> 级联软删共 3 条并扣减 3
        when(commentMapper.softDeleteCommentTree(800004L, 200001L)).thenReturn(3);
        when(videoStatsMapper.decrementCommentCountBy(200001L, 3)).thenReturn(1);
        assertTrue(commentService.deleteComment(cancelRequest(800004L, 200001L)));
        verify(videoStatsMapper).decrementCommentCountBy(200001L, 3);

        // 回复评论 -> 仅软删单条并扣减 1
        Comment ownReply = buildComment(800005L, 200001L, 100001L, 800004L, 800004L, 100002L, "自己回复");
        when(commentMapper.selectById(800005L)).thenReturn(ownReply);
        when(commentMapper.softDeleteSingleComment(800005L, 200001L)).thenReturn(1);
        when(videoStatsMapper.decrementCommentCountBy(200001L, 1)).thenReturn(1);
        assertTrue(commentService.deleteComment(cancelRequest(800005L, 200001L)));
        verify(videoStatsMapper).decrementCommentCountBy(200001L, 1);
    }

    @Test
    void listCommentsBatchesRepliesAndUsersInConstantQueriesWithPreviewCap() {
        Comment root1 = buildComment(800001L, 200001L, 100001L, 0L, 0L, 0L, "顶层1");
        Comment root2 = buildComment(800002L, 200001L, 100002L, 0L, 0L, 0L, "顶层2");
        Page<Comment> rootPage = new Page<>(1, 20, 2);
        rootPage.setRecords(List.of(root1, root2));
        when(commentMapper.selectPage(ArgumentMatchers.<Page<Comment>>any(), ArgumentMatchers.<Wrapper<Comment>>any()))
                .thenReturn(rootPage);

        CommentMapper.ReplyCountRow countRow = new CommentMapper.ReplyCountRow();
        countRow.setRootId(800001L);
        countRow.setReplyCount(4);
        when(commentMapper.countRepliesByRootIds(200001L, List.of(800001L, 800002L)))
                .thenReturn(List.of(countRow));

        List<Comment> previewReplies = List.of(
                buildComment(800011L, 200001L, 100002L, 800001L, 800001L, 100001L, "回复1"),
                buildComment(800012L, 200001L, 100003L, 800001L, 800001L, 100001L, "回复2"),
                buildComment(800013L, 200001L, 100001L, 800011L, 800001L, 100002L, "回复3")
        );
        when(commentMapper.selectPreviewRepliesByRootIds(
                200001L, List.of(800001L, 800002L), CommentServiceImpl.PREVIEW_REPLY_LIMIT))
                .thenReturn(previewReplies);
        when(userMapper.selectByIds(any())).thenReturn(List.of(
                buildUser(100001L, "用户1"),
                buildUser(100002L, "用户2"),
                buildUser(100003L, "用户3")
        ));

        PageResult<CommentVO> result = commentService.listComments(200001L, 1, 20);

        assertEquals(2L, result.getTotal());
        CommentVO first = result.getRecords().get(0);
        assertEquals(4, first.getReplyCount());
        assertEquals(CommentServiceImpl.PREVIEW_REPLY_LIMIT, first.getReplies().size());
        assertEquals("用户1", first.getReplies().get(0).getReplyToNickname());
        assertEquals(0, result.getRecords().get(1).getReplyCount());

        verify(commentMapper, never()).selectList(ArgumentMatchers.<Wrapper<Comment>>any());
        verify(commentMapper, times(1)).countRepliesByRootIds(200001L, List.of(800001L, 800002L));
        verify(commentMapper, times(1)).selectPreviewRepliesByRootIds(
                200001L, List.of(800001L, 800002L), CommentServiceImpl.PREVIEW_REPLY_LIMIT);
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Collection<Long>> userIdsCaptor = ArgumentCaptor.forClass(Collection.class);
        verify(userMapper, times(1)).selectByIds(userIdsCaptor.capture());
        assertEquals(3, userIdsCaptor.getValue().size());
    }

    @Test
    void listRepliesValidatesRootCommentAndBatchesUsers() {
        Comment root = buildComment(800001L, 200001L, 100001L, 0L, 0L, 0L, "顶层");
        when(commentMapper.selectById(800001L)).thenReturn(root);

        Comment r1 = buildComment(800011L, 200001L, 100002L, 800001L, 800001L, 100001L, "回复1");
        Comment r2 = buildComment(800012L, 200001L, 100003L, 800011L, 800001L, 100002L, "回复2");
        Page<Comment> replyPage = new Page<>(1, 2, 4);
        replyPage.setRecords(List.of(r1, r2));
        when(commentMapper.selectPage(ArgumentMatchers.<Page<Comment>>any(), ArgumentMatchers.<Wrapper<Comment>>any()))
                .thenReturn(replyPage);
        when(userMapper.selectByIds(any())).thenReturn(List.of(
                buildUser(100001L, "用户1"),
                buildUser(100002L, "用户2"),
                buildUser(100003L, "用户3")
        ));

        PageResult<CommentVO> result = commentService.listReplies(200001L, 800001L, 1, 2);
        assertEquals(4L, result.getTotal());
        assertEquals(2, result.getRecords().size());
        assertEquals("用户2", result.getRecords().get(1).getReplyToNickname());
        verify(userMapper, times(1)).selectByIds(any());

        when(commentMapper.selectById(800099L)).thenReturn(null);
        assertEquals(ErrorCode.NOT_FOUND_ERROR.getCode(),
                assertThrows(BusinessException.class,
                        () -> commentService.listReplies(200001L, 800099L, 1, 20)).getCode());

        Comment otherVideoRoot = buildComment(800002L, 200002L, 100001L, 0L, 0L, 0L, "他视频顶层");
        when(commentMapper.selectById(800002L)).thenReturn(otherVideoRoot);
        assertEquals(ErrorCode.PARAMS_ERROR.getCode(),
                assertThrows(BusinessException.class,
                        () -> commentService.listReplies(200001L, 800002L, 1, 20)).getCode());

        when(commentMapper.selectById(800011L)).thenReturn(r1);
        assertEquals(ErrorCode.PARAMS_ERROR.getCode(),
                assertThrows(BusinessException.class,
                        () -> commentService.listReplies(200001L, 800011L, 1, 20)).getCode());
    }

    private CancelVideoActionRequest cancelRequest(Long id, Long videoId) {
        CancelVideoActionRequest req = new CancelVideoActionRequest();
        req.setId(id);
        req.setVideoId(videoId);
        return req;
    }

    private Comment buildComment(
            Long commentId, Long videoId, Long userId, Long parentId, Long rootId, Long replyToUserId, String content) {
        Comment comment = new Comment();
        comment.setCommentId(commentId);
        comment.setVideoId(videoId);
        comment.setUserId(userId);
        comment.setParentId(parentId);
        comment.setRootId(rootId);
        comment.setReplyToUserId(replyToUserId);
        comment.setContent(content);
        comment.setLikeCount(0L);
        comment.setCreateTime(LocalDateTime.now());
        return comment;
    }

    private User buildUser(Long userId, String nickname) {
        User user = new User();
        user.setUserId(userId);
        user.setNickname(nickname);
        user.setAvatar("https://cdn.mos.local/avatar.png");
        return user;
    }
}
