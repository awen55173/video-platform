package com.mos.upload.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.mos.common.BusinessException;
import com.mos.common.ErrorCode;
import com.mos.common.ThrowUtils;
import com.mos.infra.IdGenerator;
import com.mos.security.CurrentUser;
import com.mos.upload.UploadPolicy;
import com.mos.upload.model.dto.StartUploadRequest;
import com.mos.upload.model.entity.FileRecord;
import com.mos.upload.model.entity.UploadSession;
import com.mos.upload.model.enums.UploadStatus;
import com.mos.upload.model.vo.MergeUploadVO;
import com.mos.upload.model.vo.PresignedChunkUploadVO;
import com.mos.upload.model.vo.UploadProgressVO;
import com.mos.upload.model.vo.UploadSessionVO;
import com.mos.upload.model.vo.UploadUrlsVO;
import com.mos.upload.model.vo.UploadedChunkInfo;
import com.mos.upload.repository.FileRecordMapper;
import com.mos.upload.repository.UploadSessionMapper;
import com.mos.upload.service.UploadObjects;
import com.mos.upload.service.UploadSessions;
import com.mos.user.model.entity.User;
import com.mos.user.repository.UserMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionOperations;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 分片上传会话状态机实现：
 * start 锁定用户行实现配额串行化；merge 采用「短事务抢占 → 事务外合并 → 短事务凭栅栏与租约确认」三段式。
 */
@Slf4j
@Service
public class UploadSessionsImpl implements UploadSessions {

    private final UploadSessionMapper uploadSessionMapper;
    private final FileRecordMapper fileRecordMapper;
    private final UserMapper userMapper;
    private final UploadObjects uploadObjects;
    private final IdGenerator idGenerator;
    private final TransactionOperations transactionOperations;
    private final Clock clock;

    public UploadSessionsImpl(
            UploadSessionMapper uploadSessionMapper,
            FileRecordMapper fileRecordMapper,
            UserMapper userMapper,
            UploadObjects uploadObjects,
            IdGenerator idGenerator,
            TransactionOperations transactionOperations,
            Clock clock) {
        this.uploadSessionMapper = uploadSessionMapper;
        this.fileRecordMapper = fileRecordMapper;
        this.userMapper = userMapper;
        this.uploadObjects = uploadObjects;
        this.idGenerator = idGenerator;
        this.transactionOperations = transactionOperations;
        this.clock = clock;
    }

    @Override
    public UploadSessionVO start(StartUploadRequest request) {
        ThrowUtils.throwIf(request == null, ErrorCode.PARAMS_ERROR, "请求参数不能为空");
        long userId = CurrentUser.requireUserId();
        String fileHash = UploadPolicy.validateFileHash(request.getFileHash());
        long sizeBytes = request.getSizeBytes() == null ? 0L : request.getSizeBytes();
        UploadPolicy.validateFileSize(sizeBytes);
        String fileType = UploadPolicy.normalizeAndValidateFileType(request.getFileType());

        uploadObjects.ensureBucketExists();

        UploadSession session = transactionOperations.execute(status -> {
            User lockedUser = userMapper.selectOne(
                    new LambdaQueryWrapper<User>()
                            .select(User::getUserId)
                            .eq(User::getUserId, userId)
                            .last("FOR UPDATE")
            );
            ThrowUtils.throwIf(lockedUser == null, ErrorCode.NOT_FOUND_ERROR, "用户不存在");

            LocalDateTime now = utcNow();
            UploadSession reusable = findReusableSession(userId, fileHash, sizeBytes, fileType, now);
            if (reusable != null) {
                return reusable;
            }

            long activeCount = uploadSessionMapper.selectCount(
                    new LambdaQueryWrapper<UploadSession>()
                            .eq(UploadSession::getOwnerId, userId)
                            .in(UploadSession::getStatus,
                                    UploadStatus.UPLOADING.name(),
                                    UploadStatus.MERGING.name())
                            .gt(UploadSession::getExpiresAt, now)
            );
            ThrowUtils.throwIf(activeCount >= UploadPolicy.MAX_ACTIVE_SESSIONS_PER_USER,
                    ErrorCode.TOO_MANY_REQUESTS, "同时进行的上传任务已达上限");

            UploadSession created = new UploadSession();
            created.setUploadId(UUID.randomUUID().toString());
            created.setOwnerId(userId);
            created.setFileHash(fileHash);
            created.setSizeBytes(sizeBytes);
            created.setFileType(fileType);
            created.setStatus(UploadStatus.UPLOADING.name());
            created.setFence(0L);
            created.setCreateTime(now);
            created.setUpdateTime(now);
            created.setExpiresAt(now.plus(UploadPolicy.SESSION_TTL));
            int inserted = uploadSessionMapper.insert(created);
            ThrowUtils.throwIf(inserted != 1, ErrorCode.SYSTEM_ERROR, "创建上传会话失败");
            return created;
        });

        ThrowUtils.throwIf(session == null, ErrorCode.SYSTEM_ERROR, "创建上传会话失败");
        return toSessionVO(session);
    }

