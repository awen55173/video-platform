package com.mos.video.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.mos.video.model.entity.Video;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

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

    /**
     * 校验创作者归属并对未删除视频行加排他锁，需在事务内调用
     */
    @Select("""
            SELECT video_id, user_id, category_id, title, cover_url, file_url, type,
                   duration, tags, description, status, create_time, update_time, is_delete
            FROM video
            WHERE video_id = #{videoId} AND user_id = #{userId} AND is_delete = 0
            FOR UPDATE
            """)
    Video selectOwnedForUpdate(@Param("videoId") Long videoId, @Param("userId") Long userId);

    /**
     * 分页查询创作者个人未删除稿件（覆盖待审核/已发布/已下架全状态，配合 LIMIT+1 判断 hasMore）
     */
    @Select("""
            SELECT video_id, user_id, category_id, title, cover_url, file_url, type,
                   duration, tags, description, status, create_time, update_time, is_delete
            FROM video
            WHERE user_id = #{userId} AND is_delete = 0
            ORDER BY create_time DESC, video_id DESC
            LIMIT #{limit} OFFSET #{offset}
            """)
    List<Video> selectCreatorVideosPage(
            @Param("userId") Long userId,
            @Param("offset") int offset,
            @Param("limit") int limit);

    /**
     * 更新创作者稿件标题、简介及联动状态
     */
    @Update("""
            UPDATE video
            SET title = #{title},
                description = #{description},
                status = #{status},
                update_time = CURRENT_TIMESTAMP(3)
            WHERE video_id = #{videoId} AND user_id = #{userId} AND is_delete = 0
            """)
    int updateCreatorVideoContent(
            @Param("videoId") Long videoId,
            @Param("userId") Long userId,
            @Param("title") String title,
            @Param("description") String description,
            @Param("status") Integer status);

    /**
     * 更新创作者稿件上下架状态
     */
    @Update("""
            UPDATE video
            SET status = #{status},
                update_time = CURRENT_TIMESTAMP(3)
            WHERE video_id = #{videoId} AND user_id = #{userId} AND is_delete = 0
            """)
    int updateCreatorVideoStatus(
            @Param("videoId") Long videoId,
            @Param("userId") Long userId,
            @Param("status") Integer status);

    /**
     * 逻辑删除创作者个人未删除稿件
     */
    @Update("""
            UPDATE video
            SET is_delete = 1,
                update_time = CURRENT_TIMESTAMP(3)
            WHERE video_id = #{videoId} AND user_id = #{userId} AND is_delete = 0
            """)
    int softDeleteCreatorVideo(@Param("videoId") Long videoId, @Param("userId") Long userId);
}
