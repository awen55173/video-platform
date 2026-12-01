package com.mos.interaction.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.mos.interaction.model.entity.Coin;
import org.apache.ibatis.annotations.Mapper;

/**
 * 视频投币记录表 Mapper
 */
@Mapper
public interface CoinMapper extends BaseMapper<Coin> {
}
