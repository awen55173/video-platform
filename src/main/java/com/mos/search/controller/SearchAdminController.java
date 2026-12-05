package com.mos.search.controller;

import com.mos.common.BaseResponse;
import com.mos.common.ResultUtils;
import com.mos.search.model.vo.SearchRebuildResultVO;
import com.mos.search.service.SearchIndexRebuildService;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 管理员搜索引擎运维接口（需登录且具备 admin 角色）
 */
@RestController
@RequestMapping("/admin/search")
public class SearchAdminController {

    private final SearchIndexRebuildService rebuildService;

    public SearchAdminController(SearchIndexRebuildService rebuildService) {
        this.rebuildService = rebuildService;
    }

    /**
     * 触发零停机全量重建视频与用户 ES 索引
     */
    @PostMapping("/rebuild")
    public BaseResponse<SearchRebuildResultVO> rebuild() {
        return ResultUtils.success(rebuildService.rebuildAllAsAdmin());
    }
}
