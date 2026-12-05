package com.mos.search.service;

import com.mos.search.model.vo.SearchRebuildResultVO;

/**
 * Elasticsearch 全量索引重建服务接口（主键游标扫描 + 新建索引批量导入 + 原子别名切换）
 */
public interface SearchIndexRebuildService {

    int BATCH_SIZE = 500;

    /**
     * 执行全量重建视频与用户 ES 索引（内部/启动期调用入口）
     */
    SearchRebuildResultVO rebuildAll();

    /**
     * 校验管理员权限后执行全量重建（HTTP 管理接口入口）
     */
    SearchRebuildResultVO rebuildAllAsAdmin();
}
