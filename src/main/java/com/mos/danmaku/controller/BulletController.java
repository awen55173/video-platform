package com.mos.danmaku.controller;

import com.mos.common.BaseResponse;
import com.mos.common.ResultUtils;
import com.mos.danmaku.model.vo.BulletWindowVO;
import com.mos.danmaku.service.BulletWindows;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 历史弹幕公开读取控制器
 */
@RestController
@RequestMapping("/video/bullets")
public class BulletController {

    private final BulletWindows bulletWindows;

    public BulletController(BulletWindows bulletWindows) {
        this.bulletWindows = bulletWindows;
    }

    /**
     * 按 60 秒分段和游标分页读取视频历史弹幕
     */
    @GetMapping("/window")
    public BaseResponse<BulletWindowVO> getWindow(
            @RequestParam Long videoId,
            @RequestParam(defaultValue = "0") Integer bucket,
            @RequestParam(required = false) Double afterTime,
            @RequestParam(required = false) Long afterId,
            @RequestParam(required = false) Integer limit
    ) {
        return ResultUtils.success(bulletWindows.getWindow(videoId, bucket, afterTime, afterId, limit));
    }
}
