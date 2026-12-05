package com.mos.search.service;

import com.mos.common.PageResult;
import com.mos.search.model.vo.UserSearchVO;
import com.mos.search.model.vo.VideoSearchVO;

/**
 * 视频与用户全文搜索服务接口
 */
public interface SearchService {

    int MAX_KEYWORD_LENGTH = 50;
    int DEFAULT_CURRENT = 1;
    int DEFAULT_PAGE_SIZE = 20;
    int MAX_PAGE_SIZE = 50;
    int MAX_RESULT_WINDOW = 1000;

    /**
     * 按关键词全文搜索已发布视频
     */
    PageResult<VideoSearchVO> searchVideos(String keyword, Integer current, Integer pageSize);

    /**
     * 按关键词全文搜索用户
     */
    PageResult<UserSearchVO> searchUsers(String keyword, Integer current, Integer pageSize);
}
