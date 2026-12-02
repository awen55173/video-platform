package com.mos.video.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mos.common.BusinessException;
import com.mos.common.ErrorCode;
import com.mos.common.ThrowUtils;
import com.mos.infra.IdGenerator;
import com.mos.security.CurrentUser;
import com.mos.upload.UploadPolicy;
import com.mos.upload.model.entity.UploadSession;
import com.mos.upload.model.enums.UploadStatus;
import com.mos.upload.repository.UploadSessionMapper;
import com.mos.upload.service.UploadObjects;
import com.mos.user.model.entity.UserStats;
import com.mos.user.repository.UserStatsMapper;
import com.mos.video.model.dto.VideoSubmitRequest;
import com.mos.video.model.entity.Category;
import com.mos.video.model.entity.Video;
import com.mos.video.model.entity.VideoStats;
import com.mos.video.model.enums.VideoStatus;
import com.mos.video.model.vo.VideoSubmitVO;
import com.mos.video.repository.CategoryMapper;
import com.mos.video.repository.VideoMapper;
import com.mos.video.repository.VideoStatsMapper;
import com.mos.video.service.VideoSubmitService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 视频投稿服务实现：校验上传归属（属于当前用户且已 COMPLETE）与封面图魔数，事务外上传封面，短事务写库。
 */
@Slf4j
@Service
public class VideoSubmitServiceImpl implements VideoSubmitService {

    private static final int MAX_TITLE_LENGTH = 255;
    private static final int MAX_FILE_URL_LENGTH = 2048;
    private static final int MAX_DESCRIPTION_LENGTH = 4096;
    private static final int MAX_TAG_COUNT = 10;
    private static final int MAX_TAG_LENGTH = 32;
    private static final TypeReference<List<String>> TAG_LIST_TYPE = new TypeReference<>() {
    };

    private final VideoMapper videoMapper;
    private final VideoStatsMapper videoStatsMapper;
    private final CategoryMapper categoryMapper;
    private final UserStatsMapper userStatsMapper;
    private final UploadSessionMapper uploadSessionMapper;
    private final UploadObjects uploadObjects;
    private final IdGenerator idGenerator;
    private final TransactionOperations transactionOperations;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    public VideoSubmitServiceImpl(
            VideoMapper videoMapper,
            VideoStatsMapper videoStatsMapper,
            CategoryMapper categoryMapper,
            UserStatsMapper userStatsMapper,
            UploadSessionMapper uploadSessionMapper,
            UploadObjects uploadObjects,
            IdGenerator idGenerator,
            TransactionOperations transactionOperations,
            ObjectMapper objectMapper,
            Clock clock) {
        this.videoMapper = videoMapper;
        this.videoStatsMapper = videoStatsMapper;
        this.categoryMapper = categoryMapper;
        this.userStatsMapper = userStatsMapper;
        this.uploadSessionMapper = uploadSessionMapper;
        this.uploadObjects = uploadObjects;
        this.idGenerator = idGenerator;
        this.transactionOperations = transactionOperations;
        this.objectMapper = objectMapper;
        this.clock = clock;
    }

