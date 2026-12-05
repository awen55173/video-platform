package com.mos.danmaku.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.mos.danmaku.model.entity.Bullet;
import lombok.Data;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 弹幕表 Mapper
 */
@Mapper
public interface BulletMapper extends BaseMapper<Bullet> {

    /**
     * 联表查询视频发布状态与当前弹幕版本修订号
     */
    @Select("""
            SELECT v.status, s.bullet_revision
            FROM video v
            INNER JOIN video_stats s ON v.video_id = s.video_id
            WHERE v.video_id = #{videoId} AND v.is_delete = 0 AND s.is_delete = 0
            """)
    VideoRevisionRow selectVideoStatusAndRevision(@Param("videoId") Long videoId);

    /**
     * 查询视频当前弹幕版本修订号
     */
    @Select("""
            SELECT bullet_revision
            FROM video_stats
            WHERE video_id = #{videoId} AND is_delete = 0
            """)
    Long selectBulletRevision(@Param("videoId") Long videoId);

    /**
     * 按 60 秒分段读取首屏历史弹幕（升序多取一条用于判断 hasMore）
     */
    @Select("""
            SELECT bullet_id, video_id, user_id, content, color, playback_time, like_count, create_time
            FROM bullet
            WHERE video_id = #{videoId} AND playback_time >= #{startTime} AND playback_time < #{endTime}
            ORDER BY playback_time ASC, bullet_id ASC
            LIMIT #{fetchLimit}
            """)
    List<Bullet> selectWindowFirstPage(
            @Param("videoId") Long videoId,
            @Param("startTime") double startTime,
            @Param("endTime") double endTime,
            @Param("fetchLimit") int fetchLimit
    );

    /**
     * 按 60 秒分段和复合游标读取后续页历史弹幕（升序多取一条用于判断 hasMore）
     */
    @Select("""
            SELECT bullet_id, video_id, user_id, content, color, playback_time, like_count, create_time
            FROM bullet
            WHERE video_id = #{videoId}
              AND playback_time >= #{startTime}
              AND playback_time < #{endTime}
              AND (playback_time > #{afterTime} OR (playback_time = #{afterTime} AND bullet_id > #{afterId}))
            ORDER BY playback_time ASC, bullet_id ASC
            LIMIT #{fetchLimit}
            """)
    List<Bullet> selectWindowCursorPage(
            @Param("videoId") Long videoId,
            @Param("startTime") double startTime,
            @Param("endTime") double endTime,
            @Param("afterTime") double afterTime,
            @Param("afterId") long afterId,
            @Param("fetchLimit") int fetchLimit
    );

    /**
     * 视频状态与弹幕版本投影
     */
    @Data
    class VideoRevisionRow {
        private Integer status;
        private Long bulletRevision;
    }

    /**
     * 创作者查询名下未删除视频收到的弹幕（LIMIT+1 判断 hasMore）
     */
    @Select("""
            SELECT b.bullet_id     AS bulletId,
                   b.video_id      AS videoId,
                   v.title         AS videoTitle,
                   b.user_id       AS userId,
                   b.content       AS content,
                   b.color         AS color,
                   b.playback_time AS playbackTime,
                   b.like_count    AS likeCount,
                   b.create_time   AS createTime
            FROM bullet b
            INNER JOIN video v ON b.video_id = v.video_id
            WHERE v.user_id = #{ownerUserId}
              AND v.is_delete = 0
            ORDER BY b.create_time DESC, b.bullet_id DESC
            LIMIT #{limit} OFFSET #{offset}
            """)
    List<CreatorBulletRow> selectCreatorBulletsPage(
            @Param("ownerUserId") Long ownerUserId,
            @Param("offset") int offset,
            @Param("limit") int limit);

    /**
     * 写入已删除弹幕墓碑记录，防止 MQ 重放复活
     */
    @Insert("""
            INSERT INTO deleted_bullet (bullet_id, video_id, user_id, payload_hash, deleted_at)
            VALUES (#{bulletId}, #{videoId}, #{userId}, #{payloadHash}, #{deletedAt})
            """)
    int insertDeletedBulletTombstone(
            @Param("bulletId") Long bulletId,
            @Param("videoId") Long videoId,
            @Param("userId") Long userId,
            @Param("payloadHash") String payloadHash,
            @Param("deletedAt") LocalDateTime deletedAt);

    /**
     * 物理删除指定视频下的一条弹幕
     */
    @Delete("""
            DELETE FROM bullet
            WHERE bullet_id = #{bulletId} AND video_id = #{videoId}
            """)
    int deleteByIdAndVideoId(@Param("bulletId") Long bulletId, @Param("videoId") Long videoId);

    @Data
    class CreatorBulletRow {
        private Long bulletId;
        private Long videoId;
        private String videoTitle;
        private Long userId;
        private String content;
        private String color;
        private Double playbackTime;
        private Long likeCount;
        private LocalDateTime createTime;
    }
}
