package com.mos.user.controller;

import com.mos.common.BaseResponse;
import com.mos.common.PageResult;
import com.mos.common.ResultUtils;
import com.mos.user.model.dto.FollowRequest;
import com.mos.user.model.vo.UserProfileVO;
import com.mos.user.service.FollowService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 用户关注与粉丝关系控制器
 */
@RestController
public class FollowController {

    private final FollowService followService;

    public FollowController(FollowService followService) {
        this.followService = followService;
    }

    /**
     * 关注指定用户
     */
    @PostMapping("/follow")
    public BaseResponse<Boolean> follow(@Valid @RequestBody FollowRequest request) {
        return ResultUtils.success(followService.follow(request));
    }

    /**
     * 取消关注指定用户
     */
    @PostMapping("/follow/cancel")
    public BaseResponse<Boolean> cancelFollow(@Valid @RequestBody FollowRequest request) {
        return ResultUtils.success(followService.cancelFollow(request));
    }

    /**
     * 分页查询用户的关注列表（匿名可查看）
     */
    @GetMapping("/user/focus/list")
    public BaseResponse<PageResult<UserProfileVO>> listFocus(
            @RequestParam Long userId,
            @RequestParam(defaultValue = "1") Integer current,
            @RequestParam(defaultValue = "20") Integer pageSize) {
        return ResultUtils.success(followService.listFocus(userId, current, pageSize));
    }

    /**
     * 分页查询用户的粉丝列表（匿名可查看）
     */
    @GetMapping("/user/fans/list")
    public BaseResponse<PageResult<UserProfileVO>> listFans(
            @RequestParam Long userId,
            @RequestParam(defaultValue = "1") Integer current,
            @RequestParam(defaultValue = "20") Integer pageSize) {
        return ResultUtils.success(followService.listFans(userId, current, pageSize));
    }
}
