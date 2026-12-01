package com.mos.comment.controller;

import com.mos.comment.model.dto.CreateCommentRequest;
import com.mos.comment.model.vo.CommentVO;
import com.mos.comment.service.CommentService;
import com.mos.common.BaseResponse;
import com.mos.common.PageResult;
import com.mos.common.ResultUtils;
import com.mos.interaction.model.dto.CancelVideoActionRequest;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 视频评论控制器（发表、删除需登录；列表支持匿名查询）
 */
@RestController
@RequestMapping("/video")
public class CommentController {

    private final CommentService commentService;

    public CommentController(CommentService commentService) {
        this.commentService = commentService;
    }

    /**
     * 发表视频评论或楼中楼回复
     */
    @PostMapping("/create/comment")
    public BaseResponse<CommentVO> createComment(@Valid @RequestBody CreateCommentRequest request) {
        return ResultUtils.success(commentService.createComment(request));
    }

    /**
     * 删除自己的评论
     */
    @PostMapping("/delete/comment")
    public BaseResponse<Boolean> deleteComment(@Valid @RequestBody CancelVideoActionRequest request) {
        return ResultUtils.success(commentService.deleteComment(request));
    }

    /**
     * 分页获取视频评论列表（含楼中楼回复预览）
     */
    @GetMapping("/comment/list")
    public BaseResponse<PageResult<CommentVO>> listComments(
            @RequestParam Long videoId,
            @RequestParam(defaultValue = "1") Integer current,
            @RequestParam(defaultValue = "20") Integer pageSize) {
        return ResultUtils.success(commentService.listComments(videoId, current, pageSize));
    }

    /**
     * 展开某条顶层评论下的全部回复（分页）
     */
    @GetMapping("/comment/replies")
    public BaseResponse<PageResult<CommentVO>> listReplies(
            @RequestParam Long videoId,
            @RequestParam Long rootId,
            @RequestParam(defaultValue = "1") Integer current,
            @RequestParam(defaultValue = "20") Integer pageSize) {
        return ResultUtils.success(commentService.listReplies(videoId, rootId, current, pageSize));
    }
}
