package com.mos.video.controller;

import com.mos.common.BaseResponse;
import com.mos.common.ResultUtils;
import com.mos.video.model.vo.CategoryVO;
import com.mos.video.service.CategoryService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 视频分区接口控制器
 */
@RestController
@RequestMapping("/category")
public class CategoryController {

    private final CategoryService categoryService;

    public CategoryController(CategoryService categoryService) {
        this.categoryService = categoryService;
    }

    /**
     * 获取所有有效视频分区列表
     */
    @GetMapping("/list")
    public BaseResponse<List<CategoryVO>> list() {
        return ResultUtils.success(categoryService.listCategories());
    }
}