    @Override
    public UploadUrlsVO getPresignedUrls(String uploadId, int offset, Integer limit) {
        long userId = CurrentUser.requireUserId();
        UploadSession session = requireOwnedSession(uploadId, userId, false);
        requireNotExpired(session, utcNow());
        ThrowUtils.throwIf(!UploadStatus.UPLOADING.name().equals(session.getStatus()),
                ErrorCode.CONFLICT_ERROR, "当前会话状态不允许获取上传地址");

        int totalChunks = UploadPolicy.chunkCount(session.getSizeBytes());
        int effectiveLimit = limit == null ? UploadPolicy.DEFAULT_URL_BATCH_LIMIT : limit;
        List<PresignedChunkUploadVO> urls = uploadObjects.signChunkBatch(
                session.getUploadId(), session.getSizeBytes(), offset, limit);
        return new UploadUrlsVO(session.getUploadId(), totalChunks, offset, effectiveLimit, urls);
    }

    @Override
    public UploadProgressVO getProgress(String uploadId) {
        long userId = CurrentUser.requireUserId();
        UploadSession session = requireOwnedSession(uploadId, userId, false);
        int totalChunks = UploadPolicy.chunkCount(session.getSizeBytes());

        if (UploadStatus.COMPLETE.name().equals(session.getStatus())) {
            List<Integer> allChunks = new ArrayList<>(totalChunks);
            for (int i = 0; i < totalChunks; i++) {
                allChunks.add(i);
            }
            return new UploadProgressVO(
                    session.getUploadId(),
                    session.getStatus(),
                    totalChunks,
                    List.copyOf(allChunks),
                    session.getFileUrl()
            );
        }

        requireNotExpired(session, utcNow());
        List<UploadedChunkInfo> existing = uploadObjects.listChunks(session.getUploadId());
        List<Integer> uploadedChunks = new ArrayList<>(existing.size());
        for (UploadedChunkInfo chunk : existing) {
            if (chunk.chunkIndex() < 0 || chunk.chunkIndex() >= totalChunks) {
                continue;
            }
            long expected = UploadPolicy.expectedChunkSize(session.getSizeBytes(), chunk.chunkIndex());
            if (chunk.sizeBytes() == expected) {
                uploadedChunks.add(chunk.chunkIndex());
            }
        }
        return new UploadProgressVO(
                session.getUploadId(),
                session.getStatus(),
                totalChunks,
                List.copyOf(uploadedChunks),
                session.getFileUrl()
        );
    }

    @Override
    public MergeUploadVO merge(String uploadId) {
        long userId = CurrentUser.requireUserId();

        // 阶段 1：短事务抢占 MERGING 状态并推进栅栏号与租约
        MergeClaim claim = transactionOperations.execute(status -> claimMerge(uploadId, userId));
        ThrowUtils.throwIf(claim == null, ErrorCode.SYSTEM_ERROR, "抢占合并状态失败");
        if (claim.alreadyComplete()) {
            return toMergeVO(claim.session());
        }

        UploadSession session = claim.session();
        long fence = claim.fence();
        String targetObjectName = UploadPolicy.mergedObjectName(
                session.getUploadId(), fence, session.getFileType());

        // 阶段 2：事务外检验分片完整性并执行服务端 compose 合并
        try {
            List<UploadedChunkInfo> existing = uploadObjects.listChunks(session.getUploadId());
            List<UploadedChunkInfo> orderedChunks = verifyAndOrderChunks(session.getSizeBytes(), existing);
            String contentType = UploadPolicy.contentTypeFor(session.getFileType());
            uploadObjects.compose(targetObjectName, orderedChunks, contentType);
        } catch (RuntimeException ex) {
            revertToUploadingQuietly(session.getUploadId(), fence);
            throw ex;
        }

        // 阶段 3：短事务校验栅栏号与租约仍有效后落库 COMPLETE 与 file 表
        // 注意：若提交阶段抛出不确定异常（如 DB 提交后断网），绝不立刻删除目标对象，由后台按前缀兜底清理
        String fileUrl = UploadPolicy.mediaUrl(targetObjectName);
        boolean committed = Boolean.TRUE.equals(transactionOperations.execute(
                status -> finalizeMerge(session, fence, fileUrl)));

        if (!committed) {
            removeObjectQuietly(targetObjectName);
            throw new BusinessException(ErrorCode.CONFLICT_ERROR, "合并租约已失效，请重试");
        }

        return new MergeUploadVO(
                session.getUploadId(),
                UploadStatus.COMPLETE.name(),
                fileUrl,
                session.getSizeBytes(),
                session.getFileType()
        );
    }

