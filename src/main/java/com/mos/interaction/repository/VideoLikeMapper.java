package com.mos.interaction.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.mos.interaction.model.entity.VideoLike;
import org.apache.ibatis.annotations.Mapper;

/**
 * 视频点赞记录表 Mapper
 */
@Mapper
public interface VideoLikeMapper extends BaseMapper<VideoLike> {
}
