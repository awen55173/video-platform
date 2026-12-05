package com.mos.search.service.impl;

import co.elastic.clients.elasticsearch._types.query_dsl.MultiMatchQuery;
import co.elastic.clients.elasticsearch._types.query_dsl.Query;
import com.mos.common.ErrorCode;
import com.mos.common.PageResult;
import com.mos.common.ThrowUtils;
import com.mos.search.model.doc.SearchIndexConstants;
import com.mos.search.model.doc.UserDoc;
import com.mos.search.model.doc.VideoDoc;
import com.mos.search.model.vo.UserSearchVO;
import com.mos.search.model.vo.VideoSearchVO;
import com.mos.search.service.SearchService;
import com.mos.video.service.VideoLookup;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.elasticsearch.client.elc.NativeQuery;
import org.springframework.data.elasticsearch.core.ElasticsearchOperations;
import org.springframework.data.elasticsearch.core.SearchHit;
import org.springframework.data.elasticsearch.core.SearchHits;
import org.springframework.data.elasticsearch.core.mapping.IndexCoordinates;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Set;
import java.util.function.Supplier;

/**
 * 基于 Elasticsearch 的视频与用户全文搜索实现（参数边界校验 + Builder 查询 + 已发布二次校验）
 */
@Service
public class SearchServiceImpl implements SearchService {

    private static final List<String> VIDEO_SEARCH_FIELDS = List.of(
            "title^3",
            "tags^2",
            "description",
            "nickname"
    );

    private static final List<String> USER_SEARCH_FIELDS = List.of(
            "nickname^3",
            "description"
    );

    private final Supplier<ElasticsearchOperations> elasticsearchOperationsSupplier;
    private final VideoLookup videoLookup;

    @Autowired
    public SearchServiceImpl(
            ObjectProvider<ElasticsearchOperations> elasticsearchOperationsProvider,
            VideoLookup videoLookup) {
        this(elasticsearchOperationsProvider::getIfAvailable, videoLookup);
    }

    SearchServiceImpl(ElasticsearchOperations elasticsearchOperations, VideoLookup videoLookup) {
        this(() -> elasticsearchOperations, videoLookup);
    }

    private SearchServiceImpl(
            Supplier<ElasticsearchOperations> elasticsearchOperationsSupplier,
            VideoLookup videoLookup) {
        this.elasticsearchOperationsSupplier = elasticsearchOperationsSupplier;
        this.videoLookup = videoLookup;
    }

    @Override
    public PageResult<VideoSearchVO> searchVideos(String keyword, Integer current, Integer pageSize) {
        SearchParams params = validateAndNormalize(keyword, current, pageSize);
        ElasticsearchOperations esOps = requireElasticsearchOperations();

        NativeQuery query = buildMultiMatchQuery(
                params.keyword(), VIDEO_SEARCH_FIELDS, params.current(), params.pageSize());
        SearchHits<VideoDoc> hits = esOps.search(
                query, VideoDoc.class, IndexCoordinates.of(SearchIndexConstants.VIDEO_INDEX_ALIAS));

        List<VideoDoc> docs = hits.getSearchHits().stream()
                .map(SearchHit::getContent)
                .toList();
        if (docs.isEmpty()) {
            return PageResult.<VideoSearchVO>builder()
                    .current(params.current())
                    .pageSize(params.pageSize())
                    .total(0L)
                    .records(List.of())
                    .build();
        }

        List<Long> candidateIds = docs.stream()
                .map(VideoDoc::getId)
                .filter(id -> id != null && id > 0)
                .toList();
        // 同步存在秒级延迟时，返回前用 MySQL 权威状态再过滤一次已下架/已删除视频
        Set<Long> publishedIds = videoLookup.findPublishedIds(candidateIds);
        List<VideoSearchVO> records = docs.stream()
                .filter(doc -> doc.getId() != null && publishedIds.contains(doc.getId()))
                .map(VideoSearchVO::from)
                .toList();
        long filteredOut = docs.size() - records.size();
        long total = Math.max(records.size(), hits.getTotalHits() - filteredOut);

        return PageResult.<VideoSearchVO>builder()
                .current(params.current())
                .pageSize(params.pageSize())
                .total(total)
                .records(records)
                .build();
    }

    @Override
    public PageResult<UserSearchVO> searchUsers(String keyword, Integer current, Integer pageSize) {
        SearchParams params = validateAndNormalize(keyword, current, pageSize);
        ElasticsearchOperations esOps = requireElasticsearchOperations();

        NativeQuery query = buildMultiMatchQuery(
                params.keyword(), USER_SEARCH_FIELDS, params.current(), params.pageSize());
        SearchHits<UserDoc> hits = esOps.search(
                query, UserDoc.class, IndexCoordinates.of(SearchIndexConstants.USER_INDEX_ALIAS));

        List<UserSearchVO> records = hits.getSearchHits().stream()
                .map(SearchHit::getContent)
                .map(UserSearchVO::from)
                .toList();

        return PageResult.<UserSearchVO>builder()
                .current(params.current())
                .pageSize(params.pageSize())
                .total(hits.getTotalHits())
                .records(records)
                .build();
    }

    private ElasticsearchOperations requireElasticsearchOperations() {
        ElasticsearchOperations operations = elasticsearchOperationsSupplier.get();
        ThrowUtils.throwIf(operations == null, ErrorCode.SYSTEM_ERROR, "搜索服务未启用");
        return operations;
    }

    private static NativeQuery buildMultiMatchQuery(
            String keyword,
            List<String> fields,
            int current,
            int pageSize) {
        Query esQuery = MultiMatchQuery.of(m -> m
                .query(keyword)
                .fields(fields)
        )._toQuery();
        return NativeQuery.builder()
                .withQuery(esQuery)
                .withPageable(PageRequest.of(current - 1, pageSize))
                .build();
    }

    private static SearchParams validateAndNormalize(String keyword, Integer current, Integer pageSize) {
        ThrowUtils.throwIf(keyword == null || keyword.isBlank(),
                ErrorCode.PARAMS_ERROR, "搜索关键词不能为空");
        String trimmedKeyword = keyword.trim();
        ThrowUtils.throwIf(trimmedKeyword.length() > MAX_KEYWORD_LENGTH,
                ErrorCode.PARAMS_ERROR, "搜索关键词长度不能超过 " + MAX_KEYWORD_LENGTH + " 个字符");

        int resolvedCurrent = current == null ? DEFAULT_CURRENT : current;
        int resolvedPageSize = pageSize == null ? DEFAULT_PAGE_SIZE : pageSize;
        ThrowUtils.throwIf(resolvedCurrent < 1, ErrorCode.PARAMS_ERROR, "页码必须大于等于 1");
        ThrowUtils.throwIf(resolvedPageSize < 1 || resolvedPageSize > MAX_PAGE_SIZE,
                ErrorCode.PARAMS_ERROR, "每页条数必须在 1 到 " + MAX_PAGE_SIZE + " 之间");
        ThrowUtils.throwIf((long) resolvedCurrent * resolvedPageSize > MAX_RESULT_WINDOW,
                ErrorCode.PARAMS_ERROR, "搜索结果深度不能超过 " + MAX_RESULT_WINDOW + " 条");
        return new SearchParams(trimmedKeyword, resolvedCurrent, resolvedPageSize);
    }

    private record SearchParams(String keyword, int current, int pageSize) {
    }
}