    @Override
    public VideoSubmitVO submitVideo(VideoSubmitRequest request, MultipartFile cover) {
        ThrowUtils.throwIf(request == null, ErrorCode.PARAMS_ERROR, "投稿参数不能为空");
        long userId = CurrentUser.requireUserId();

        String fileUrl = normalizeRequiredText(request.getFileUrl(), MAX_FILE_URL_LENGTH, "视频文件地址");
        String title = normalizeRequiredText(request.getTitle(), MAX_TITLE_LENGTH, "视频标题");
        Integer categoryId = request.getCategoryId();
        ThrowUtils.throwIf(categoryId == null || categoryId <= 0, ErrorCode.PARAMS_ERROR, "分区ID不合法");
        String description = normalizeOptionalText(request.getDescription(), MAX_DESCRIPTION_LENGTH, "视频简介");
        int type = normalizeVideoType(request.getType());
        double duration = normalizeDuration(request.getDuration());
        String tagsJson = serializeTags(request.getTags());

        CoverPayload coverPayload = readAndValidateCover(cover);

        // 事务外预检：在上传封面到对象存储前先拦截不存在分区、无归属或已被清理的视频文件
        requireValidCategory(categoryId);
        requireOwnedCompletedUpload(userId, fileUrl, false);

        String coverObjectName = null;
        String coverUrl = "";
        if (coverPayload != null) {
            coverObjectName = UploadPolicy.coverObjectName(
                    String.valueOf(idGenerator.nextId()), coverPayload.imageType().extension());
            uploadObjects.ensureBucketExists();
            uploadObjects.putObject(coverObjectName, coverPayload.bytes(), coverPayload.imageType().contentType());
            coverUrl = UploadPolicy.mediaUrl(coverObjectName);
        }

        final String finalCoverUrl = coverUrl;
        final String uploadedCoverObject = coverObjectName;
        try {
            VideoSubmitVO result = transactionOperations.execute(status -> {
                requireValidCategory(categoryId);
                requireOwnedCompletedUpload(userId, fileUrl, true);

                LocalDateTime now = LocalDateTime.now(clock.withZone(ZoneOffset.UTC));
                long videoId = idGenerator.nextId();

                Video video = new Video();
                video.setVideoId(videoId);
                video.setUserId(userId);
                video.setCategoryId(categoryId);
                video.setTitle(title);
                video.setCoverUrl(finalCoverUrl);
                video.setFileUrl(fileUrl);
                video.setType(type);
                video.setDuration(duration);
                video.setTags(tagsJson);
                video.setDescription(description);
                video.setStatus(VideoStatus.PUBLISHED.getCode());
                video.setCreateTime(now);
                video.setUpdateTime(now);
                video.setIsDelete(0);
                int videoInserted = videoMapper.insert(video);
                ThrowUtils.throwIf(videoInserted != 1, ErrorCode.SYSTEM_ERROR, "保存视频记录失败");

                VideoStats stats = new VideoStats();
                stats.setVideoId(videoId);
                stats.setViewCount(0L);
                stats.setLikeCount(0L);
                stats.setCoinCount(0L);
                stats.setFavoriteCount(0L);
                stats.setCommentCount(0L);
                stats.setBulletCount(0L);
                stats.setBulletRevision(0L);
                stats.setCreateTime(now);
                stats.setUpdateTime(now);
                stats.setIsDelete(0);
                int statsInserted = videoStatsMapper.insert(stats);
                ThrowUtils.throwIf(statsInserted != 1, ErrorCode.SYSTEM_ERROR, "初始化视频统计失败");

                int updatedUserStats = userStatsMapper.update(null,
                        new LambdaUpdateWrapper<UserStats>()
                                .eq(UserStats::getUserId, userId)
                                .setSql("video_count = video_count + 1")
                                .set(UserStats::getUpdateTime, now)
                );
                ThrowUtils.throwIf(updatedUserStats != 1, ErrorCode.SYSTEM_ERROR, "更新用户投稿数失败");

                return new VideoSubmitVO(
                        videoId,
                        title,
                        fileUrl,
                        finalCoverUrl,
                        VideoStatus.PUBLISHED.getCode(),
                        now
                );
            });
            ThrowUtils.throwIf(result == null, ErrorCode.SYSTEM_ERROR, "视频投稿失败");
            return result;
        } catch (RuntimeException ex) {
            if (uploadedCoverObject != null) {
                removeObjectQuietly(uploadedCoverObject);
            }
            throw ex;
        }
    }

    private void requireValidCategory(Integer categoryId) {
        Category category = categoryMapper.selectById(categoryId);
        ThrowUtils.throwIf(category == null, ErrorCode.PARAMS_ERROR, "视频分区不存在");
    }

    private void requireOwnedCompletedUpload(long userId, String fileUrl, boolean forUpdate) {
        LambdaQueryWrapper<UploadSession> wrapper = new LambdaQueryWrapper<UploadSession>()
                .eq(UploadSession::getOwnerId, userId)
                .eq(UploadSession::getFileUrl, fileUrl)
                .eq(UploadSession::getStatus, UploadStatus.COMPLETE.name())
                .isNull(UploadSession::getCleanedAt);
        boolean ownedCompleted;
        if (forUpdate) {
            // 事务内对目标会话行加排他锁，防止与后台清理任务并发删掉仍待投稿的文件
            UploadSession locked = uploadSessionMapper.selectOne(
                    wrapper.select(UploadSession::getUploadId).last("LIMIT 1 FOR UPDATE"));
            ownedCompleted = locked != null;
        } else {
            ownedCompleted = uploadSessionMapper.exists(wrapper);
        }
        ThrowUtils.throwIf(!ownedCompleted, ErrorCode.NO_AUTH_ERROR, "无权使用该视频文件或文件尚未合并完成");
    }

