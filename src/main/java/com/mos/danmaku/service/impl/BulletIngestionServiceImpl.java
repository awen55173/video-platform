package com.mos.danmaku.service.impl;

import com.mos.common.BusinessException;
import com.mos.common.ErrorCode;
import com.mos.common.ThrowUtils;
import com.mos.danmaku.gateway.DanmakuProtocol;
import com.mos.danmaku.model.event.DanmakuEvent;
import com.mos.danmaku.service.BulletIngestionService;
import com.mos.danmaku.service.BulletPayloadHasher;
import com.mos.video.model.enums.VideoStatus;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.BatchPreparedStatementSetter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * 基于 JdbcTemplate 的弹幕批量幂等入库实现：升序锁视频行防死锁、墓碑防复活、批内/库内幂等去重与计数递增
 */
@Slf4j
@Service
public class BulletIngestionServiceImpl implements BulletIngestionService {

    private final JdbcTemplate jdbcTemplate;

    public BulletIngestionServiceImpl(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public BatchPersistResult persistBatch(List<DanmakuEvent> events) {
        return doPersistBatch(events);
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW, rollbackFor = Exception.class)
    public BatchPersistResult persistSingleInNewTransaction(DanmakuEvent event) {
        ThrowUtils.throwIf(event == null, ErrorCode.PARAMS_ERROR, "弹幕事件不能为空");
        return doPersistBatch(List.of(event));
    }

    private BatchPersistResult doPersistBatch(List<DanmakuEvent> events) {
        List<NormalizedBullet> normalized = normalizeAndValidateBatch(events);

        Map<Long, NormalizedBullet> deduped = new LinkedHashMap<>();
        int skippedDuplicateInBatch = deduplicateInBatch(normalized, deduped);

        Set<Long> sortedVideoIds = new TreeSet<>();
        for (NormalizedBullet item : deduped.values()) {
            sortedVideoIds.add(item.videoId());
        }
        // 按主键升序逐行加记录锁，避免范围/间隙锁并保留状态供新入库弹幕校验
        Map<Long, VideoLockRow> lockedVideos = lockVideosAscending(sortedVideoIds);

        List<NormalizedBullet> toInsert = new ArrayList<>();
        int[] skipCounts = filterAgainstExistingAndTombstones(deduped, toInsert);
        int skippedExistingInDb = skipCounts[0];
        int skippedTombstone = skipCounts[1];

        if (toInsert.isEmpty()) {
            return new BatchPersistResult(
                    events.size(),
                    0,
                    skippedDuplicateInBatch,
                    skippedExistingInDb,
                    skippedTombstone
            );
        }

        // 仅对真正需要新入库的弹幕校验视频处于已发布状态，避免视频下架后旧消息重投被误判为毒丸
        verifyPublishedVideosForInsert(toInsert, lockedVideos);
        verifyUsersExist(toInsert);
        batchInsertBullets(toInsert);
        incrementVideoBulletStats(toInsert);

        return new BatchPersistResult(
                events.size(),
                toInsert.size(),
                skippedDuplicateInBatch,
                skippedExistingInDb,
                skippedTombstone
        );
    }

    private List<NormalizedBullet> normalizeAndValidateBatch(List<DanmakuEvent> events) {
        ThrowUtils.throwIf(events == null || events.isEmpty(), ErrorCode.PARAMS_ERROR, "弹幕批次不能为空");
        ThrowUtils.throwIf(events.size() > MAX_BATCH_SIZE,
                ErrorCode.PARAMS_ERROR, "单批弹幕数量不能超过 " + MAX_BATCH_SIZE + " 条");

        List<NormalizedBullet> result = new ArrayList<>(events.size());
        for (DanmakuEvent event : events) {
            ThrowUtils.throwIf(event == null, ErrorCode.PARAMS_ERROR, "批次中存在空弹幕事件");
            ThrowUtils.throwIf(event.bulletId() <= 0, ErrorCode.PARAMS_ERROR, "弹幕ID必须大于 0");
            ThrowUtils.throwIf(event.videoId() <= 0, ErrorCode.PARAMS_ERROR, "视频ID必须大于 0");
            ThrowUtils.throwIf(event.userId() <= 0, ErrorCode.PARAMS_ERROR, "用户ID必须大于 0");
            ThrowUtils.throwIf(event.createdAt() == null, ErrorCode.PARAMS_ERROR, "弹幕创建时间不能为空");

            String content = event.content() == null ? "" : event.content().trim();
            ThrowUtils.throwIf(content.isEmpty(), ErrorCode.PARAMS_ERROR, "弹幕内容不能为空");
            ThrowUtils.throwIf(content.length() > DanmakuProtocol.MAX_CONTENT_LENGTH,
                    ErrorCode.PARAMS_ERROR, "弹幕内容长度不能超过 " + DanmakuProtocol.MAX_CONTENT_LENGTH + " 个字符");

            double rawTime = event.playbackTime();
            ThrowUtils.throwIf(!Double.isFinite(rawTime) || rawTime < 0,
                    ErrorCode.PARAMS_ERROR, "弹幕播放时间点不合法");
            double normalizedTime = rawTime == 0.0 ? 0.0 : rawTime;

            Optional<String> normalizedColorOpt = DanmakuProtocol.normalizeColor(event.color());
            ThrowUtils.throwIf(normalizedColorOpt.isEmpty(), ErrorCode.PARAMS_ERROR, "弹幕颜色格式必须为 #RRGGBB");
            String color = normalizedColorOpt.get();

            String payloadHash = BulletPayloadHasher.sha256Hex(
                    event.videoId(), event.userId(), content, color, normalizedTime);

            result.add(new NormalizedBullet(
                    event.bulletId(),
                    event.videoId(),
                    event.userId(),
                    content,
                    color,
                    normalizedTime,
                    event.createdAt(),
                    payloadHash
            ));
        }
        return result;
    }

    private int deduplicateInBatch(List<NormalizedBullet> normalized, Map<Long, NormalizedBullet> deduped) {
        int skipped = 0;
        for (NormalizedBullet item : normalized) {
            NormalizedBullet existing = deduped.get(item.bulletId());
            if (existing == null) {
                deduped.put(item.bulletId(), item);
            } else if (existing.payloadHash().equals(item.payloadHash())) {
                skipped++;
            } else {
                throw new BusinessException(ErrorCode.CONFLICT_ERROR,
                        "批次内弹幕ID冲突: bulletId=" + item.bulletId());
            }
        }
        return skipped;
    }

    /**
     * 按主键升序逐行锁定涉及的视频行，使用等值主键锁避免间隙锁及多视频加锁死锁
     */
    private Map<Long, VideoLockRow> lockVideosAscending(Set<Long> sortedVideoIds) {
        String sql = "SELECT status, is_delete FROM video WHERE video_id = ? FOR UPDATE";
        Map<Long, VideoLockRow> lockedRows = new HashMap<>();
        for (Long videoId : sortedVideoIds) {
            jdbcTemplate.query(sql, rs -> {
                lockedRows.put(videoId, new VideoLockRow(rs.getInt("status"), rs.getInt("is_delete")));
            }, videoId);
        }
        return lockedRows;
    }

    /**
     * 校验待新入库弹幕所属视频均存在、未删除且处于已发布状态
     */
    private void verifyPublishedVideosForInsert(
            List<NormalizedBullet> toInsert,
            Map<Long, VideoLockRow> lockedVideos) {
        Set<Long> checkedVideoIds = new HashSet<>();
        for (NormalizedBullet item : toInsert) {
            if (!checkedVideoIds.add(item.videoId())) {
                continue;
            }
            VideoLockRow row = lockedVideos.get(item.videoId());
            if (row == null || row.isDelete() != 0 || !VideoStatus.isPublished(row.status())) {
                throw new BusinessException(ErrorCode.NOT_FOUND_ERROR, "视频不存在或未发布: videoId=" + item.videoId());
            }
        }
    }

    /**
     * 过滤掉已存在的弹幕与墓碑记录，返回需要插入的弹幕列表，并返回跳过的数量
     */
    private int[] filterAgainstExistingAndTombstones(
            Map<Long, NormalizedBullet> deduped,
            List<NormalizedBullet> toInsert) {
        Set<Long> bulletIds = deduped.keySet();
        String placeholders = String.join(",", Collections.nCopies(bulletIds.size(), "?"));

        String tombstoneSql = "SELECT bullet_id, video_id, user_id, payload_hash FROM deleted_bullet WHERE bullet_id IN ("
                + placeholders + ")";
        Map<Long, TombstoneRow> tombstones = new HashMap<>();
        jdbcTemplate.query(tombstoneSql, ps -> setLongParams(ps, bulletIds), rs -> {
            long bulletId = rs.getLong("bullet_id");
            long videoId = rs.getLong("video_id");
            long userId = rs.getLong("user_id");
            String payloadHash = rs.getString("payload_hash");
            tombstones.put(bulletId, new TombstoneRow(videoId, userId, payloadHash));
        });

        String existingSql = "SELECT bullet_id, video_id, user_id, content, color, playback_time FROM bullet WHERE bullet_id IN ("
                + placeholders + ")";
        Map<Long, String> existingHashes = new HashMap<>();
        jdbcTemplate.query(existingSql, ps -> setLongParams(ps, bulletIds), rs -> {
            long bulletId = rs.getLong("bullet_id");
            long videoId = rs.getLong("video_id");
            long userId = rs.getLong("user_id");
            String content = rs.getString("content");
            String color = rs.getString("color");
            double playbackTime = rs.getDouble("playback_time");
            existingHashes.put(bulletId, BulletPayloadHasher.sha256Hex(videoId, userId, content, color, playbackTime));
        });

        int skippedExisting = 0;
        int skippedTombstone = 0;
        for (NormalizedBullet item : deduped.values()) {
            String existingHash = existingHashes.get(item.bulletId());
            if (existingHash != null) {
                if (!existingHash.equals(item.payloadHash())) {
                    throw new BusinessException(ErrorCode.CONFLICT_ERROR,
                            "弹幕ID冲突(与已入库内容不一致): bulletId=" + item.bulletId());
                }
                skippedExisting++;
                continue;
            }

            TombstoneRow tombstone = tombstones.get(item.bulletId());
            if (tombstone != null) {
                boolean matches = tombstone.videoId() == item.videoId()
                        && tombstone.userId() == item.userId()
                        && tombstone.payloadHash() != null
                        && tombstone.payloadHash().equalsIgnoreCase(item.payloadHash());
                if (!matches) {
                    throw new BusinessException(ErrorCode.CONFLICT_ERROR,
                            "弹幕ID冲突(与已删除墓碑不一致): bulletId=" + item.bulletId());
                }
                skippedTombstone++;
                continue;
            }

            toInsert.add(item);
        }
        return new int[]{skippedExisting, skippedTombstone};
    }

    private void verifyUsersExist(List<NormalizedBullet> toInsert) {
        Set<Long> sortedUserIds = new TreeSet<>();
        for (NormalizedBullet item : toInsert) {
            sortedUserIds.add(item.userId());
        }
        String placeholders = String.join(",", Collections.nCopies(sortedUserIds.size(), "?"));
        String sql = "SELECT user_id FROM `user` WHERE user_id IN (" + placeholders + ") AND is_delete = 0";

        Set<Long> foundUserIds = new HashSet<>();
        jdbcTemplate.query(sql, ps -> setLongParams(ps, sortedUserIds), rs -> {
            foundUserIds.add(rs.getLong("user_id"));
        });

        for (Long userId : sortedUserIds) {
            if (!foundUserIds.contains(userId)) {
                throw new BusinessException(ErrorCode.NOT_FOUND_ERROR, "用户不存在: userId=" + userId);
            }
        }
    }

    private void batchInsertBullets(List<NormalizedBullet> toInsert) {
        String sql = "INSERT INTO bullet (bullet_id, video_id, user_id, content, color, playback_time, like_count, create_time) "
                + "VALUES (?, ?, ?, ?, ?, ?, 0, ?)";
        int[] results = jdbcTemplate.batchUpdate(sql, new BatchPreparedStatementSetter() {
            @Override
            public void setValues(PreparedStatement ps, int i) throws SQLException {
                NormalizedBullet item = toInsert.get(i);
                ps.setLong(1, item.bulletId());
                ps.setLong(2, item.videoId());
                ps.setLong(3, item.userId());
                ps.setString(4, item.content());
                ps.setString(5, item.color());
                ps.setDouble(6, item.playbackTime());
                ps.setObject(7, LocalDateTime.ofInstant(item.createdAt(), ZoneOffset.UTC));
            }

            @Override
            public int getBatchSize() {
                return toInsert.size();
            }
        });

        if (results.length != toInsert.size()) {
            throw new BusinessException(ErrorCode.SYSTEM_ERROR, "批量插入弹幕影响行数与预期不一致");
        }
        for (int affected : results) {
            if (affected != 1 && affected != Statement.SUCCESS_NO_INFO) {
                throw new BusinessException(ErrorCode.SYSTEM_ERROR, "批量插入弹幕影响行数异常: " + affected);
            }
        }
    }
    /**
     * 批量更新视频弹幕统计（bullet_count 与 bullet_revision），确保每个视频只更新一次
     */
    private void incrementVideoBulletStats(List<NormalizedBullet> inserted) {
        Map<Long, Integer> deltaByVideo = new TreeMap<>();
        for (NormalizedBullet item : inserted) {
            deltaByVideo.merge(item.videoId(), 1, Integer::sum);
        }

        String sql = "UPDATE video_stats SET bullet_count = bullet_count + ?, bullet_revision = bullet_revision + 1 "
                + "WHERE video_id = ? AND is_delete = 0";
        for (Map.Entry<Long, Integer> entry : deltaByVideo.entrySet()) {
            int updated = jdbcTemplate.update(sql, entry.getValue(), entry.getKey());
            if (updated != 1) {
                throw new BusinessException(ErrorCode.SYSTEM_ERROR,
                        "更新视频弹幕统计失败: videoId=" + entry.getKey());
            }
        }
    }

    private void setLongParams(PreparedStatement ps, Iterable<Long> ids) throws SQLException {
        int index = 1;
        for (Long id : ids) {
            ps.setLong(index++, id);
        }
    }

    private record NormalizedBullet(
            long bulletId,
            long videoId,
            long userId,
            String content,
            String color,
            double playbackTime,
            Instant createdAt,
            String payloadHash
    ) {
    }

    private record VideoLockRow(int status, int isDelete) {
    }

    private record TombstoneRow(long videoId, long userId, String payloadHash) {
    }
}
