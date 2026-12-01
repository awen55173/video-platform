package com.mos.comment.model.vo;

import com.mos.comment.model.entity.Comment;
import com.mos.user.model.entity.User;
import lombok.Builder;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 评论视图对象（含作者信息与楼中楼回复预览）
 */
@Data
@Builder
public class CommentVO {

    private Long commentId;
    private Long videoId;
    private Long userId;
    private String authorNickname;
    private String authorAvatar;
    private Long parentId;
    private Long rootId;
    private Long replyToUserId;
    private String replyToNickname;
    private String content;
    private Long likeCount;
    private LocalDateTime createTime;
    private int replyCount;
    private List<CommentVO> replies;

    public static CommentVO from(
            Comment comment,
            User author,
            User replyToUser,
            int replyCount,
            List<CommentVO> replies) {
        return CommentVO.builder()
                .commentId(comment.getCommentId())
                .videoId(comment.getVideoId())
                .userId(comment.getUserId())
                .authorNickname(author != null ? author.getNickname() : "")
                .authorAvatar(author != null ? author.getAvatar() : "")
                .parentId(comment.getParentId())
                .rootId(comment.getRootId())
                .replyToUserId(comment.getReplyToUserId())
                .replyToNickname(replyToUser != null ? replyToUser.getNickname() : "")
                .content(comment.getContent())
                .likeCount(comment.getLikeCount() != null ? comment.getLikeCount() : 0L)
                .createTime(comment.getCreateTime())
                .replyCount(replyCount)
                .replies(replies == null ? List.of() : replies)
                .build();
    }
}
