package com.mos.video.service;

import com.mos.video.model.vo.CategoryVO;

import java.util.List;

/**
 * 视频分区服务接口
 */
public interface CategoryService {

    /**
     * 查询所有未删除的分区列表（按 sort_order 升序）
     */
    List<CategoryVO> listCategories();
}
