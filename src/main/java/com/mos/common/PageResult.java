package com.mos.common;

import lombok.Builder;
import lombok.Data;

import java.util.List;

/**
 * 统一分页响应模型
 */
@Data
@Builder
public class PageResult<T> {

    private int current;
    private int pageSize;
    private long total;
    private List<T> records;
}