    private CoverPayload readAndValidateCover(MultipartFile cover) {
        if (cover == null) {
            return null;
        }
        ThrowUtils.throwIf(cover.isEmpty(), ErrorCode.PARAMS_ERROR, "封面图片不能为空");
        ThrowUtils.throwIf(cover.getSize() > UploadPolicy.MAX_COVER_SIZE_BYTES,
                ErrorCode.PARAMS_ERROR, "封面图片大小不能超过 1MB");
        byte[] bytes;
        try {
            bytes = cover.getBytes();
        } catch (IOException ex) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "读取封面图片失败");
        }
        UploadPolicy.DetectedImageType imageType = UploadPolicy.detectAndValidateCoverImage(bytes);
        return new CoverPayload(bytes, imageType);
    }

    private String normalizeRequiredText(String raw, int maxLength, String label) {
        ThrowUtils.throwIf(raw == null || raw.isBlank(), ErrorCode.PARAMS_ERROR, label + "不能为空");
        String trimmed = raw.trim();
        ThrowUtils.throwIf(trimmed.length() > maxLength,
                ErrorCode.PARAMS_ERROR, label + "长度不能超过 " + maxLength + " 个字符");
        return trimmed;
    }

    private String normalizeOptionalText(String raw, int maxLength, String label) {
        if (raw == null) {
            return "";
        }
        String trimmed = raw.trim();
        ThrowUtils.throwIf(trimmed.length() > maxLength,
                ErrorCode.PARAMS_ERROR, label + "长度不能超过 " + maxLength + " 个字符");
        return trimmed;
    }

    private int normalizeVideoType(Integer rawType) {
        int type = rawType == null ? 0 : rawType;
        ThrowUtils.throwIf(type != 0 && type != 1, ErrorCode.PARAMS_ERROR, "视频类型非法");
        return type;
    }

    private double normalizeDuration(Double rawDuration) {
        double duration = rawDuration == null ? 0.0 : rawDuration;
        ThrowUtils.throwIf(!Double.isFinite(duration) || duration < 0,
                ErrorCode.PARAMS_ERROR, "视频时长非法");
        return duration;
    }

    private String serializeTags(List<String> rawTags) {
        List<String> flattened = expandTagInputs(rawTags);
        Set<String> deduplicated = new LinkedHashSet<>();
        for (String tag : flattened) {
            if (tag == null || tag.isBlank()) {
                continue;
            }
            String trimmed = tag.trim();
            ThrowUtils.throwIf(trimmed.length() > MAX_TAG_LENGTH,
                    ErrorCode.PARAMS_ERROR, "单个标签长度不能超过 " + MAX_TAG_LENGTH + " 个字符");
            deduplicated.add(trimmed);
            ThrowUtils.throwIf(deduplicated.size() > MAX_TAG_COUNT,
                    ErrorCode.PARAMS_ERROR, "标签数量不能超过 " + MAX_TAG_COUNT + " 个");
        }
        try {
            return objectMapper.writeValueAsString(new ArrayList<>(deduplicated));
        } catch (JsonProcessingException ex) {
            throw new BusinessException(ErrorCode.SYSTEM_ERROR, "标签序列化失败");
        }
    }

    private List<String> expandTagInputs(List<String> rawTags) {
        if (rawTags == null || rawTags.isEmpty()) {
            return List.of();
        }
        if (rawTags.size() == 1) {
            String single = rawTags.get(0);
            if (single != null) {
                String trimmed = single.trim();
                if (trimmed.startsWith("[") && trimmed.endsWith("]")) {
                    try {
                        List<String> parsed = objectMapper.readValue(trimmed, TAG_LIST_TYPE);
                        return parsed == null ? List.of() : parsed;
                    } catch (JsonProcessingException ex) {
                        throw new BusinessException(ErrorCode.PARAMS_ERROR, "标签 JSON 格式非法");
                    }
                }
            }
        }
        return rawTags;
    }

    private void removeObjectQuietly(String objectKey) {
        try {
            uploadObjects.removeObject(objectKey);
        } catch (Exception ex) {
            log.warn("Failed to remove orphan cover object {}", objectKey, ex);
        }
    }

    private record CoverPayload(byte[] bytes, UploadPolicy.DetectedImageType imageType) {
    }
}