    private UploadSession findReusableSession(
            long userId, String fileHash, long sizeBytes, String fileType, LocalDateTime now) {
        List<UploadSession> candidates = uploadSessionMapper.selectList(
                new LambdaQueryWrapper<UploadSession>()
                        .eq(UploadSession::getOwnerId, userId)
                        .eq(UploadSession::getFileHash, fileHash)
                        .eq(UploadSession::getSizeBytes, sizeBytes)
                        .eq(UploadSession::getFileType, fileType)
                        .gt(UploadSession::getExpiresAt, now)
                        .orderByDesc(UploadSession::getCreateTime)
        );
        return candidates.stream()
                .min(Comparator.comparingInt((UploadSession s) -> reusePriority(s.getStatus())))
                .orElse(null);
    }

    private int reusePriority(String status) {
        if (UploadStatus.COMPLETE.name().equals(status)) {
            return 0;
        }
        if (UploadStatus.MERGING.name().equals(status)) {
            return 1;
        }
        return 2;
    }

    private MergeClaim claimMerge(String uploadId, long userId) {
        UploadSession session = requireOwnedSession(uploadId, userId, true);
        if (UploadStatus.COMPLETE.name().equals(session.getStatus())) {
            return MergeClaim.alreadyComplete(session);
        }

        LocalDateTime now = utcNow();
        requireNotExpired(session, now);

        if (UploadStatus.MERGING.name().equals(session.getStatus())
                && session.getLeaseUntil() != null
                && session.getLeaseUntil().isAfter(now)) {
            throw new BusinessException(ErrorCode.CONFLICT_ERROR, "文件正在合并中，请勿重复提交");
        }

        long currentFence = session.getFence() == null ? 0L : session.getFence();
        long newFence = currentFence + 1L;
        LocalDateTime leaseUntil = now.plus(UploadPolicy.MERGE_LEASE_TTL);
        int updated = uploadSessionMapper.update(null,
                new LambdaUpdateWrapper<UploadSession>()
                        .eq(UploadSession::getUploadId, session.getUploadId())
                        .set(UploadSession::getStatus, UploadStatus.MERGING.name())
                        .set(UploadSession::getFence, newFence)
                        .set(UploadSession::getLeaseUntil, leaseUntil)
                        .set(UploadSession::getUpdateTime, now)
        );
        ThrowUtils.throwIf(updated != 1, ErrorCode.SYSTEM_ERROR, "抢占合并状态失败");
        return MergeClaim.acquired(session, newFence);
    }

    private boolean finalizeMerge(UploadSession session, long expectedFence, String fileUrl) {
        UploadSession latest = selectSessionByIdForUpdate(session.getUploadId());
        LocalDateTime commitNow = utcNow();
        if (latest == null
                || !UploadStatus.MERGING.name().equals(latest.getStatus())
                || !Long.valueOf(expectedFence).equals(latest.getFence())
                || latest.getLeaseUntil() == null
                || !latest.getLeaseUntil().isAfter(commitNow)) {
            return false;
        }

        int updated = uploadSessionMapper.update(null,
                new LambdaUpdateWrapper<UploadSession>()
                        .eq(UploadSession::getUploadId, session.getUploadId())
                        .eq(UploadSession::getStatus, UploadStatus.MERGING.name())
                        .eq(UploadSession::getFence, expectedFence)
                        .set(UploadSession::getStatus, UploadStatus.COMPLETE.name())
                        .set(UploadSession::getLeaseUntil, null)
                        .set(UploadSession::getFileUrl, fileUrl)
                        .set(UploadSession::getUpdateTime, commitNow)
        );
        if (updated != 1) {
            return false;
        }

        FileRecord fileRecord = new FileRecord();
        fileRecord.setFileId(idGenerator.nextId());
        fileRecord.setFileHash(session.getFileHash());
        fileRecord.setSizeBytes(session.getSizeBytes());
        fileRecord.setFileUrl(fileUrl);
        fileRecord.setCreateTime(commitNow);
        fileRecord.setUpdateTime(commitNow);
        fileRecord.setIsDelete(0);
        int inserted = fileRecordMapper.insert(fileRecord);
        ThrowUtils.throwIf(inserted != 1, ErrorCode.SYSTEM_ERROR, "保存文件记录失败");
        return true;
    }

