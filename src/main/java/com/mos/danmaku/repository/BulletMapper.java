package com.mos.danmaku.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.mos.danmaku.model.entity.Bullet;
import lombok.Data;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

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
}
