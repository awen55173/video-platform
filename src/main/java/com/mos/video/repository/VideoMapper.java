package com.mos.video.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.mos.video.model.entity.Video;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * 视频表 Mapper
 */
@Mapper
public interface VideoMapper extends BaseMapper<Video> {

    /**
     * 对未删除的视频行加排他锁，需在事务内调用
     */
    @Select("""
            SELECT video_id, user_id, category_id, title, cover_url, file_url, type,
                   duration, tags, description, status, create_time, update_time, is_delete
            FROM video
            WHERE video_id = #{videoId} AND is_delete = 0
            FOR UPDATE
            """)
    Video selectByIdForUpdate(@Param("videoId") Long videoId);

    /**
     * 对指定状态且未删除的视频行加排他锁，需在事务内调用
     */
    @Select("""
            SELECT video_id, user_id, category_id, title, cover_url, file_url, type,
                   duration, tags, description, status, create_time, update_time, is_delete
            FROM video
            WHERE video_id = #{videoId} AND status = #{status} AND is_delete = 0
            FOR UPDATE
            """)
    Video selectByIdAndStatusForUpdate(@Param("videoId") Long videoId, @Param("status") Integer status);
}
