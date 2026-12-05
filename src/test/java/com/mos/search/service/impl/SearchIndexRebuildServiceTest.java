package com.mos.search.service.impl;

import com.mos.testsupport.UnitTest;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mos.common.BusinessException;
import com.mos.common.ErrorCode;
import com.mos.search.config.ElasticsearchIndexInitializer;
import com.mos.search.model.doc.SearchIndexConstants;
import com.mos.search.model.doc.UserDoc;
import com.mos.search.model.doc.VideoDoc;
import com.mos.search.model.vo.SearchRebuildResultVO;
import com.mos.search.service.SearchIndexRebuildService;
import com.mos.security.CurrentUser;
import com.mos.user.model.entity.User;
import com.mos.user.model.entity.UserStats;
import com.mos.user.repository.UserMapper;
import com.mos.user.repository.UserStatsMapper;
import com.mos.video.model.entity.Video;
import com.mos.video.model.entity.VideoStats;
import com.mos.video.model.enums.VideoStatus;
import com.mos.video.repository.VideoMapper;
import com.mos.video.repository.VideoStatsMapper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.elasticsearch.core.ElasticsearchOperations;
import org.springframework.data.elasticsearch.core.IndexOperations;
import org.springframework.data.elasticsearch.core.document.Document;
import org.springframework.data.elasticsearch.core.index.AliasAction;
import org.springframework.data.elasticsearch.core.index.AliasActions;
import org.springframework.data.elasticsearch.core.index.AliasData;
import org.springframework.data.elasticsearch.core.mapping.IndexCoordinates;
import org.springframework.data.elasticsearch.core.query.IndexQuery;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@UnitTest
class SearchIndexRebuildServiceTest {

    private ElasticsearchOperations esOps;
    private VideoMapper videoMapper;
    private VideoStatsMapper videoStatsMapper;
    private UserMapper userMapper;
    private UserStatsMapper userStatsMapper;
    private SearchIndexRebuildServiceImpl rebuildService;

