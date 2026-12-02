package com.mos.upload.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.mos.media.MediaPolicy;
import com.mos.upload.UploadPolicy;
import com.mos.upload.model.entity.UploadSession;
import com.mos.upload.model.vo.UploadedChunkInfo;
import com.mos.upload.repository.UploadSessionMapper;
import com.mos.upload.service.UploadCleanupService;
import com.mos.upload.service.UploadObjects;
import com.mos.video.model.entity.Video;
import com.mos.video.repository.VideoMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;

/**
 * 过期分片上传会话清理服务：小批量异步清理超过宽限期的分片与未引用合并产物，记录 cleaned_at 失败可重试。
 */
@Slf4j
@Service
public class UploadCleanupServiceImpl implements UploadCleanupService {

    private static final String MEDIA_PREFIX = "/media/";

    private final UploadSessionMapper uploadSessionMapper;
    private final VideoMapper videoMapper;
    private final UploadObjects uploadObjects;
    private final Clock clock;

    public UploadCleanupServiceImpl(
            UploadSessionMapper uploadSessionMapper,
            VideoMapper videoMapper,
            UploadObjects uploadObjects,
            Clock clock) {
        this.uploadSessionMapper = uploadSessionMapper;
        this.videoMapper = videoMapper;
        this.uploadObjects = uploadObjects;
        this.clock = clock;
    }

    @Override
    public int cleanupExpiredSessions() {
        LocalDateTime now = utcNow();
        LocalDateTime cutoff = now.minus(UploadPolicy.CLEANUP_GRACE_PERIOD);

        List<UploadSession> candidates = uploadSessionMapper.selectList(
                new LambdaQueryWrapper<UploadSession>()
                        .isNull(UploadSession::getCleanedAt)
                        .le(UploadSession::getExpiresAt, cutoff)
                        .and(w -> w.isNull(UploadSession::getLeaseUntil)
                                .or()
                                .le(UploadSession::getLeaseUntil, cutoff))
                        .orderByAsc(UploadSession::getExpiresAt)
                        .last("LIMIT " + UploadPolicy.CLEANUP_BATCH_SIZE)
        );
        if (candidates == null || candidates.isEmpty()) {
            return 0;
        }

        int cleanedCount = 0;
        for (UploadSession session : candidates) {
            if (cleanSingleSession(session)) {
                cleanedCount += 1;
            }
        }
        return cleanedCount;
    }

    private boolean cleanSingleSession(UploadSession session) {
        String uploadId = session.getUploadId();
        try {
            List<UploadedChunkInfo> chunks = uploadObjects.listChunks(uploadId);
            for (UploadedChunkInfo chunk : chunks) {
                uploadObjects.removeObject(chunk.objectKey());
            }

            removeOrphanMergedObjects(uploadId, session.getFileUrl());

            LocalDateTime cleanedNow = utcNow();
            int updated = uploadSessionMapper.update(null,
                    new LambdaUpdateWrapper<UploadSession>()
                            .eq(UploadSession::getUploadId, uploadId)
                            .isNull(UploadSession::getCleanedAt)
                            .set(UploadSession::getCleanedAt, cleanedNow)
                            .set(UploadSession::getUpdateTime, cleanedNow)
            );
            return updated == 1;
        } catch (Exception ex) {
            log.warn("Failed to cleanup expired upload session {}, will retry later", uploadId, ex);
            return false;
        }
    }

    private void removeOrphanMergedObjects(String uploadId, String fileUrl) {
        String preservedObjectName = null;
        if (fileUrl != null && fileUrl.startsWith(MEDIA_PREFIX)) {
            boolean referenced = videoMapper.exists(
                    new LambdaQueryWrapper<Video>().eq(Video::getFileUrl, fileUrl));
            if (referenced) {
                preservedObjectName = fileUrl.substring(MEDIA_PREFIX.length());
            }
        }

        List<String> mergedKeys = uploadObjects.listObjectKeysByPrefix(UploadPolicy.mergedObjectPrefix(uploadId));
        for (String objectKey : mergedKeys) {
            if (preservedObjectName != null && preservedObjectName.equals(objectKey)) {
                continue;
            }
            if (MediaPolicy.isValidObjectName(objectKey)) {
                uploadObjects.removeObject(objectKey);
            }
        }
    }

    private LocalDateTime utcNow() {
        return LocalDateTime.now(clock.withZone(ZoneOffset.UTC));
    }
}
