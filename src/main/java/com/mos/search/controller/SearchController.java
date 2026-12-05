package com.mos.search.controller;

import com.mos.common.BaseResponse;
import com.mos.common.PageResult;
import com.mos.common.ResultUtils;
import com.mos.search.model.vo.UserSearchVO;
import com.mos.search.model.vo.VideoSearchVO;
import com.mos.search.service.SearchService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 公开全文搜索控制器（视频与用户搜索）
 */
@RestController
@RequestMapping("/search")
public class SearchController {

    private final SearchService searchService;

    public SearchController(SearchService searchService) {
        this.searchService = searchService;
    }

    /**
     * 全文搜索已发布视频
     */
    @GetMapping("/video")
    public BaseResponse<PageResult<VideoSearchVO>> searchVideos(
            @RequestParam String keyword,
            @RequestParam(defaultValue = "1") Integer current,
            @RequestParam(defaultValue = "20") Integer pageSize) {
        return ResultUtils.success(searchService.searchVideos(keyword, current, pageSize));
    }

    /**
     * 全文搜索用户
     */
    @GetMapping("/user")
    public BaseResponse<PageResult<UserSearchVO>> searchUsers(
            @RequestParam String keyword,
            @RequestParam(defaultValue = "1") Integer current,
            @RequestParam(defaultValue = "20") Integer pageSize) {
        return ResultUtils.success(searchService.searchUsers(keyword, current, pageSize));
    }
}
