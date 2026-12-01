package com.mos.video.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.mos.video.model.entity.Category;
import com.mos.video.model.vo.CategoryVO;
import com.mos.video.repository.CategoryMapper;
import com.mos.video.service.CategoryService;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 视频分区服务实现
 */
@Service
public class CategoryServiceImpl implements CategoryService {

    private final CategoryMapper categoryMapper;

    public CategoryServiceImpl(CategoryMapper categoryMapper) {
        this.categoryMapper = categoryMapper;
    }

    @Override
    public List<CategoryVO> listCategories() {
        return categoryMapper.selectList(
                        new LambdaQueryWrapper<Category>()
                                .orderByAsc(Category::getSortOrder)
                                .orderByAsc(Category::getCategoryId))
                .stream()
                .map(CategoryVO::from)
                .toList();
    }
}
