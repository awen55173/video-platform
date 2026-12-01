package com.mos.interaction.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.mos.interaction.model.entity.Favorite;
import org.apache.ibatis.annotations.Mapper;

/**
 * 视频收藏记录表 Mapper
 */
@Mapper
public interface FavoriteMapper extends BaseMapper<Favorite> {
}
