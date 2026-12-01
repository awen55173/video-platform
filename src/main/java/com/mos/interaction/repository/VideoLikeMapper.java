package com.mos.interaction.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.mos.interaction.model.entity.VideoLike;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * 视频点赞记录表 Mapper
 */
@Mapper
public interface VideoLikeMapper extends BaseMapper<VideoLike> {

    /**
     * 当前读查询点赞记录，避免 MySQL REPEATABLE READ 下竞态冲突后读到旧快照
     */
    @Select("SELECT like_id, user_id, video_id, create_time FROM video_like WHERE user_id = #{userId} AND video_id = #{videoId} FOR UPDATE")
    VideoLike selectByUserAndVideoForUpdate(@Param("userId") long userId, @Param("videoId") long videoId);
}
