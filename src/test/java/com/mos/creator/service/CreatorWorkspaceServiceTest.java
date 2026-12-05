package com.mos.creator.service;

import com.mos.common.BusinessException;
import com.mos.common.ErrorCode;
import com.mos.creator.model.dto.CreatorVideoEditRequest;
import com.mos.creator.model.vo.CreatorPageVO;
import com.mos.creator.model.vo.CreatorVideoItemVO;
import com.mos.creator.service.impl.CreatorWorkspaceServiceImpl;
import com.mos.security.CurrentUser;
import com.mos.video.model.entity.Video;
import com.mos.video.model.entity.VideoStats;
import com.mos.video.model.enums.VideoStatus;
import com.mos.video.repository.VideoMapper;
import com.mos.video.repository.VideoStatsMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CreatorWorkspaceServiceTest {

    @Mock
    private VideoMapper videoMapper;

    @Mock
    private VideoStatsMapper videoStatsMapper;

    @AfterEach
    void tearDown() {
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    void ownedLocksAndReturnsVideoForOwnerAndHidesNonOwnedAsNotFound() {
        CreatorWorkspaceService service = new CreatorWorkspaceServiceImpl(videoMapper, videoStatsMapper);

        Video ownedVideo = buildVideo(2001L, 1001L, VideoStatus.PUBLISHED.getCode(), "我的稿件");
        when(videoMapper.selectOwnedForUpdate(2001L, 1001L)).thenReturn(ownedVideo);
        when(videoMapper.selectOwnedForUpdate(2001L, 1002L)).thenReturn(null);
        when(videoMapper.selectOwnedForUpdate(9999L, 1001L)).thenReturn(null);

        assertSame(ownedVideo, service.owned(1001L, 2001L));

        // 他人视频与不存在视频返回完全一致的 NOT_FOUND_ERROR("视频不存在")，防止探测
        BusinessException otherEx = assertThrows(BusinessException.class, () -> service.owned(1002L, 2001L));
        BusinessException missingEx = assertThrows(BusinessException.class, () -> service.owned(1001L, 9999L));
        assertEquals(ErrorCode.NOT_FOUND_ERROR.getCode(), otherEx.getCode());
        assertEquals(ErrorCode.NOT_FOUND_ERROR.getCode(), missingEx.getCode());
        assertEquals("视频不存在", otherEx.getMessage());
        assertEquals(otherEx.getMessage(), missingEx.getMessage());

        BusinessException badActor = assertThrows(BusinessException.class, () -> service.owned(0L, 2001L));
        BusinessException badVideo = assertThrows(BusinessException.class, () -> service.owned(1001L, 0L));
        assertEquals(ErrorCode.PARAMS_ERROR.getCode(), badActor.getCode());
        assertEquals(ErrorCode.PARAMS_ERROR.getCode(), badVideo.getCode());
    }

    @Test
    void listVideosUsesLimitPlusOneForHasMoreAndBatchLoadsStats() {
        CreatorWorkspaceService service = new CreatorWorkspaceServiceImpl(videoMapper, videoStatsMapper);

        // 未登录直接拒绝
        BusinessException notLoginEx = assertThrows(BusinessException.class, () -> service.listVideos(1, 20));
        assertEquals(ErrorCode.NOT_LOGIN_ERROR.getCode(), notLoginEx.getCode());

        authenticateAs(1001L);

        // 参数边界校验
        assertEquals(ErrorCode.PARAMS_ERROR.getCode(),
                assertThrows(BusinessException.class, () -> service.listVideos(0, 20)).getCode());
        assertEquals(ErrorCode.PARAMS_ERROR.getCode(),
                assertThrows(BusinessException.class,
                        () -> service.listVideos(CreatorWorkspaceServiceImpl.MAX_PAGE + 1, 20)).getCode());
        assertEquals(ErrorCode.PARAMS_ERROR.getCode(),
                assertThrows(BusinessException.class, () -> service.listVideos(1, 0)).getCode());
        assertEquals(ErrorCode.PARAMS_ERROR.getCode(),
                assertThrows(BusinessException.class,
                        () -> service.listVideos(1, CreatorWorkspaceServiceImpl.MAX_PAGE_SIZE + 1)).getCode());

        // 返回 21 条 -> hasMore=true 且截断为 20 条
        List<Video> twentyOneRows = new ArrayList<>();
        List<Long> expectedBatchIds = new ArrayList<>();
        for (int i = 0; i < 21; i++) {
            long vid = 3000L + i;
            twentyOneRows.add(buildVideo(vid, 1001L, VideoStatus.PUBLISHED.getCode(), "视频-" + i));
            if (i < 20) {
                expectedBatchIds.add(vid);
            }
        }
        when(videoMapper.selectCreatorVideosPage(1001L, 0, 21)).thenReturn(twentyOneRows);
        VideoStats firstStats = new VideoStats();
        firstStats.setVideoId(3000L);
        firstStats.setViewCount(88L);
        firstStats.setLikeCount(12L);
        firstStats.setBulletCount(5L);
        when(videoStatsMapper.selectBatchIds(expectedBatchIds)).thenReturn(List.of(firstStats));

        CreatorPageVO<CreatorVideoItemVO> firstPage = service.listVideos(1, 20);
        assertEquals(1, firstPage.getPage());
        assertEquals(20, firstPage.getPageSize());
        assertTrue(firstPage.isHasMore());
        assertEquals(20, firstPage.getItems().size());
        assertEquals(88L, firstPage.getItems().get(0).getViewCount());
        assertEquals(0L, firstPage.getItems().get(1).getViewCount());

        // 空页直接返回且不查统计表
        when(videoMapper.selectCreatorVideosPage(1001L, 20, 21)).thenReturn(List.of());
        CreatorPageVO<CreatorVideoItemVO> emptyPage = service.listVideos(2, 20);
        assertFalse(emptyPage.isHasMore());
        assertTrue(emptyPage.getItems().isEmpty());
        verifyNoMoreInteractions(videoStatsMapper);

        // 非空不足一页 -> hasMore=false
        Video pendingVideo = buildVideo(4001L, 1001L, VideoStatus.PENDING_REVIEW.getCode(), "待审视频");
        when(videoMapper.selectCreatorVideosPage(1001L, 10, 11)).thenReturn(List.of(pendingVideo));
        when(videoStatsMapper.selectBatchIds(List.of(4001L))).thenReturn(List.of());

        CreatorPageVO<CreatorVideoItemVO> tailPage = service.listVideos(2, 10);
        assertFalse(tailPage.isHasMore());
        assertEquals(1, tailPage.getItems().size());
        assertEquals(VideoStatus.PENDING_REVIEW.getLabel(), tailPage.getItems().get(0).getStatusLabel());
        verify(videoStatsMapper).selectBatchIds(List.of(4001L));
    }

    @Test
    void editVideoDemotesPublishedToPendingAndRejectsStaleExpectedValues() {
        CreatorWorkspaceService service = new CreatorWorkspaceServiceImpl(videoMapper, videoStatsMapper);
        authenticateAs(1001L);

        // 1. 已发布视频编辑内容 -> 状态回退为 PENDING_REVIEW(1)
        Video published = buildVideo(2001L, 1001L, VideoStatus.PUBLISHED.getCode(), "原标题");
        when(videoMapper.selectOwnedForUpdate(2001L, 1001L)).thenReturn(published);
        when(videoMapper.updateCreatorVideoContent(
                2001L, 1001L, "新标题", "新简介", VideoStatus.PENDING_REVIEW.getCode()))
                .thenReturn(1);
        VideoStats stats = new VideoStats();
        stats.setVideoId(2001L);
        stats.setViewCount(99L);
        when(videoStatsMapper.selectById(2001L)).thenReturn(stats);

        CreatorVideoEditRequest editPublished = editRequest("新标题", "新简介", "原标题", "简介");
        CreatorVideoItemVO result = service.editVideo(2001L, editPublished);
        assertEquals("新标题", result.getTitle());
        assertEquals("新简介", result.getDescription());
        assertEquals(VideoStatus.PENDING_REVIEW.getCode(), result.getStatus());
        assertEquals(99L, result.getViewCount());
        verify(videoMapper).updateCreatorVideoContent(
                2001L, 1001L, "新标题", "新简介", VideoStatus.PENDING_REVIEW.getCode());

        // 2. 已下架视频编辑内容 -> 维持 OFFLINE(0) 状态
        Video offline = buildVideo(2002L, 1001L, VideoStatus.OFFLINE.getCode(), "下架原标题");
        when(videoMapper.selectOwnedForUpdate(2002L, 1001L)).thenReturn(offline);
        when(videoMapper.updateCreatorVideoContent(
                2002L, 1001L, "下架新标题", "", VideoStatus.OFFLINE.getCode()))
                .thenReturn(1);

        CreatorVideoItemVO offlineResult = service.editVideo(
                2002L, editRequest("下架新标题", null, "下架原标题", "简介"));
        assertEquals(VideoStatus.OFFLINE.getCode(), offlineResult.getStatus());
        assertEquals("", offlineResult.getDescription());

        // 3. 内容完全未变 -> 幂等返回且不写库、不降级已发布状态
        Video unchangedPublished = buildVideo(2003L, 1001L, VideoStatus.PUBLISHED.getCode(), "未改标题");
        when(videoMapper.selectOwnedForUpdate(2003L, 1001L)).thenReturn(unchangedPublished);
        CreatorVideoItemVO unchangedResult = service.editVideo(
                2003L, editRequest("  未改标题 ", " 简介 ", "未改标题", "简介"));
        assertEquals(VideoStatus.PUBLISHED.getCode(), unchangedResult.getStatus());
        verify(videoMapper, never()).updateCreatorVideoContent(
                org.mockito.ArgumentMatchers.eq(2003L), anyLong(), anyString(), anyString(), anyInt());

        // 4. 期望旧值不匹配 -> CONFLICT_ERROR("稿件已更新，请刷新后编辑")
        Video staleTarget = buildVideo(2004L, 1001L, VideoStatus.PUBLISHED.getCode(), "已被别人改过的标题");
        when(videoMapper.selectOwnedForUpdate(2004L, 1001L)).thenReturn(staleTarget);
        BusinessException conflictEx = assertThrows(BusinessException.class,
                () -> service.editVideo(2004L, editRequest("覆盖标题", "新简介", "旧标题", "简介")));
        assertEquals(ErrorCode.CONFLICT_ERROR.getCode(), conflictEx.getCode());
        assertEquals("稿件已更新，请刷新后编辑", conflictEx.getMessage());

        // 5. 他人或不存在视频 -> NOT_FOUND_ERROR("视频不存在")
        when(videoMapper.selectOwnedForUpdate(9999L, 1001L)).thenReturn(null);
        BusinessException notFoundEx = assertThrows(BusinessException.class,
                () -> service.editVideo(9999L, editRequest("新标题", "", "旧标题", "")));
        assertEquals(ErrorCode.NOT_FOUND_ERROR.getCode(), notFoundEx.getCode());
        assertEquals("视频不存在", notFoundEx.getMessage());

        // 6. 非法入参校检（空标题 / 超长标题 / 超长简介 / 缺失期望值）
        assertEquals(ErrorCode.PARAMS_ERROR.getCode(),
                assertThrows(BusinessException.class,
                        () -> service.editVideo(2001L, editRequest("   ", "", "原标题", "简介"))).getCode());
        assertEquals(ErrorCode.PARAMS_ERROR.getCode(),
                assertThrows(BusinessException.class,
                        () -> service.editVideo(2001L, editRequest("a".repeat(256), "", "原标题", "简介"))).getCode());
        assertEquals(ErrorCode.PARAMS_ERROR.getCode(),
                assertThrows(BusinessException.class,
                        () -> service.editVideo(2001L, editRequest("新标题", "b".repeat(4097), "原标题", "简介"))).getCode());
        assertEquals(ErrorCode.PARAMS_ERROR.getCode(),
                assertThrows(BusinessException.class,
                        () -> service.editVideo(2001L, editRequest("新标题", "", null, "简介"))).getCode());
    }

    private static CreatorVideoEditRequest editRequest(
            String title, String description, String expectedTitle, String expectedDescription) {
        CreatorVideoEditRequest req = new CreatorVideoEditRequest();
        req.setTitle(title);
        req.setDescription(description);
        req.setExpectedTitle(expectedTitle);
        req.setExpectedDescription(expectedDescription);
        return req;
    }

    private static void authenticateAs(long userId) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setAttribute(CurrentUser.REQUEST_USER_ID_ATTR, userId);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

    private static Video buildVideo(long videoId, long userId, int status, String title) {
        Video video = new Video();
        video.setVideoId(videoId);
        video.setUserId(userId);
        video.setCategoryId(1);
        video.setTitle(title);
        video.setDescription("简介");
        video.setCoverUrl("/media/cover.png");
        video.setDuration(60.0);
        video.setStatus(status);
        video.setCreateTime(LocalDateTime.of(2026, 12, 5, 14, 0));
        video.setUpdateTime(LocalDateTime.of(2026, 12, 5, 14, 5));
        video.setIsDelete(0);
        return video;
    }
}