    private List<UploadedChunkInfo> verifyAndOrderChunks(long fileSizeBytes, List<UploadedChunkInfo> existing) {
        int totalChunks = UploadPolicy.chunkCount(fileSizeBytes);
        Map<Integer, UploadedChunkInfo> chunkByIndex = new HashMap<>(existing.size());
        for (UploadedChunkInfo chunk : existing) {
            chunkByIndex.put(chunk.chunkIndex(), chunk);
        }

        List<UploadedChunkInfo> ordered = new ArrayList<>(totalChunks);
        for (int index = 0; index < totalChunks; index++) {
            UploadedChunkInfo chunk = chunkByIndex.get(index);
            ThrowUtils.throwIf(chunk == null, ErrorCode.PARAMS_ERROR, "分片尚未上传完整，缺少分片 " + index);
            long expectedSize = UploadPolicy.expectedChunkSize(fileSizeBytes, index);
            ThrowUtils.throwIf(chunk.sizeBytes() != expectedSize,
                    ErrorCode.PARAMS_ERROR, "分片 " + index + " 大小不匹配");
            ordered.add(chunk);
        }
        return ordered;
    }

    private void revertToUploadingQuietly(String uploadId, long expectedFence) {
        try {
            transactionOperations.executeWithoutResult(status -> uploadSessionMapper.update(null,
                    new LambdaUpdateWrapper<UploadSession>()
                            .eq(UploadSession::getUploadId, uploadId)
                            .eq(UploadSession::getStatus, UploadStatus.MERGING.name())
                            .eq(UploadSession::getFence, expectedFence)
                            .set(UploadSession::getStatus, UploadStatus.UPLOADING.name())
                            .set(UploadSession::getLeaseUntil, null)
                            .set(UploadSession::getUpdateTime, utcNow())
            ));
        } catch (Exception ex) {
            log.warn("Failed to revert upload session {} (fence={}) back to UPLOADING", uploadId, expectedFence, ex);
        }
    }

    private void removeObjectQuietly(String objectKey) {
        try {
            uploadObjects.removeObject(objectKey);
        } catch (Exception ex) {
            log.warn("Failed to remove orphan composed object {}", objectKey, ex);
        }
    }

    private UploadSession selectSessionByIdForUpdate(String uploadId) {
        return uploadSessionMapper.selectOne(
                new LambdaQueryWrapper<UploadSession>()
                        .eq(UploadSession::getUploadId, uploadId)
                        .last("FOR UPDATE")
        );
    }

    private UploadSession requireOwnedSession(String uploadId, long userId, boolean forUpdate) {
        ThrowUtils.throwIf(uploadId == null || uploadId.isBlank(), ErrorCode.PARAMS_ERROR, "上传会话 ID 不能为空");
        String trimmedId = uploadId.trim();
        UploadSession session = forUpdate
                ? selectSessionByIdForUpdate(trimmedId)
                : uploadSessionMapper.selectById(trimmedId);
        ThrowUtils.throwIf(session == null, ErrorCode.NOT_FOUND_ERROR, "上传会话不存在");
        ThrowUtils.throwIf(!Long.valueOf(userId).equals(session.getOwnerId()),
                ErrorCode.NO_AUTH_ERROR, "无权操作该上传会话");
        return session;
    }

    private void requireNotExpired(UploadSession session, LocalDateTime now) {
        ThrowUtils.throwIf(session.getExpiresAt() == null || !session.getExpiresAt().isAfter(now),
                ErrorCode.CONFLICT_ERROR, "上传会话已过期");
    }

    private LocalDateTime utcNow() {
        return LocalDateTime.now(clock.withZone(ZoneOffset.UTC));
    }

    private UploadSessionVO toSessionVO(UploadSession session) {
        return new UploadSessionVO(
                session.getUploadId(),
                session.getStatus(),
                UploadPolicy.chunkCount(session.getSizeBytes()),
                UploadPolicy.CHUNK_SIZE_BYTES,
                session.getSizeBytes(),
                session.getFileType(),
                session.getFileUrl(),
                session.getExpiresAt()
        );
    }

    private MergeUploadVO toMergeVO(UploadSession session) {
        return new MergeUploadVO(
                session.getUploadId(),
                session.getStatus(),
                session.getFileUrl(),
                session.getSizeBytes(),
                session.getFileType()
        );
    }

    private record MergeClaim(boolean alreadyComplete, UploadSession session, long fence) {

        static MergeClaim alreadyComplete(UploadSession session) {
            return new MergeClaim(true, session, session.getFence() == null ? 0L : session.getFence());
        }

        static MergeClaim acquired(UploadSession session, long newFence) {
            return new MergeClaim(false, session, newFence);
        }
    }
}
