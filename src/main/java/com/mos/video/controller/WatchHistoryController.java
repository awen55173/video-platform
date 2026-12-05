package com.mos.video.controller;

import com.mos.common.BaseResponse;
import com.mos.common.ResultUtils;
import com.mos.video.model.dto.WatchHistoryReportRequest;
import com.mos.video.model.vo.WatchHistoryPageVO;
import com.mos.video.service.WatchHistoryService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 观看历史控制器（全部接口需登录，且仅访问本人记录）
 */
@RestController
@RequestMapping("/history")
public class WatchHistoryController {

    private final WatchHistoryService watchHistoryService;

    public WatchHistoryController(WatchHistoryService watchHistoryService) {
        this.watchHistoryService = watchHistoryService;
    }

    /**
     * 上报观看进度
     */
    @PostMapping
    public BaseResponse<Void> reportProgress(@Valid @RequestBody WatchHistoryReportRequest req) {
        watchHistoryService.reportProgress(req);
        return ResultUtils.success(null);
    }

    /**
     * 分页查询个人观看历史
     */
    @GetMapping
    public BaseResponse<WatchHistoryPageVO> listHistory(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int pageSize) {
        return ResultUtils.success(watchHistoryService.listHistory(page, pageSize));
    }

    /**
     * 删除单条观看历史
     */
    @DeleteMapping("/{videoId}")
    public BaseResponse<Void> deleteHistoryItem(@PathVariable("videoId") long videoId) {
        watchHistoryService.deleteHistoryItem(videoId);
        return ResultUtils.success(null);
    }

    /**
     * 清空个人观看历史
     */
    @DeleteMapping
    public BaseResponse<Void> clearHistory() {
        watchHistoryService.clearHistory();
        return ResultUtils.success(null);
    }
}
