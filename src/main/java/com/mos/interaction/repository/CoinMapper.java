package com.mos.interaction.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.mos.interaction.model.entity.Coin;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * 视频投币记录表 Mapper
 */
@Mapper
public interface CoinMapper extends BaseMapper<Coin> {

    /**
     * 当前读查询投币记录，避免 MySQL REPEATABLE READ 下竞态冲突后读到旧快照
     */
    @Select("SELECT coin_id, user_id, video_id, amount, create_time FROM coin WHERE user_id = #{userId} AND video_id = #{videoId} FOR UPDATE")
    Coin selectByUserAndVideoForUpdate(@Param("userId") long userId, @Param("videoId") long videoId);
}
