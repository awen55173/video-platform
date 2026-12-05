package com.mos.creator.model.vo;

import lombok.Builder;
import lombok.Data;

import java.util.List;

/**
 * 创作者工作台切片分页响应（基于 LIMIT+1 的 hasMore 判定，免额外 COUNT 查询）
 */
@Data
@Builder
public class CreatorPageVO<T> {

    private int page;
    private int pageSize;
    private boolean hasMore;
    private List<T> items;
}
