package com.mos.video.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.mos.video.model.entity.VideoStats;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

/**
 * 视频统计表 Mapper
 */
@Mapper
public interface VideoStatsMapper extends BaseMapper<VideoStats> {

    /**
     * 原子递增视频点赞数
     */
    @Update("UPDATE video_stats SET like_count = like_count + 1 WHERE video_id = #{videoId} AND is_delete = 0")
    int incrementLikeCount(@Param("videoId") Long videoId);

    /**
     * 原子递减视频点赞数（防止计数变为负数）
     */
    @Update("UPDATE video_stats SET like_count = like_count - 1 WHERE video_id = #{videoId} AND like_count > 0 AND is_delete = 0")
    int decrementLikeCount(@Param("videoId") Long videoId);

    /**
     * 原子递增视频收藏数
     */
    @Update("UPDATE video_stats SET favorite_count = favorite_count + 1 WHERE video_id = #{videoId} AND is_delete = 0")
    int incrementFavoriteCount(@Param("videoId") Long videoId);

    /**
     * 原子递减视频收藏数（防止计数变为负数）
     */
    @Update("UPDATE video_stats SET favorite_count = favorite_count - 1 WHERE video_id = #{videoId} AND favorite_count > 0 AND is_delete = 0")
    int decrementFavoriteCount(@Param("videoId") Long videoId);

    /**
     * 原子递增视频投币数
     */
    @Update("UPDATE video_stats SET coin_count = coin_count + #{amount} WHERE video_id = #{videoId} AND is_delete = 0")
    int incrementCoinCount(@Param("videoId") Long videoId, @Param("amount") int amount);

    /**
     * 原子递增视频评论数
     */
    @Update("UPDATE video_stats SET comment_count = comment_count + 1 WHERE video_id = #{videoId} AND is_delete = 0")
    int incrementCommentCount(@Param("videoId") Long videoId);

    /**
     * 原子递减视频评论数（防止计数变为负数）
     */
    @Update("UPDATE video_stats SET comment_count = comment_count - 1 WHERE video_id = #{videoId} AND comment_count > 0 AND is_delete = 0")
    int decrementCommentCount(@Param("videoId") Long videoId);

    /**
     * 按实际删除条数扣减视频评论数（防止出现负数）
     */
    @Update("""
            UPDATE video_stats
            SET comment_count = CASE WHEN comment_count >= #{delta} THEN comment_count - #{delta} ELSE 0 END
            WHERE video_id = #{videoId} AND is_delete = 0
            """)
    int decrementCommentCountBy(@Param("videoId") Long videoId, @Param("delta") int delta);

    /**
     * 删除弹幕时扣减弹幕数并递增 bullet_revision（驱动历史弹幕窗口缓存立即失效）
     */
    @Update("""
            UPDATE video_stats
            SET bullet_count = CASE WHEN bullet_count > 0 THEN bullet_count - 1 ELSE 0 END,
                bullet_revision = bullet_revision + 1
            WHERE video_id = #{videoId} AND is_delete = 0
            """)
    int decrementBulletCountAndBumpRevision(@Param("videoId") Long videoId);
}
