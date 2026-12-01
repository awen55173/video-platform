package com.mos.video.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.mos.video.model.entity.Category;
import org.apache.ibatis.annotations.Mapper;

/**
 * 视频分区表 Mapper
 */
@Mapper
public interface CategoryMapper extends BaseMapper<Category> {
}
