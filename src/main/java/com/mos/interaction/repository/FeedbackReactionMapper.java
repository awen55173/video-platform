package com.mos.interaction.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.mos.interaction.model.entity.FeedbackReaction;
import lombok.Data;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 评论/弹幕点赞表态 Mapper（唯一约束幂等写入、取消删除与单查询计数聚合）
 */
@Mapper
public interface FeedbackReactionMapper extends BaseMapper<FeedbackReaction> {

    /**
     * 幂等写入点赞表态（依赖唯一约束 uk_feedback_reaction_target_user）
     */
    @Insert("""
            INSERT INTO feedback_reaction (reaction_id, source, item_id, user_id, reaction_type, create_time)
            VALUES (#{reactionId}, #{source}, #{itemId}, #{userId}, 1, #{createTime})
            ON DUPLICATE KEY UPDATE reaction_type = 1
            """)
    int upsertLike(
            @Param("reactionId") Long reactionId,
            @Param("source") String source,
            @Param("itemId") Long itemId,
            @Param("userId") Long userId,
            @Param("createTime") LocalDateTime createTime);

    /**
     * 取消点赞表态
     */
    @Delete("""
            DELETE FROM feedback_reaction
            WHERE source = #{source} AND item_id = #{itemId} AND user_id = #{userId}
            """)
    int deleteReaction(
            @Param("source") String source,
            @Param("itemId") Long itemId,
            @Param("userId") Long userId);

    /**
     * 一次查询完成已发布视频下有效评论的点赞数统计与当前用户是否点赞判定
     */
    @Select("""
            <script>
            SELECT r.item_id AS itemId,
                   COUNT(*) AS likeCount,
                   MAX(CASE WHEN r.user_id = #{viewerUserId} THEN 1 ELSE 0 END) AS viewerLiked
            FROM feedback_reaction r
            INNER JOIN comment c ON c.comment_id = r.item_id
            INNER JOIN video v ON v.video_id = c.video_id
            WHERE r.source = 'COMMENT'
              AND c.is_delete = 0
              AND v.is_delete = 0
              AND v.status = #{publishedStatus}
              AND r.item_id IN
              <foreach collection="itemIds" item="itemId" open="(" separator="," close=")">
                #{itemId}
              </foreach>
            GROUP BY r.item_id
            </script>
            """)
    List<ReactionSummaryRow> selectCommentReactionSummaries(
            @Param("itemIds") List<Long> itemIds,
            @Param("publishedStatus") int publishedStatus,
            @Param("viewerUserId") Long viewerUserId);

    /**
     * 一次查询完成已发布视频下弹幕的点赞数统计与当前用户是否点赞判定
     */
    @Select("""
            <script>
            SELECT r.item_id AS itemId,
                   COUNT(*) AS likeCount,
                   MAX(CASE WHEN r.user_id = #{viewerUserId} THEN 1 ELSE 0 END) AS viewerLiked
            FROM feedback_reaction r
            INNER JOIN bullet b ON b.bullet_id = r.item_id
            INNER JOIN video v ON v.video_id = b.video_id
            WHERE r.source = 'BULLET'
              AND v.is_delete = 0
              AND v.status = #{publishedStatus}
              AND r.item_id IN
              <foreach collection="itemIds" item="itemId" open="(" separator="," close=")">
                #{itemId}
              </foreach>
            GROUP BY r.item_id
            </script>
            """)
    List<ReactionSummaryRow> selectBulletReactionSummaries(
            @Param("itemIds") List<Long> itemIds,
            @Param("publishedStatus") int publishedStatus,
            @Param("viewerUserId") Long viewerUserId);

    @Data
    class ReactionSummaryRow {
        private Long itemId;
        private Long likeCount;
        private Integer viewerLiked;
    }
}
