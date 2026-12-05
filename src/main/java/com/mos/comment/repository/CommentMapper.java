package com.mos.comment.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.mos.comment.model.entity.Comment;
import lombok.Data;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 视频评论表 Mapper
 */
@Mapper
public interface CommentMapper extends BaseMapper<Comment> {

    /**
     * 按顶层评论 ID 分组统计未删除回复总数
     */
    @Select("""
            <script>
            SELECT root_id AS rootId, COUNT(*) AS replyCount
            FROM comment
            WHERE video_id = #{videoId}
              AND is_delete = 0
              AND root_id IN
              <foreach collection="rootIds" item="rootId" open="(" separator="," close=")">
                #{rootId}
              </foreach>
            GROUP BY root_id
            </script>
            """)
    List<ReplyCountRow> countRepliesByRootIds(
            @Param("videoId") long videoId,
            @Param("rootIds") List<Long> rootIds);

    /**
     * 窗口函数按顶层评论分组截取每条主评前 N 条未删除回复，避免热门主评全量回复拉入内存
     */
    @Select("""
            <script>
            SELECT comment_id, video_id, user_id, parent_id, root_id, reply_to_user_id, content, like_count, create_time, update_time, is_delete
            FROM (
              SELECT comment_id, video_id, user_id, parent_id, root_id, reply_to_user_id, content, like_count, create_time, update_time, is_delete,
                     ROW_NUMBER() OVER (PARTITION BY root_id ORDER BY create_time ASC, comment_id ASC) AS rn
              FROM comment
              WHERE video_id = #{videoId}
                AND is_delete = 0
                AND root_id IN
                <foreach collection="rootIds" item="rootId" open="(" separator="," close=")">
                  #{rootId}
                </foreach>
            ) ranked
            WHERE ranked.rn &lt;= #{limit}
            ORDER BY ranked.root_id ASC, ranked.create_time ASC, ranked.comment_id ASC
            </script>
            """)
    List<Comment> selectPreviewRepliesByRootIds(
            @Param("videoId") long videoId,
            @Param("rootIds") List<Long> rootIds,
            @Param("limit") int limit);

    @Data
    class ReplyCountRow {
        private Long rootId;
        private Integer replyCount;
    }

    /**
     * 创作者查询名下未删除视频收到的评论（LIMIT+1 判断 hasMore）
     */
    @Select("""
            SELECT c.comment_id AS commentId,
                   c.video_id   AS videoId,
                   v.title      AS videoTitle,
                   c.user_id    AS userId,
                   c.parent_id  AS parentId,
                   c.content    AS content,
                   c.like_count AS likeCount,
                   c.create_time AS createTime
            FROM comment c
            INNER JOIN video v ON c.video_id = v.video_id
            WHERE v.user_id = #{ownerUserId}
              AND v.is_delete = 0
              AND c.is_delete = 0
            ORDER BY c.create_time DESC, c.comment_id DESC
            LIMIT #{limit} OFFSET #{offset}
            """)
    List<CreatorCommentRow> selectCreatorCommentsPage(
            @Param("ownerUserId") Long ownerUserId,
            @Param("offset") int offset,
            @Param("limit") int limit);

    /**
     * 级联逻辑删除顶层评论及其全部未删除回复
     */
    @Update("""
            UPDATE comment
            SET is_delete = 1,
                update_time = CURRENT_TIMESTAMP(3)
            WHERE video_id = #{videoId}
              AND is_delete = 0
              AND (comment_id = #{commentId} OR root_id = #{commentId})
            """)
    int softDeleteCommentTree(@Param("commentId") Long commentId, @Param("videoId") Long videoId);

    /**
     * 逻辑删除单条回复评论
     */
    @Update("""
            UPDATE comment
            SET is_delete = 1,
                update_time = CURRENT_TIMESTAMP(3)
            WHERE comment_id = #{commentId}
              AND video_id = #{videoId}
              AND is_delete = 0
            """)
    int softDeleteSingleComment(@Param("commentId") Long commentId, @Param("videoId") Long videoId);

    @Data
    class CreatorCommentRow {
        private Long commentId;
        private Long videoId;
        private String videoTitle;
        private Long userId;
        private Long parentId;
        private String content;
        private Long likeCount;
        private LocalDateTime createTime;
    }
}
