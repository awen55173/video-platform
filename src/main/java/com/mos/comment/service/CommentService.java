package com.mos.comment.service;

import com.mos.comment.model.dto.CreateCommentRequest;
import com.mos.comment.model.vo.CommentVO;
import com.mos.common.PageResult;
import com.mos.interaction.model.dto.CancelVideoActionRequest;

/**
 * 视频评论服务接口
 */
public interface CommentService {

    /**
     * 发表顶层评论或楼中楼回复
     */
    CommentVO createComment(CreateCommentRequest request);

    /**
     * 删除自己的评论并原子扣减视频评论计数
     */
    boolean deleteComment(CancelVideoActionRequest request);

    /**
     * 分页查询视频评论（顶层评论分页 + 批量查询预览回复，避免 N+1）
     */
    PageResult<CommentVO> listComments(Long videoId, Integer current, Integer pageSize);

    /**
     * 分页查询指定顶层评论下的楼中楼回复
     */
    PageResult<CommentVO> listReplies(Long videoId, Long rootId, Integer current, Integer pageSize);
}
