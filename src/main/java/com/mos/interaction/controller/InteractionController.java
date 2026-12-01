package com.mos.interaction.controller;

import com.mos.common.BaseResponse;
import com.mos.common.ResultUtils;
import com.mos.interaction.model.dto.CancelVideoActionRequest;
import com.mos.interaction.model.dto.VideoActionRequest;
import com.mos.interaction.model.vo.TripleActionVO;
import com.mos.interaction.service.CoinService;
import com.mos.interaction.service.FavoriteService;
import com.mos.interaction.service.LikeService;
import com.mos.interaction.service.TripleActionService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 视频互动接口控制器（点赞、投币、收藏、一键三连等写操作，需登录访问）
 */
@RestController
@RequestMapping("/video")
public class InteractionController {

    private final LikeService likeService;
    private final CoinService coinService;
    private final FavoriteService favoriteService;
    private final TripleActionService tripleActionService;

    public InteractionController(
            LikeService likeService,
            CoinService coinService,
            FavoriteService favoriteService,
            TripleActionService tripleActionService) {
        this.likeService = likeService;
        this.coinService = coinService;
        this.favoriteService = favoriteService;
        this.tripleActionService = tripleActionService;
    }

    /**
     * 点赞已发布视频
     */
    @PostMapping("/like")
    public BaseResponse<Long> likeVideo(@Valid @RequestBody VideoActionRequest request) {
        return ResultUtils.success(likeService.likeVideo(request));
    }

    /**
     * 取消视频点赞
     */
    @PostMapping("/cancel/like")
    public BaseResponse<Boolean> cancelLikeVideo(@Valid @RequestBody CancelVideoActionRequest request) {
        return ResultUtils.success(likeService.cancelLikeVideo(request));
    }

    /**
     * 为已发布视频投币
     */
    @PostMapping("/coin")
    public BaseResponse<Boolean> coinVideo(@Valid @RequestBody VideoActionRequest request) {
        return ResultUtils.success(coinService.coinVideo(request));
    }

    /**
     * 收藏已发布视频
     */
    @PostMapping("/favorite")
    public BaseResponse<Long> favoriteVideo(@Valid @RequestBody VideoActionRequest request) {
        return ResultUtils.success(favoriteService.favoriteVideo(request));
    }

    /**
     * 取消视频收藏
     */
    @PostMapping("/cancel/favorite")
    public BaseResponse<Boolean> cancelFavoriteVideo(@Valid @RequestBody CancelVideoActionRequest request) {
        return ResultUtils.success(favoriteService.cancelFavoriteVideo(request));
    }

    /**
     * 一键三连（点赞 + 投币 + 收藏）
     */
    @PostMapping("/triple/action")
    public BaseResponse<TripleActionVO> tripleAction(@Valid @RequestBody VideoActionRequest request) {
        return ResultUtils.success(tripleActionService.tripleAction(request));
    }
}
