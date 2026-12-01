package com.mos.video.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.mos.video.model.entity.VideoStats;
import org.apache.ibatis.annotations.Mapper;

/**
 * 视频统计表 Mapper
 */
@Mapper
public interface VideoStatsMapper extends BaseMapper<VideoStats> {
}
