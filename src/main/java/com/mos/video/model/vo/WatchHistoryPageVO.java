package com.mos.video.model.vo;

import lombok.Builder;
import lombok.Data;

import java.util.List;

/**
 * 观看历史切片分页响应（基于 LIMIT+1 判定 hasMore）
 */
@Data
@Builder
public class WatchHistoryPageVO {

    private int page;
    private int pageSize;
    private boolean hasMore;
    private List<WatchHistoryItemVO> items;
}