    @BeforeAll
    static void initMybatisPlusLambdaCache() {
        MybatisConfiguration config = new MybatisConfiguration();
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(config, ""), Video.class);
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(config, ""), User.class);
    }

    @BeforeEach
    void setUp() {
        RequestContextHolder.resetRequestAttributes();
        esOps = mock(ElasticsearchOperations.class);
        videoMapper = mock(VideoMapper.class);
        videoStatsMapper = mock(VideoStatsMapper.class);
        userMapper = mock(UserMapper.class);
        userStatsMapper = mock(UserStatsMapper.class);
        rebuildService = new SearchIndexRebuildServiceImpl(
                esOps, videoMapper, videoStatsMapper, userMapper, userStatsMapper, new ObjectMapper());
    }

    @AfterEach
    void tearDown() {
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    void enforcesAdminRoleForRebuildAllAsAdmin() {
        BusinessException notLoginEx = assertThrows(BusinessException.class,
                () -> rebuildService.rebuildAllAsAdmin());
        assertEquals(ErrorCode.NOT_LOGIN_ERROR.getCode(), notLoginEx.getCode());

        setCurrentUser(1001L);
        User normalUser = buildUser(1001L, "普通观众", "user");
        when(userMapper.selectById(1001L)).thenReturn(normalUser);

        BusinessException noAuthEx = assertThrows(BusinessException.class,
                () -> rebuildService.rebuildAllAsAdmin());
        assertEquals(ErrorCode.NO_AUTH_ERROR.getCode(), noAuthEx.getCode());
    }

    @Test
    @SuppressWarnings("unchecked")
    void rebuildsAcrossMultipleBatchesSwitchesAliasesAtomicallyAndDeletesOldIndices() {
        setCurrentUser(9001L);
        when(userMapper.selectById(9001L)).thenReturn(buildUser(9001L, "管理员", "admin"));

        List<Video> fullBatch = new ArrayList<>();
        for (long i = 1; i <= SearchIndexRebuildService.BATCH_SIZE; i++) {
            fullBatch.add(buildVideo(i, 1001L, "视频-" + i));
        }
        List<Video> tailBatch = List.of(buildVideo(501L, 1001L, "视频-501"));
        when(videoMapper.selectList(any(Wrapper.class))).thenReturn(fullBatch, tailBatch);

        User author = buildUser(1001L, "UP主", "user");
        when(userMapper.selectByIds(any())).thenReturn(List.of(author));
        VideoStats stats501 = new VideoStats();
        stats501.setVideoId(501L);
        stats501.setViewCount(99L);
        stats501.setBulletCount(12L);
        when(videoStatsMapper.selectByIds(any())).thenReturn(List.of(stats501));

        List<User> userBatch = List.of(author, buildUser(9001L, "管理员", "admin"));
        when(userMapper.selectList(any(Wrapper.class))).thenReturn(userBatch);
        UserStats uStats = new UserStats();
        uStats.setUserId(1001L);
        uStats.setFollowers(321L);
        uStats.setVideoCount(501L);
        when(userStatsMapper.selectByIds(any())).thenReturn(List.of(uStats));

        IndexOperations newVideoOps = mock(IndexOperations.class);
        IndexOperations oldVideoOps = mock(IndexOperations.class);
        IndexOperations videoAliasOps = mock(IndexOperations.class);
        IndexOperations newUserOps = mock(IndexOperations.class);
        IndexOperations oldUserOps = mock(IndexOperations.class);
        IndexOperations userAliasOps = mock(IndexOperations.class);

        when(esOps.indexOps(any(IndexCoordinates.class))).thenAnswer(inv -> {
            String name = inv.getArgument(0, IndexCoordinates.class).getIndexName();
            if (name.equals(SearchIndexConstants.VIDEO_INDEX_ALIAS)) {
                return videoAliasOps;
            }
            if (name.equals(SearchIndexConstants.VIDEO_INITIAL_INDEX)) {
                return oldVideoOps;
            }
            if (name.startsWith(SearchIndexConstants.VIDEO_INDEX_ALIAS + "_")) {
                return newVideoOps;
            }
            if (name.equals(SearchIndexConstants.USER_INDEX_ALIAS)) {
                return userAliasOps;
            }
            if (name.equals(SearchIndexConstants.USER_INITIAL_INDEX)) {
                return oldUserOps;
            }
            if (name.startsWith(SearchIndexConstants.USER_INDEX_ALIAS + "_")) {
                return newUserOps;
            }
            return mock(IndexOperations.class);
        });

        Document videoMap = Document.create();
        Document userMap = Document.create();
        when(newVideoOps.createMapping(VideoDoc.class)).thenReturn(videoMap);
        when(newVideoOps.create(Map.of(), videoMap)).thenReturn(true);
        when(newVideoOps.alias(any(AliasActions.class))).thenReturn(true);
        when(videoAliasOps.exists()).thenReturn(true);
        when(videoAliasOps.getAliases(SearchIndexConstants.VIDEO_INDEX_ALIAS))
                .thenReturn(Map.of(SearchIndexConstants.VIDEO_INITIAL_INDEX, Set.of(mock(AliasData.class))));

        when(newUserOps.createMapping(UserDoc.class)).thenReturn(userMap);
        when(newUserOps.create(Map.of(), userMap)).thenReturn(true);
        when(newUserOps.alias(any(AliasActions.class))).thenReturn(true);
        when(userAliasOps.exists()).thenReturn(true);
        when(userAliasOps.getAliases(SearchIndexConstants.USER_INDEX_ALIAS))
                .thenReturn(Map.of(SearchIndexConstants.USER_INITIAL_INDEX, Set.of(mock(AliasData.class))));

        SearchRebuildResultVO result = rebuildService.rebuildAllAsAdmin();

        assertEquals(501L, result.videoIndexedCount());
        assertEquals(2L, result.userIndexedCount());
        assertTrue(result.videoTargetIndex().startsWith(SearchIndexConstants.VIDEO_INDEX_ALIAS + "_"));
        assertTrue(result.userTargetIndex().startsWith(SearchIndexConstants.USER_INDEX_ALIAS + "_"));

        verify(esOps, times(2)).bulkIndex(
                anyList(),
                argThat((IndexCoordinates c) -> c.getIndexName().equals(result.videoTargetIndex())));
        verify(esOps, times(1)).bulkIndex(
                anyList(),
                argThat((IndexCoordinates c) -> c.getIndexName().equals(result.userTargetIndex())));
        verify(newVideoOps).refresh();
        verify(newUserOps).refresh();

        ArgumentCaptor<AliasActions> videoAliasCaptor = ArgumentCaptor.forClass(AliasActions.class);
        verify(newVideoOps).alias(videoAliasCaptor.capture());
        List<AliasAction> videoActions = videoAliasCaptor.getValue().getActions();
        assertEquals(2, videoActions.size());
        AliasAction.Remove removeVideo = assertInstanceOf(AliasAction.Remove.class, videoActions.get(0));
        assertArrayEquals(new String[]{SearchIndexConstants.VIDEO_INITIAL_INDEX}, removeVideo.getParameters().getIndices());
        AliasAction.Add addVideo = assertInstanceOf(AliasAction.Add.class, videoActions.get(1));
        assertArrayEquals(new String[]{result.videoTargetIndex()}, addVideo.getParameters().getIndices());

        verify(oldVideoOps).delete();
        verify(oldUserOps).delete();
    }

    @Test
    @SuppressWarnings("unchecked")
    void buildsFromEmptyClusterAndCleansUpOrphanIndexOnBulkFailure() {
        when(videoMapper.selectList(any(Wrapper.class))).thenReturn(List.of());
        when(userMapper.selectList(any(Wrapper.class))).thenReturn(List.of());

        IndexOperations newVideoOps = mock(IndexOperations.class);
        IndexOperations videoAliasOps = mock(IndexOperations.class);
        IndexOperations newUserOps = mock(IndexOperations.class);
        IndexOperations userAliasOps = mock(IndexOperations.class);

        when(esOps.indexOps(any(IndexCoordinates.class))).thenAnswer(inv -> {
            String name = inv.getArgument(0, IndexCoordinates.class).getIndexName();
            if (name.equals(SearchIndexConstants.VIDEO_INDEX_ALIAS)) {
                return videoAliasOps;
            }
            if (name.startsWith(SearchIndexConstants.VIDEO_INDEX_ALIAS + "_")) {
                return newVideoOps;
            }
            if (name.equals(SearchIndexConstants.USER_INDEX_ALIAS)) {
                return userAliasOps;
            }
            return newUserOps;
        });

        Document doc = Document.create();
        when(newVideoOps.createMapping(VideoDoc.class)).thenReturn(doc);
        when(newVideoOps.create(Map.of(), doc)).thenReturn(true);
        when(newVideoOps.alias(any(AliasActions.class))).thenReturn(true);
        when(videoAliasOps.exists()).thenReturn(false);

        when(newUserOps.createMapping(UserDoc.class)).thenReturn(doc);
        when(newUserOps.create(Map.of(), doc)).thenReturn(true);
        when(newUserOps.alias(any(AliasActions.class))).thenReturn(true);
        when(userAliasOps.exists()).thenReturn(false);

        SearchRebuildResultVO emptyResult = rebuildService.rebuildAll();
        assertEquals(0L, emptyResult.videoIndexedCount());
        assertEquals(0L, emptyResult.userIndexedCount());
        verify(videoAliasOps, never()).getAliases(any());

        // 模拟 bulkIndex 异常，验证会清理孤儿新索引后上抛异常
        when(videoMapper.selectList(any(Wrapper.class))).thenReturn(List.of(buildVideo(1L, 1001L, "bad")));
        doThrow(new RuntimeException("ES bulk rejected")).when(esOps).bulkIndex(anyList(), any(IndexCoordinates.class));

        assertThrows(RuntimeException.class, () -> rebuildService.rebuildAll());
        verify(newVideoOps).delete();
    }

    @Test
    @SuppressWarnings("unchecked")
    void initializerTriggersRebuildWhenRebuildOnStartupEnabled() throws Exception {
        ObjectProvider<SearchIndexRebuildService> provider = mock(ObjectProvider.class);
        SearchIndexRebuildService mockRebuild = mock(SearchIndexRebuildService.class);
        when(provider.getIfAvailable()).thenReturn(mockRebuild);

        ElasticsearchIndexInitializer initializer =
                new ElasticsearchIndexInitializer(esOps, provider, true);
        initializer.run(null);

        verify(mockRebuild, times(1)).rebuildAll();
        verify(esOps, never()).indexOps(any(IndexCoordinates.class));
    }

    private static void setCurrentUser(long userId) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setAttribute(CurrentUser.REQUEST_USER_ID_ATTR, userId);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

    private static Video buildVideo(long videoId, long userId, String title) {
        Video v = new Video();
        v.setVideoId(videoId);
        v.setUserId(userId);
        v.setTitle(title);
        v.setTags("[\"Java\"]");
        v.setDescription("desc");
        v.setCoverUrl("/c.png");
        v.setDuration(60.0);
        v.setStatus(VideoStatus.PUBLISHED.getCode());
        v.setCreateTime(LocalDateTime.of(2026, 12, 5, 14, 0));
        v.setIsDelete(0);
        return v;
    }

    private static User buildUser(long userId, String nickname, String role) {
        User u = new User();
        u.setUserId(userId);
        u.setNickname(nickname);
        u.setAvatar("/a.png");
        u.setDescription("bio");
        u.setRole(role);
        u.setIsDelete(0);
        return u;
    }
}
