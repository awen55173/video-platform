package com.mos.video.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mos.common.BusinessException;
import com.mos.common.ErrorCode;
import com.mos.common.PageResult;
import com.mos.interaction.model.entity.Coin;
import com.mos.interaction.model.entity.Favorite;
import com.mos.interaction.model.entity.VideoLike;
import com.mos.interaction.repository.CoinMapper;
import com.mos.interaction.repository.FavoriteMapper;
import com.mos.interaction.repository.VideoLikeMapper;
import com.mos.security.CurrentUser;
import com.mos.user.model.entity.User;
import com.mos.user.repository.UserMapper;
import com.mos.video.model.entity.Category;
import com.mos.video.model.entity.Video;
import com.mos.video.model.entity.VideoStats;
import com.mos.video.model.enums.VideoStatus;
import com.mos.video.model.vo.VideoCardVO;
import com.mos.video.model.vo.VideoDetailVO;
import com.mos.video.repository.CategoryMapper;
import com.mos.video.repository.VideoMapper;
import com.mos.video.repository.VideoStatsMapper;
import com.mos.video.service.impl.VideoServiceImpl;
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
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class VideoServiceTest {

    @Mock
    private VideoMapper videoMapper;

    @Mock
    private VideoStatsMapper videoStatsMapper;

    @Mock
    private CategoryMapper categoryMapper;

    @Mock
    private UserMapper userMapper;

    @Mock
    private VideoLookup videoLookup;

    @Mock
    private VideoLikeMapper videoLikeMapper;

    @Mock
    private CoinMapper coinMapper;

    @Mock
    private FavoriteMapper favoriteMapper;

    private VideoService videoService;

    @BeforeAll
    static void initMybatisPlusLambdaCache() {
        MybatisConfiguration config = new MybatisConfiguration();
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(config, ""), Video.class);
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(config, ""), VideoLike.class);
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(config, ""), Coin.class);
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(config, ""), Favorite.class);
    }

    @BeforeEach
    void setUp() {
        RequestContextHolder.resetRequestAttributes();
        videoService = new VideoServiceImpl(
                videoMapper,
                videoStatsMapper,
                categoryMapper,
                userMapper,
                videoLookup,
                videoLikeMapper,
                coinMapper,
                favoriteMapper,
                new ObjectMapper());
    }

    @AfterEach
    void tearDown() {
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    void rejectsInvalidPaginationAndIdentifiers() {
        assertEquals(ErrorCode.PARAMS_ERROR.getCode(),
                assertThrows(BusinessException.class, () -> videoService.listVideos(0, 10, null)).getCode());
        assertEquals(ErrorCode.PARAMS_ERROR.getCode(),
                assertThrows(BusinessException.class, () -> videoService.listVideos(1, 0, null)).getCode());
        assertEquals(ErrorCode.PARAMS_ERROR.getCode(),
                assertThrows(BusinessException.class, () -> videoService.listVideos(1, 51, null)).getCode());
        assertEquals(ErrorCode.PARAMS_ERROR.getCode(),
                assertThrows(BusinessException.class, () -> videoService.listVideos(1, 10, 0)).getCode());
        assertEquals(ErrorCode.PARAMS_ERROR.getCode(),
                assertThrows(BusinessException.class, () -> videoService.listSubmittedVideos(null, 1, 10)).getCode());
        assertEquals(ErrorCode.PARAMS_ERROR.getCode(),
                assertThrows(BusinessException.class, () -> videoService.listSubmittedVideos(-1L, 1, 10)).getCode());
    }

    @Test
    void listVideosBatchesAuthorsAndStatsWithoutNPlusOne() {
        Video v1 = buildVideo(200001L, 100001L, 7, "[\"Java\",\"Spring\"]");
        Video v2 = buildVideo(200002L, 100001L, 6, "[]");
        Video v3 = buildVideo(200003L, 100002L, 5, "[]");

        Page<Video> page = new Page<>(1, 20, 3);
        page.setRecords(List.of(v1, v2, v3));
        when(videoMapper.selectPage(ArgumentMatchers.<Page<Video>>any(), ArgumentMatchers.<Wrapper<Video>>any()))
                .thenReturn(page);

        User u1 = buildUser(100001L, "创作者A");
        User u2 = buildUser(100002L, "创作者B");
        when(userMapper.selectByIds(any())).thenReturn(List.of(u1, u2));

        VideoStats s1 = buildStats(200001L, 100L, 12L, 5L);
        VideoStats s2 = buildStats(200002L, 56L, 6L, 0L);
        when(videoStatsMapper.selectByIds(any())).thenReturn(List.of(s1, s2));

        PageResult<VideoCardVO> result = videoService.listVideos(null, null, null);

        assertEquals(1, result.getCurrent());
        assertEquals(20, result.getPageSize());
        assertEquals(3L, result.getTotal());
        assertEquals(3, result.getRecords().size());
        assertEquals("创作者A", result.getRecords().get(0).getAuthorNickname());
        assertEquals(100L, result.getRecords().get(0).getViewCount());
        assertEquals("创作者B", result.getRecords().get(2).getAuthorNickname());
        assertEquals(0L, result.getRecords().get(2).getViewCount());

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Collection<Long>> userIdsCaptor = ArgumentCaptor.forClass(Collection.class);
        verify(userMapper, times(1)).selectByIds(userIdsCaptor.capture());
        assertEquals(2, userIdsCaptor.getValue().size());

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Collection<Long>> videoIdsCaptor = ArgumentCaptor.forClass(Collection.class);
        verify(videoStatsMapper, times(1)).selectByIds(videoIdsCaptor.capture());
        assertEquals(3, videoIdsCaptor.getValue().size());
    }

    @Test
    void listVideosSkipsBatchQueriesWhenPageIsEmpty() {
        Page<Video> emptyPage = new Page<>(2, 10, 0);
        emptyPage.setRecords(List.of());
        when(videoMapper.selectPage(ArgumentMatchers.<Page<Video>>any(), ArgumentMatchers.<Wrapper<Video>>any()))
                .thenReturn(emptyPage);

        PageResult<VideoCardVO> result = videoService.listVideos(2, 10, 7);

        assertTrue(result.getRecords().isEmpty());
        assertEquals(0L, result.getTotal());
        verify(userMapper, never()).selectByIds(any());
        verify(videoStatsMapper, never()).selectByIds(any());
    }

    @Test
    void getVideoDetailParsesTagsAndDegradesMalformedJsonSafely() {
        Video v1 = buildVideo(200001L, 100001L, 7, "[\"Java\",\"SpringBoot\"]");
        when(videoLookup.requirePublished(200001L)).thenReturn(v1);
        when(videoStatsMapper.selectById(200001L)).thenReturn(buildStats(200001L, 88L, 9L, 3L));
        when(userMapper.selectById(100001L)).thenReturn(buildUser(100001L, "测试UP主"));
        Category cat = new Category();
        cat.setCategoryId(7);
        cat.setCategoryName("科技");
        when(categoryMapper.selectById(7)).thenReturn(cat);

        VideoDetailVO detail = videoService.getVideoDetail(200001L);

        assertEquals(List.of("Java", "SpringBoot"), detail.getTags());
        assertEquals("科技", detail.getCategoryName());
        assertEquals("测试UP主", detail.getAuthorNickname());
        assertEquals(88L, detail.getViewCount());
        assertFalse(detail.isLiked());
        assertFalse(detail.isCoined());
        assertFalse(detail.isFavorited());
        assertNull(detail.getLikeId());
        assertNull(detail.getFavoriteId());
        verifyNoInteractions(videoLikeMapper, coinMapper, favoriteMapper);

        Video malformed = buildVideo(200002L, 100001L, 0, "not-valid-json");
        when(videoLookup.requirePublished(200002L)).thenReturn(malformed);
        VideoDetailVO degraded = videoService.getVideoDetail(200002L);
        assertTrue(degraded.getTags().isEmpty());
        assertEquals("", degraded.getCategoryName());
        assertFalse(degraded.isLiked());
        assertFalse(degraded.isCoined());
        assertFalse(degraded.isFavorited());
        verifyNoInteractions(videoLikeMapper, coinMapper, favoriteMapper);
    }

    @Test
    void getVideoDetailPopulatesInteractionStatusForAuthenticatedViewer() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setAttribute(CurrentUser.REQUEST_USER_ID_ATTR, 100001L);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));

        Video v1 = buildVideo(200001L, 100002L, 7, "[\"Java\"]");
        when(videoLookup.requirePublished(200001L)).thenReturn(v1);
        when(videoStatsMapper.selectById(200001L)).thenReturn(buildStats(200001L, 88L, 9L, 3L));
        when(userMapper.selectById(100002L)).thenReturn(buildUser(100002L, "作者B"));
        Category cat = new Category();
        cat.setCategoryId(7);
        cat.setCategoryName("科技");
        when(categoryMapper.selectById(7)).thenReturn(cat);

        VideoLike like = new VideoLike();
        like.setLikeId(300001L);
        when(videoLikeMapper.selectOne(ArgumentMatchers.<Wrapper<VideoLike>>any())).thenReturn(like);
        when(coinMapper.exists(ArgumentMatchers.<Wrapper<Coin>>any())).thenReturn(false);
        Favorite favorite = new Favorite();
        favorite.setFavoriteId(400001L);
        when(favoriteMapper.selectOne(ArgumentMatchers.<Wrapper<Favorite>>any())).thenReturn(favorite);

        VideoDetailVO detail = videoService.getVideoDetail(200001L);

        assertTrue(detail.isLiked());
        assertEquals(300001L, detail.getLikeId());
        assertFalse(detail.isCoined());
        assertTrue(detail.isFavorited());
        assertEquals(400001L, detail.getFavoriteId());
        verify(videoLikeMapper).selectOne(ArgumentMatchers.<Wrapper<VideoLike>>any());
        verify(coinMapper).exists(ArgumentMatchers.<Wrapper<Coin>>any());
        verify(favoriteMapper).selectOne(ArgumentMatchers.<Wrapper<Favorite>>any());
    }

    private Video buildVideo(Long videoId, Long userId, Integer categoryId, String tags) {
        Video video = new Video();
        video.setVideoId(videoId);
        video.setUserId(userId);
        video.setCategoryId(categoryId);
        video.setTitle("视频-" + videoId);
        video.setCoverUrl("https://cdn.mos.local/cover.jpg");
        video.setFileUrl("/media/demo.mp4");
        video.setType(0);
        video.setDuration(120.0);
        video.setTags(tags);
        video.setDescription("desc");
        video.setStatus(VideoStatus.PUBLISHED.getCode());
        video.setCreateTime(LocalDateTime.now());
        video.setIsDelete(0);
        return video;
    }

    private User buildUser(Long userId, String nickname) {
        User user = new User();
        user.setUserId(userId);
        user.setNickname(nickname);
        user.setAvatar("https://cdn.mos.local/avatar.png");
        return user;
    }

    private VideoStats buildStats(Long videoId, long views, long likes, long bullets) {
        VideoStats stats = new VideoStats();
        stats.setVideoId(videoId);
        stats.setViewCount(views);
        stats.setLikeCount(likes);
        stats.setCoinCount(1L);
        stats.setFavoriteCount(2L);
        stats.setCommentCount(3L);
        stats.setBulletCount(bullets);
        return stats;
    }
}
