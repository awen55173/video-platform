package com.mos.creator.service;

import com.mos.testsupport.IntegrationTest;
import com.mos.common.BusinessException;
import com.mos.common.ErrorCode;
import com.mos.creator.model.dto.CreatorVideoEditRequest;
import com.mos.creator.model.dto.CreatorVideoStatusRequest;
import com.mos.creator.model.vo.CreatorPageVO;
import com.mos.creator.model.vo.CreatorVideoItemVO;
import com.mos.danmaku.service.BulletWindows;
import com.mos.media.service.MediaReferenceService;
import com.mos.security.CurrentUser;
import com.mos.video.model.entity.Video;
import com.mos.video.model.enums.VideoStatus;
import com.mos.video.service.VideoLookup;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest
@ActiveProfiles("test")
@IntegrationTest
class CreatorWorkspaceIntegrationTest {

    @Autowired
    private CreatorWorkspaceService creatorWorkspaceService;

    @Autowired
    private VideoLookup videoLookup;

    @Autowired
    private BulletWindows bulletWindows;

    @Autowired
    private MediaReferenceService mediaReferenceService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void setUpTablesAndSeed() {
        jdbcTemplate.execute("""
                CREATE TABLE IF NOT EXISTS video (
                    video_id    BIGINT        NOT NULL PRIMARY KEY,
                    user_id     BIGINT        NOT NULL,
                    category_id INT           NOT NULL DEFAULT 0,
                    title       VARCHAR(255)  NOT NULL DEFAULT '',
                    cover_url   VARCHAR(2048) NOT NULL DEFAULT '',
                    file_url    VARCHAR(2048) NOT NULL DEFAULT '',
                    type        TINYINT       NOT NULL DEFAULT 0,
                    duration    DOUBLE        NOT NULL DEFAULT 0,
                    tags        VARCHAR(2048) NOT NULL DEFAULT '[]',
                    description VARCHAR(4096) NOT NULL DEFAULT '',
                    status      TINYINT       NOT NULL DEFAULT 0,
                    create_time TIMESTAMP(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
                    update_time TIMESTAMP(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
                    is_delete   TINYINT       NOT NULL DEFAULT 0
                )
                """);
        jdbcTemplate.execute("""
                CREATE TABLE IF NOT EXISTS video_stats (
                    video_id        BIGINT       NOT NULL PRIMARY KEY,
                    view_count      BIGINT       NOT NULL DEFAULT 0,
                    like_count      BIGINT       NOT NULL DEFAULT 0,
                    coin_count      BIGINT       NOT NULL DEFAULT 0,
                    favorite_count  BIGINT       NOT NULL DEFAULT 0,
                    comment_count   BIGINT       NOT NULL DEFAULT 0,
                    bullet_count    BIGINT       NOT NULL DEFAULT 0,
                    bullet_revision BIGINT       NOT NULL DEFAULT 0,
                    create_time     TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
                    update_time     TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
                    is_delete       TINYINT      NOT NULL DEFAULT 0
                )
                """);
        jdbcTemplate.execute("""
                CREATE TABLE IF NOT EXISTS user_stats (
                    user_id                 BIGINT       NOT NULL PRIMARY KEY,
                    followers               BIGINT       NOT NULL DEFAULT 0,
                    following               BIGINT       NOT NULL DEFAULT 0,
                    video_count             BIGINT       NOT NULL DEFAULT 0,
                    coin_count              BIGINT       NOT NULL DEFAULT 0,
                    last_online_reward_date DATE,
                    create_time             TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
                    update_time             TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
                    is_delete               TINYINT      NOT NULL DEFAULT 0
                )
                """);
        jdbcTemplate.execute("""
                CREATE TABLE IF NOT EXISTS `user` (
                    user_id     BIGINT        NOT NULL PRIMARY KEY,
                    phone       VARCHAR(32)   NULL,
                    email       VARCHAR(128)  NULL,
                    password    VARCHAR(255)  NOT NULL DEFAULT '',
                    nickname    VARCHAR(64)   NOT NULL DEFAULT '',
                    avatar      VARCHAR(2048) NOT NULL DEFAULT '',
                    gender      TINYINT       NOT NULL DEFAULT 0,
                    description VARCHAR(1024) NOT NULL DEFAULT '',
                    state       VARCHAR(32)   NOT NULL DEFAULT 'normal',
                    role        VARCHAR(32)   NOT NULL DEFAULT 'user',
                    create_time TIMESTAMP(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
                    update_time TIMESTAMP(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
                    is_delete   TINYINT       NOT NULL DEFAULT 0
                )
                """);
        jdbcTemplate.execute("""
                CREATE TABLE IF NOT EXISTS bullet (
                    bullet_id     BIGINT       NOT NULL PRIMARY KEY,
                    video_id      BIGINT       NOT NULL,
                    user_id       BIGINT       NOT NULL,
                    content       VARCHAR(512) NOT NULL DEFAULT '',
                    color         VARCHAR(32)  NOT NULL DEFAULT '#FFFFFF',
                    playback_time DOUBLE       NOT NULL DEFAULT 0,
                    like_count    BIGINT       NOT NULL DEFAULT 0,
                    create_time   TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3)
                )
                """);
        jdbcTemplate.execute("DELETE FROM bullet");
        jdbcTemplate.execute("DELETE FROM user_stats");
        jdbcTemplate.execute("DELETE FROM `user`");
        jdbcTemplate.execute("DELETE FROM video_stats");
        jdbcTemplate.execute("DELETE FROM video");

        jdbcTemplate.update(
                "INSERT INTO user_stats (user_id, followers, following, video_count, coin_count, is_delete) VALUES (?, 0, 0, 3, 0, 0)",
                1001L);

        // 创作者 1001：3 条未删除稿件（分别处于 已发布=2 / 待审核=1 / 已下架=0）+ 1 条已删除稿件
        jdbcTemplate.update(
                "INSERT INTO video (video_id, user_id, category_id, title, status, create_time, is_delete) "
                        + "VALUES (?, ?, 1, ?, ?, TIMESTAMP '2026-12-05 10:00:00', 0)",
                2001L, 1001L, "已下架稿件", VideoStatus.OFFLINE.getCode());
        jdbcTemplate.update(
                "INSERT INTO video (video_id, user_id, category_id, title, status, create_time, is_delete) "
                        + "VALUES (?, ?, 1, ?, ?, TIMESTAMP '2026-12-05 11:00:00', 0)",
                2002L, 1001L, "待审核稿件", VideoStatus.PENDING_REVIEW.getCode());
        jdbcTemplate.update(
                "INSERT INTO video (video_id, user_id, category_id, title, file_url, status, create_time, is_delete) "
                        + "VALUES (?, ?, 1, ?, ?, ?, TIMESTAMP '2026-12-05 12:00:00', 0)",
                2003L, 1001L, "已发布稿件", "/media/offline-test.mp4", VideoStatus.PUBLISHED.getCode());
        jdbcTemplate.update(
                "INSERT INTO video (video_id, user_id, category_id, title, status, create_time, is_delete) "
                        + "VALUES (?, ?, 1, ?, ?, TIMESTAMP '2026-12-05 13:00:00', 1)",
                2004L, 1001L, "已删除稿件", VideoStatus.OFFLINE.getCode());

        // 创作者 1002：1 条别人的稿件
        jdbcTemplate.update(
                "INSERT INTO video (video_id, user_id, category_id, title, status, create_time, is_delete) "
                        + "VALUES (?, ?, 1, ?, ?, TIMESTAMP '2026-12-05 14:00:00', 0)",
                2005L, 1002L, "他人稿件", VideoStatus.PUBLISHED.getCode());

        jdbcTemplate.update(
                "INSERT INTO video_stats (video_id, view_count, like_count, coin_count, favorite_count, comment_count, bullet_count) "
                        + "VALUES (?, 320, 45, 6, 8, 9, 12)",
                2003L);
        jdbcTemplate.update(
                "INSERT INTO video_stats (video_id, view_count, like_count, coin_count, favorite_count, comment_count, bullet_count) "
                        + "VALUES (?, 10, 1, 0, 0, 0, 0)",
                2001L);
    }

