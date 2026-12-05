package com.mos.creator.controller;

import com.mos.common.BaseResponse;
import com.mos.common.ResultUtils;
import com.mos.creator.model.vo.CreatorPageVO;
import com.mos.creator.model.vo.CreatorVideoItemVO;
import com.mos.creator.service.CreatorWorkspaceService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 创作者工作台控制器
 */
@RestController
@RequestMapping("/creator")
public class CreatorWorkspaceController {

    private final CreatorWorkspaceService creatorWorkspaceService;

    public CreatorWorkspaceController(CreatorWorkspaceService creatorWorkspaceService) {
        this.creatorWorkspaceService = creatorWorkspaceService;
    }

    /**
     * 分页查询当前创作者的个人稿件列表
     */
    @GetMapping("/videos")
    public BaseResponse<CreatorPageVO<CreatorVideoItemVO>> listVideos(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int pageSize) {
        return ResultUtils.success(creatorWorkspaceService.listVideos(page, pageSize));
    }
}
