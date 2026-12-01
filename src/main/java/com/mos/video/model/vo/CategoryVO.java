package com.mos.video.model.vo;

import com.mos.video.model.entity.Category;
import lombok.Builder;
import lombok.Data;

/**
 * 视频分区视图对象
 */
@Data
@Builder
public class CategoryVO {

    private Integer categoryId;
    private String categoryName;
    private Integer sortOrder;

    public static CategoryVO from(Category category) {
        return CategoryVO.builder()
                .categoryId(category.getCategoryId())
                .categoryName(category.getCategoryName())
                .sortOrder(category.getSortOrder() == null ? 0 : category.getSortOrder())
                .build();
    }
}