    @AfterEach
    void tearDown() {
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    void ownedEnforcesOwnershipAndSoftDeleteAndListsOwnVideosAcrossAllStatuses() {
        Video ownedPublished = creatorWorkspaceService.owned(1001L, 2003L);
        assertEquals(2003L, ownedPublished.getVideoId());
        assertEquals("已发布稿件", ownedPublished.getTitle());

        Video ownedOffline = creatorWorkspaceService.owned(1001L, 2001L);
        assertEquals(VideoStatus.OFFLINE.getCode(), ownedOffline.getStatus());

        // 他人稿件、已软删除稿件、不存在稿件统一返回 NOT_FOUND_ERROR("视频不存在")
        BusinessException otherEx = assertThrows(BusinessException.class,
                () -> creatorWorkspaceService.owned(1001L, 2005L));
        BusinessException deletedEx = assertThrows(BusinessException.class,
                () -> creatorWorkspaceService.owned(1001L, 2004L));
        BusinessException missingEx = assertThrows(BusinessException.class,
                () -> creatorWorkspaceService.owned(1001L, 9999L));
        assertEquals(ErrorCode.NOT_FOUND_ERROR.getCode(), otherEx.getCode());
        assertEquals(ErrorCode.NOT_FOUND_ERROR.getCode(), deletedEx.getCode());
        assertEquals(ErrorCode.NOT_FOUND_ERROR.getCode(), missingEx.getCode());
        assertEquals("视频不存在", otherEx.getMessage());
        assertEquals(otherEx.getMessage(), deletedEx.getMessage());
        assertEquals(otherEx.getMessage(), missingEx.getMessage());

        // 分页查自己稿件：按 create_time DESC, video_id DESC 返回 2003 -> 2002 -> 2001，不含 2004/2005
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setAttribute(CurrentUser.REQUEST_USER_ID_ATTR, 1001L);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));

