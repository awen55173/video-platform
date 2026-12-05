package com.mos.video.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.mos.video.model.entity.UserVideoHistory;
import lombok.Data;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 用户观看历史 Mapper（UPSERT 幂等更新、已发布过滤分页与按用户隔离删除）
 */
@Mapper
public interface UserVideoHistoryMapper extends BaseMapper<UserVideoHistory> {

    /**
     * 基于联合主键 (user_id, video_id) 原地 UPSERT 观看进度与时间
     */
    @Insert("""
            INSERT INTO user_video_history (user_id, video_id, position_seconds, watched_at)
            VALUES (#{userId}, #{videoId}, #{positionSeconds}, #{watchedAt})
            ON DUPLICATE KEY UPDATE
                position_seconds = #{positionSeconds},
                watched_at = #{watchedAt}
            """)
    int upsertHistory(
            @Param("userId") Long userId,
            @Param("videoId") Long videoId,
            @Param("positionSeconds") double positionSeconds,
            @Param("watchedAt") LocalDateTime watchedAt);

    /**
     * 按 watched_at DESC 分页查询当前用户观看历史，仅保留仍处于已发布且未删除状态的视频
     */
    @Select("""
            SELECT h.video_id         AS videoId,
                   h.position_seconds AS positionSeconds,
                   h.watched_at       AS watchedAt,
                   v.user_id          AS authorUserId,
                   v.category_id      AS categoryId,
                   v.title            AS title,
                   v.cover_url        AS coverUrl,
                   v.duration         AS duration
            FROM user_video_history h
            INNER JOIN video v ON h.video_id = v.video_id
            WHERE h.user_id = #{userId}
              AND v.is_delete = 0
              AND v.status = #{publishedStatus}
            ORDER BY h.watched_at DESC, h.video_id DESC
            LIMIT #{limit} OFFSET #{offset}
            """)
    List<WatchHistoryRow> selectPublishedHistoryPage(
            @Param("userId") Long userId,
            @Param("publishedStatus") int publishedStatus,
            @Param("offset") int offset,
            @Param("limit") int limit);

    /**
     * 删除当前用户指定视频的一条观看历史
     */
    @Delete("DELETE FROM user_video_history WHERE user_id = #{userId} AND video_id = #{videoId}")
    int deleteByUserAndVideo(@Param("userId") Long userId, @Param("videoId") Long videoId);

    /**
     * 清空当前用户的全部观看历史
     */
    @Delete("DELETE FROM user_video_history WHERE user_id = #{userId}")
    int deleteAllByUser(@Param("userId") Long userId);

    @Data
    class WatchHistoryRow {
        private Long videoId;
        private Double positionSeconds;
        private LocalDateTime watchedAt;
        private Long authorUserId;
        private Integer categoryId;
        private String title;
        private String coverUrl;
        private Double duration;
    }
}
