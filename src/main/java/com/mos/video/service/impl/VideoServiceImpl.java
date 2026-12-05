package com.mos.video.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mos.common.ErrorCode;
import com.mos.common.PageResult;
import com.mos.common.RedisConstants;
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
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 视频只读查询服务实现：列表分页限流、详情共享字段 Redis Hash 缓存（由 Canal 刷新/失效）与个人互动态实时查询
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
    private final StringRedisTemplate stringRedisTemplate;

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
        this(
                videoMapper,
                videoStatsMapper,
                categoryMapper,
                userMapper,
                videoLookup,
                videoLikeMapper,
                coinMapper,
                favoriteMapper,
                objectMapper,
                null
        );
    }

    @Autowired
    public VideoServiceImpl(
            VideoMapper videoMapper,
            VideoStatsMapper videoStatsMapper,
            CategoryMapper categoryMapper,
            UserMapper userMapper,
            VideoLookup videoLookup,
            VideoLikeMapper videoLikeMapper,
            CoinMapper coinMapper,
            FavoriteMapper favoriteMapper,
            ObjectMapper objectMapper,
            StringRedisTemplate stringRedisTemplate) {
        this.videoMapper = videoMapper;
        this.videoStatsMapper = videoStatsMapper;
        this.categoryMapper = categoryMapper;
        this.userMapper = userMapper;
        this.videoLookup = videoLookup;
        this.videoLikeMapper = videoLikeMapper;
        this.coinMapper = coinMapper;
        this.favoriteMapper = favoriteMapper;
        this.objectMapper = objectMapper;
        this.stringRedisTemplate = stringRedisTemplate;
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
        ThrowUtils.throwIf(videoId == null || videoId <= 0, ErrorCode.PARAMS_ERROR, "视频ID不合法");

        VideoDetailVO detail = readCachedVideoDetail(videoId);
        if (detail == null) {
            Video video = videoLookup.requirePublished(videoId);
            VideoStats stats = videoStatsMapper.selectById(videoId);
            User author = video.getUserId() == null ? null : userMapper.selectById(video.getUserId());
            Category category = (video.getCategoryId() != null && video.getCategoryId() > 0)
                    ? categoryMapper.selectById(video.getCategoryId())
                    : null;
            List<String> tags = parseTags(video.getTags());
            detail = VideoDetailVO.from(video, author, category, stats, tags, false, false, false);
            writeCachedVideoDetail(detail);
        }

        applyViewerInteractions(videoId, detail);
        return detail;
    }

    @Override
    public PageResult<VideoCardVO> listSubmittedVideos(Long userId, Integer current, Integer pageSize) {
        ThrowUtils.throwIf(userId == null || userId <= 0, ErrorCode.PARAMS_ERROR, "用户ID不合法");
        return queryPublishedPage(current, pageSize, userId, null);
    }

    /**
     * 根据当前登录用户，查询视频的点赞、投币、收藏状态，并设置到 VideoDetailVO 中
     */
    private void applyViewerInteractions(Long videoId, VideoDetailVO detail) {
        Optional<Long> viewerId = CurrentUser.getUserId();
        if (viewerId.isEmpty()) {
            return;
        }
        Long uid = viewerId.get();
        VideoLike like = videoLikeMapper.selectOne(new LambdaQueryWrapper<VideoLike>()
                .select(VideoLike::getLikeId)
                .eq(VideoLike::getUserId, uid)
                .eq(VideoLike::getVideoId, videoId));
        boolean liked = like != null;
        Long likeId = like != null ? like.getLikeId() : null;

        boolean coined = coinMapper.exists(new LambdaQueryWrapper<Coin>()
                .eq(Coin::getUserId, uid)
                .eq(Coin::getVideoId, videoId));

        Favorite favorite = favoriteMapper.selectOne(new LambdaQueryWrapper<Favorite>()
                .select(Favorite::getFavoriteId)
                .eq(Favorite::getUserId, uid)
                .eq(Favorite::getVideoId, videoId));
        boolean favorited = favorite != null;
        Long favoriteId = favorite != null ? favorite.getFavoriteId() : null;

        detail.setLiked(liked);
        detail.setCoined(coined);
        detail.setFavorited(favorited);
        detail.setLikeId(likeId);
        detail.setFavoriteId(favoriteId);
    }

    private VideoDetailVO readCachedVideoDetail(Long videoId) {
        if (stringRedisTemplate == null) {
            return null;
        }
        String key = RedisConstants.videoDetailKey(videoId);
        try {
            Map<Object, Object> entries = stringRedisTemplate.opsForHash().entries(key);
            if (entries == null || entries.isEmpty()) {
                return null;
            }
            Integer status = parseInteger(entries.get("status"));
            Long cachedVideoId = parseLong(entries.get("videoId"));
            if (!Objects.equals(cachedVideoId, videoId) || !VideoStatus.isPublished(status)) {
                return null;
            }
            return VideoDetailVO.builder()
                    .videoId(cachedVideoId)
                    .userId(parseLong(entries.get("userId")))
                    .authorNickname(asString(entries.get("authorNickname")))
                    .authorAvatar(asString(entries.get("authorAvatar")))
                    .categoryId(parseInteger(entries.get("categoryId")))
                    .categoryName(asString(entries.get("categoryName")))
                    .title(asString(entries.get("title")))
                    .coverUrl(asString(entries.get("coverUrl")))
                    .fileUrl(asString(entries.get("fileUrl")))
                    .type(parseInteger(entries.get("type")))
                    .duration(parseDoubleOrZero(entries.get("duration")))
                    .tags(parseTags(asString(entries.get("tags"))))
                    .description(asString(entries.get("description")))
                    .status(status)
                    .viewCount(parseLongOrZero(entries.get("viewCount")))
                    .likeCount(parseLongOrZero(entries.get("likeCount")))
                    .coinCount(parseLongOrZero(entries.get("coinCount")))
                    .favoriteCount(parseLongOrZero(entries.get("favoriteCount")))
                    .commentCount(parseLongOrZero(entries.get("commentCount")))
                    .bulletCount(parseLongOrZero(entries.get("bulletCount")))
                    .createTime(parseDateTime(entries.get("createTime")))
                    .updateTime(parseDateTime(entries.get("updateTime")))
                    .build();
        } catch (RuntimeException ex) {
            log.warn("Failed to read video detail cache key={}, falling back to MySQL", key, ex);
            return null;
        }
    }

    private void writeCachedVideoDetail(VideoDetailVO detail) {
        if (stringRedisTemplate == null || detail.getVideoId() == null) {
            return;
        }
        String key = RedisConstants.videoDetailKey(detail.getVideoId());
        try {
            Map<String, String> fields = new LinkedHashMap<>(24);
            fields.put("videoId", String.valueOf(detail.getVideoId()));
            fields.put("userId", detail.getUserId() == null ? "" : String.valueOf(detail.getUserId()));
            fields.put("authorNickname", nonNull(detail.getAuthorNickname()));
            fields.put("authorAvatar", nonNull(detail.getAuthorAvatar()));
            fields.put("categoryId", detail.getCategoryId() == null ? "" : String.valueOf(detail.getCategoryId()));
            fields.put("categoryName", nonNull(detail.getCategoryName()));
            fields.put("title", nonNull(detail.getTitle()));
            fields.put("coverUrl", nonNull(detail.getCoverUrl()));
            fields.put("fileUrl", nonNull(detail.getFileUrl()));
            fields.put("type", detail.getType() == null ? "" : String.valueOf(detail.getType()));
            fields.put("duration", String.valueOf(detail.getDuration() != null ? detail.getDuration() : 0.0));
            fields.put("tags", serializeTags(detail.getTags()));
            fields.put("description", nonNull(detail.getDescription()));
            fields.put("status", detail.getStatus() == null ? "" : String.valueOf(detail.getStatus()));
            fields.put("viewCount", String.valueOf(detail.getViewCount() != null ? detail.getViewCount() : 0L));
            fields.put("likeCount", String.valueOf(detail.getLikeCount() != null ? detail.getLikeCount() : 0L));
            fields.put("coinCount", String.valueOf(detail.getCoinCount() != null ? detail.getCoinCount() : 0L));
            fields.put("favoriteCount", String.valueOf(detail.getFavoriteCount() != null ? detail.getFavoriteCount() : 0L));
            fields.put("commentCount", String.valueOf(detail.getCommentCount() != null ? detail.getCommentCount() : 0L));
            fields.put("bulletCount", String.valueOf(detail.getBulletCount() != null ? detail.getBulletCount() : 0L));
            fields.put("createTime", detail.getCreateTime() == null ? "" : detail.getCreateTime().toString());
            fields.put("updateTime", detail.getUpdateTime() == null ? "" : detail.getUpdateTime().toString());

            stringRedisTemplate.opsForHash().putAll(key, fields);
            stringRedisTemplate.expire(key, RedisConstants.VIDEO_DETAIL_CACHE_TTL);
        } catch (RuntimeException | JsonProcessingException ex) {
            log.warn("Failed to write video detail cache key={}, serving DB result directly", key, ex);
        }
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

    private String serializeTags(List<String> tags) throws JsonProcessingException {
        return objectMapper.writeValueAsString(tags == null ? List.of() : tags);
    }

    private static String asString(Object value) {
        return value == null ? "" : value.toString();
    }

    private static String nonNull(String value) {
        return value == null ? "" : value;
    }

    private static Long parseLong(Object value) {
        if (value == null) {
            return null;
        }
        String raw = value.toString().trim();
        return raw.isEmpty() ? null : Long.valueOf(raw);
    }

    private static long parseLongOrZero(Object value) {
        Long parsed = parseLong(value);
        return parsed == null ? 0L : parsed;
    }

    private static Integer parseInteger(Object value) {
        if (value == null) {
            return null;
        }
        String raw = value.toString().trim();
        return raw.isEmpty() ? null : Integer.valueOf(raw);
    }

    private static double parseDoubleOrZero(Object value) {
        if (value == null) {
            return 0.0;
        }
        String raw = value.toString().trim();
        return raw.isEmpty() ? 0.0 : Double.parseDouble(raw);
    }

    private static LocalDateTime parseDateTime(Object value) {
        if (value == null) {
            return null;
        }
        String raw = value.toString().trim();
        return raw.isEmpty() ? null : LocalDateTime.parse(raw);
    }
}