        CreatorPageVO<CreatorVideoItemVO> page1 = creatorWorkspaceService.listVideos(1, 2);
        assertEquals(1, page1.getPage());
        assertEquals(2, page1.getPageSize());
        assertTrue(page1.isHasMore());
        assertEquals(2, page1.getItems().size());
        assertEquals(2003L, page1.getItems().get(0).getVideoId());
        assertEquals(320L, page1.getItems().get(0).getViewCount());
        assertEquals(12L, page1.getItems().get(0).getBulletCount());
        assertEquals("已发布", page1.getItems().get(0).getStatusLabel());
        assertEquals(2002L, page1.getItems().get(1).getVideoId());
        assertEquals("待审核", page1.getItems().get(1).getStatusLabel());

        CreatorPageVO<CreatorVideoItemVO> page2 = creatorWorkspaceService.listVideos(2, 2);
        assertEquals(2, page2.getPage());
        assertEquals(2, page2.getPageSize());
        assertFalse(page2.isHasMore());
        assertEquals(1, page2.getItems().size());
        assertEquals(2001L, page2.getItems().get(0).getVideoId());
        assertEquals("已下架", page2.getItems().get(0).getStatusLabel());
        assertEquals(10L, page2.getItems().get(0).getViewCount());
    }

    @Test
    void concurrentTwoTabEditsWithSameExpectedValuesAllowOnlyOneWinner() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setAttribute(CurrentUser.REQUEST_USER_ID_ATTR, 1001L);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));

        // 1. 顺序双标签页模拟：均基于初始 ("已发布稿件", "") 打开编辑页，A 提交后 B 被乐观校验拦截
        CreatorVideoEditRequest tabA = new CreatorVideoEditRequest();
        tabA.setTitle("标签页A标题");
        tabA.setDescription("标签页A简介");
        tabA.setExpectedTitle("已发布稿件");
        tabA.setExpectedDescription("");

        CreatorVideoEditRequest tabB = new CreatorVideoEditRequest();
        tabB.setTitle("标签页B标题");
        tabB.setDescription("标签页B简介");
        tabB.setExpectedTitle("已发布稿件");
        tabB.setExpectedDescription("");

        CreatorVideoItemVO savedA = creatorWorkspaceService.editVideo(2003L, tabA);
        assertEquals("标签页A标题", savedA.getTitle());
        assertEquals("标签页A简介", savedA.getDescription());
        assertEquals(VideoStatus.PENDING_REVIEW.getCode(), savedA.getStatus());

        BusinessException conflictB = assertThrows(BusinessException.class,
                () -> creatorWorkspaceService.editVideo(2003L, tabB));
        assertEquals(ErrorCode.CONFLICT_ERROR.getCode(), conflictB.getCode());
        assertEquals("稿件已更新，请刷新后编辑", conflictB.getMessage());

        String dbTitle = jdbcTemplate.queryForObject(
                "SELECT title FROM video WHERE video_id = 2003", String.class);
        Integer dbStatus = jdbcTemplate.queryForObject(
                "SELECT status FROM video WHERE video_id = 2003", Integer.class);
        assertEquals("标签页A标题", dbTitle);
        assertEquals(VideoStatus.PENDING_REVIEW.getCode(), dbStatus);

        // 2. 真实双线程并发编辑同一待审稿件 2002：FOR UPDATE 串行化后仅一个线程成功，另一个收到 CONFLICT_ERROR
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<Object>> futures = new ArrayList<>();
            for (String label : List.of("并发线程1", "并发线程2")) {
                Callable<Object> task = () -> {
                    MockHttpServletRequest threadReq = new MockHttpServletRequest();
                    threadReq.setAttribute(CurrentUser.REQUEST_USER_ID_ATTR, 1001L);
                    RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(threadReq));
                    ready.countDown();
                    start.await(5, TimeUnit.SECONDS);
                    try {
                        CreatorVideoEditRequest req = new CreatorVideoEditRequest();
                        req.setTitle(label + "标题");
                        req.setDescription(label + "简介");
                        req.setExpectedTitle("待审核稿件");
                        req.setExpectedDescription("");
                        return creatorWorkspaceService.editVideo(2002L, req);
                    } catch (BusinessException ex) {
                        return ex;
                    } finally {
                        RequestContextHolder.resetRequestAttributes();
                    }
                };
                futures.add(pool.submit(task));
            }
            assertTrue(ready.await(5, TimeUnit.SECONDS));
            start.countDown();

            List<CreatorVideoItemVO> winners = new ArrayList<>();
            List<BusinessException> conflicts = new ArrayList<>();
            for (Future<Object> future : futures) {
                Object outcome = future.get(10, TimeUnit.SECONDS);
                if (outcome instanceof CreatorVideoItemVO vo) {
                    winners.add(vo);
                } else if (outcome instanceof BusinessException ex) {
                    conflicts.add(ex);
                }
            }
            assertEquals(1, winners.size());
            assertEquals(1, conflicts.size());
            assertEquals(ErrorCode.CONFLICT_ERROR.getCode(), conflicts.get(0).getCode());
            assertEquals("稿件已更新，请刷新后编辑", conflicts.get(0).getMessage());

            String finalTitle = jdbcTemplate.queryForObject(
                    "SELECT title FROM video WHERE video_id = 2002", String.class);
            assertEquals(winners.get(0).getTitle(), finalTitle);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void offlineVideoBlocksSearchFilterDanmakuAndMediaAccess() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setAttribute(CurrentUser.REQUEST_USER_ID_ATTR, 1001L);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));

        // 下架前：搜索二次校验、弹幕发送校验、历史弹幕读取、媒体代理引用均放行
        assertTrue(videoLookup.findPublishedIds(List.of(2003L)).contains(2003L));
        videoLookup.requirePublished(2003L);
        assertEquals(0, bulletWindows.getWindow(2003L, 0, null, null, 20).items().size());
        assertTrue(mediaReferenceService.isReferenced("offline-test.mp4"));

        // 下架：PUBLISHED(2) -> OFFLINE(0)
        CreatorVideoStatusRequest offlineReq = new CreatorVideoStatusRequest();
        offlineReq.setExpectedStatus(VideoStatus.PUBLISHED.getCode());
        offlineReq.setTargetStatus(VideoStatus.OFFLINE.getCode());
        CreatorVideoItemVO offlined = creatorWorkspaceService.updateVideoStatus(2003L, offlineReq);
        assertEquals(VideoStatus.OFFLINE.getCode(), offlined.getStatus());

        // 下架后：搜索二次过滤屏蔽、弹幕发送拒绝、历史弹幕读取拒绝、媒体代理引用失效
        assertTrue(videoLookup.findPublishedIds(List.of(2003L)).isEmpty());
        assertEquals(ErrorCode.NOT_FOUND_ERROR.getCode(),
                assertThrows(BusinessException.class, () -> videoLookup.requirePublished(2003L)).getCode());
        assertEquals(ErrorCode.NOT_FOUND_ERROR.getCode(),
                assertThrows(BusinessException.class,
                        () -> bulletWindows.getWindow(2003L, 0, null, null, 20)).getCode());
        assertFalse(mediaReferenceService.isReferenced("offline-test.mp4"));

        // 重新提交：OFFLINE(0) -> PENDING_REVIEW(1)
        CreatorVideoStatusRequest resubmitReq = new CreatorVideoStatusRequest();
        resubmitReq.setExpectedStatus(VideoStatus.OFFLINE.getCode());
        resubmitReq.setTargetStatus(VideoStatus.PENDING_REVIEW.getCode());
        CreatorVideoItemVO resubmitted = creatorWorkspaceService.updateVideoStatus(2003L, resubmitReq);
        assertEquals(VideoStatus.PENDING_REVIEW.getCode(), resubmitted.getStatus());

        // 待审核不可再直接切下架
        CreatorVideoStatusRequest illegalReq = new CreatorVideoStatusRequest();
        illegalReq.setExpectedStatus(VideoStatus.PENDING_REVIEW.getCode());
        illegalReq.setTargetStatus(VideoStatus.OFFLINE.getCode());
        assertEquals(ErrorCode.PARAMS_ERROR.getCode(),
                assertThrows(BusinessException.class,
                        () -> creatorWorkspaceService.updateVideoStatus(2003L, illegalReq)).getCode());
    }

    @Test
    void deleteVideoUpdatesSoftDeleteAndCountAtomicallyAndRollsBackOnZeroCount() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setAttribute(CurrentUser.REQUEST_USER_ID_ATTR, 1001L);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));

        // 正常删除 2001：is_delete=1 且 user_stats.video_count 3 -> 2
        creatorWorkspaceService.deleteVideo(2001L);
        Integer isDelete2001 = jdbcTemplate.queryForObject(
                "SELECT is_delete FROM video WHERE video_id = 2001", Integer.class);
        Long videoCountAfterDelete = jdbcTemplate.queryForObject(
                "SELECT video_count FROM user_stats WHERE user_id = 1001", Long.class);
        assertEquals(1, isDelete2001);
        assertEquals(2L, videoCountAfterDelete);

        // 当 user_stats.video_count = 0 时尝试删除 2002 -> 抛 OPERATION_ERROR 且事务回滚，2002 仍为未删除
        jdbcTemplate.update("UPDATE user_stats SET video_count = 0 WHERE user_id = 1001");
        BusinessException ex = assertThrows(BusinessException.class,
                () -> creatorWorkspaceService.deleteVideo(2002L));
        assertEquals(ErrorCode.OPERATION_ERROR.getCode(), ex.getCode());
        Integer isDelete2002 = jdbcTemplate.queryForObject(
                "SELECT is_delete FROM video WHERE video_id = 2002", Integer.class);
        assertEquals(0, isDelete2002);
    }
}
