package com.mos.video.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mos.common.ErrorCode;
import com.mos.common.PageResult;
import com.mos.common.ThrowUtils;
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
import com.mos.video.service.VideoLookup;
import com.mos.video.service.VideoService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 视频只读查询服务实现：列表分页限流、批量关联作者与统计避免 N+1
 */
@Slf4j
@Service
public class VideoServiceImpl implements VideoService {

    public static final int DEFAULT_PAGE_CURRENT = 1;
    public static final int DEFAULT_PAGE_SIZE = 20;
    public static final int MAX_PAGE_SIZE = 50;

    private static final TypeReference<List<String>> TAG_LIST_TYPE = new TypeReference<>() {
    };

    private final VideoMapper videoMapper;
    private final VideoStatsMapper videoStatsMapper;
    private final CategoryMapper categoryMapper;
    private final UserMapper userMapper;
    private final VideoLookup videoLookup;
    private final VideoLikeMapper videoLikeMapper;
    private final CoinMapper coinMapper;
    private final FavoriteMapper favoriteMapper;
    private final ObjectMapper objectMapper;

    public VideoServiceImpl(
            VideoMapper videoMapper,
            VideoStatsMapper videoStatsMapper,
            CategoryMapper categoryMapper,
            UserMapper userMapper,
            VideoLookup videoLookup,
            VideoLikeMapper videoLikeMapper,
            CoinMapper coinMapper,
            FavoriteMapper favoriteMapper,
            ObjectMapper objectMapper) {
        this.videoMapper = videoMapper;
        this.videoStatsMapper = videoStatsMapper;
        this.categoryMapper = categoryMapper;
        this.userMapper = userMapper;
        this.videoLookup = videoLookup;
        this.videoLikeMapper = videoLikeMapper;
        this.coinMapper = coinMapper;
        this.favoriteMapper = favoriteMapper;
        this.objectMapper = objectMapper;
    }

    @Override
    public PageResult<VideoCardVO> listVideos(Integer current, Integer pageSize, Integer categoryId) {
        if (categoryId != null) {
            ThrowUtils.throwIf(categoryId <= 0, ErrorCode.PARAMS_ERROR, "分区ID不合法");
        }
        return queryPublishedPage(current, pageSize, null, categoryId);
    }

    @Override
    public VideoDetailVO getVideoDetail(Long videoId) {
        Video video = videoLookup.requirePublished(videoId);
        VideoStats stats = videoStatsMapper.selectById(videoId);
        User author = video.getUserId() == null ? null : userMapper.selectById(video.getUserId());
        Category category = (video.getCategoryId() != null && video.getCategoryId() > 0)
                ? categoryMapper.selectById(video.getCategoryId())
                : null;
        List<String> tags = parseTags(video.getTags());

        Optional<Long> viewerId = CurrentUser.getUserId();
        boolean liked = false;
        boolean coined = false;
        boolean favorited = false;
        Long likeId = null;
        Long favoriteId = null;
        if (viewerId.isPresent()) {
            Long uid = viewerId.get();
            VideoLike like = videoLikeMapper.selectOne(new LambdaQueryWrapper<VideoLike>()
                    .select(VideoLike::getLikeId)
                    .eq(VideoLike::getUserId, uid)
                    .eq(VideoLike::getVideoId, videoId));
            liked = like != null;
            likeId = like != null ? like.getLikeId() : null;

            coined = coinMapper.exists(new LambdaQueryWrapper<Coin>()
                    .eq(Coin::getUserId, uid)
                    .eq(Coin::getVideoId, videoId));

            Favorite favorite = favoriteMapper.selectOne(new LambdaQueryWrapper<Favorite>()
                    .select(Favorite::getFavoriteId)
                    .eq(Favorite::getUserId, uid)
                    .eq(Favorite::getVideoId, videoId));
            favorited = favorite != null;
            favoriteId = favorite != null ? favorite.getFavoriteId() : null;
        }
        return VideoDetailVO.from(video, author, category, stats, tags, liked, coined, favorited, likeId, favoriteId);
    }

    @Override
    public PageResult<VideoCardVO> listSubmittedVideos(Long userId, Integer current, Integer pageSize) {
        ThrowUtils.throwIf(userId == null || userId <= 0, ErrorCode.PARAMS_ERROR, "用户ID不合法");
        return queryPublishedPage(current, pageSize, userId, null);
    }

    private PageResult<VideoCardVO> queryPublishedPage(
            Integer rawCurrent, Integer rawPageSize, Long userId, Integer categoryId) {
        int current = rawCurrent == null ? DEFAULT_PAGE_CURRENT : rawCurrent;
        int pageSize = rawPageSize == null ? DEFAULT_PAGE_SIZE : rawPageSize;
        ThrowUtils.throwIf(current < 1, ErrorCode.PARAMS_ERROR, "页码必须大于等于 1");
        ThrowUtils.throwIf(pageSize < 1 || pageSize > MAX_PAGE_SIZE,
                ErrorCode.PARAMS_ERROR, "每页条数必须在 1 到 " + MAX_PAGE_SIZE + " 之间");

        LambdaQueryWrapper<Video> wrapper = new LambdaQueryWrapper<Video>()
                .select(Video::getVideoId, Video::getUserId, Video::getCategoryId,
                        Video::getTitle, Video::getCoverUrl, Video::getDuration, Video::getCreateTime)
                .eq(Video::getStatus, VideoStatus.PUBLISHED.getCode());
        if (userId != null) {
            wrapper.eq(Video::getUserId, userId);
        }
        if (categoryId != null) {
            wrapper.eq(Video::getCategoryId, categoryId);
        }
        wrapper.orderByDesc(Video::getCreateTime)
                .orderByDesc(Video::getVideoId);

        Page<Video> page = videoMapper.selectPage(new Page<>(current, pageSize), wrapper);
        List<VideoCardVO> cards = hydrateVideoCards(page.getRecords());
        return PageResult.<VideoCardVO>builder()
                .current(current)
                .pageSize(pageSize)
                .total(page.getTotal())
                .records(cards)
                .build();
    }

    private List<VideoCardVO> hydrateVideoCards(List<Video> videos) {
        if (videos == null || videos.isEmpty()) {
            return List.of();
        }
        List<Long> userIds = videos.stream()
                .map(Video::getUserId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        List<Long> videoIds = videos.stream()
                .map(Video::getVideoId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();

        Map<Long, User> userMap = userIds.isEmpty()
                ? Collections.emptyMap()
                : userMapper.selectByIds(userIds).stream()
                        .collect(Collectors.toMap(User::getUserId, Function.identity(), (a, b) -> a));
        Map<Long, VideoStats> statsMap = videoIds.isEmpty()
                ? Collections.emptyMap()
                : videoStatsMapper.selectByIds(videoIds).stream()
                        .collect(Collectors.toMap(VideoStats::getVideoId, Function.identity(), (a, b) -> a));

        return videos.stream()
                .map(video -> VideoCardVO.from(
                        video,
                        userMap.get(video.getUserId()),
                        statsMap.get(video.getVideoId())))
                .toList();
    }

    private List<String> parseTags(String rawTags) {
        if (rawTags == null || rawTags.isBlank()) {
            return List.of();
        }
        try {
            List<String> parsed = objectMapper.readValue(rawTags, TAG_LIST_TYPE);
            return parsed == null ? List.of() : parsed;
        } catch (JsonProcessingException ex) {
            log.warn("Failed to parse video tags JSON: {}", rawTags, ex);
            return List.of();
        }
    }
}
