package com.mos.comment.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.mos.comment.model.entity.Comment;
import lombok.Data;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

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
}
