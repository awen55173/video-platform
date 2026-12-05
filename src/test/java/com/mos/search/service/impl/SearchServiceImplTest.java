package com.mos.search.service.impl;

import com.mos.testsupport.UnitTest;
import com.mos.common.BusinessException;
import com.mos.common.ErrorCode;
import com.mos.common.PageResult;
import com.mos.search.model.doc.SearchIndexConstants;
import com.mos.search.model.doc.UserDoc;
import com.mos.search.model.doc.VideoDoc;
import com.mos.search.model.vo.UserSearchVO;
import com.mos.search.model.vo.VideoSearchVO;
import com.mos.search.service.SearchService;
import com.mos.video.service.VideoLookup;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.elasticsearch.client.elc.NativeQuery;
import org.springframework.data.elasticsearch.core.ElasticsearchOperations;
import org.springframework.data.elasticsearch.core.SearchHit;
import org.springframework.data.elasticsearch.core.SearchHits;
import org.springframework.data.elasticsearch.core.mapping.IndexCoordinates;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@UnitTest
class SearchServiceImplTest {

    @Test
    @SuppressWarnings("unchecked")
    void searchVideosFiltersOutUnpublishedDocumentsAndPreservesPublishedOrder() {
        ElasticsearchOperations esOps = mock(ElasticsearchOperations.class);
        VideoLookup videoLookup = mock(VideoLookup.class);
        SearchServiceImpl service = new SearchServiceImpl(esOps, videoLookup);

        VideoDoc published = VideoDoc.builder()
                .id(2001L)
                .userId(1001L)
                .nickname("UP主")
                .title("弹幕视频教程")
                .description("实时弹幕网关")
                .tags(List.of("弹幕", "Java"))
                .coverUrl("/media/c1.png")
                .duration(90.0)
                .viewCount(100L)
                .bulletCount(25L)
                .createTime(LocalDateTime.of(2026, 12, 5, 10, 0))
                .build();
        VideoDoc offlineStale = VideoDoc.builder()
                .id(2002L)
                .userId(1002L)
                .nickname("已下架UP")
                .title("旧弹幕视频")
                .build();

        SearchHit<VideoDoc> hit1 = mock(SearchHit.class);
        when(hit1.getContent()).thenReturn(published);
        SearchHit<VideoDoc> hit2 = mock(SearchHit.class);
        when(hit2.getContent()).thenReturn(offlineStale);
        SearchHits<VideoDoc> hits = mock(SearchHits.class);
        when(hits.getSearchHits()).thenReturn(List.of(hit1, hit2));
        when(hits.getTotalHits()).thenReturn(2L);

        IndexCoordinates videoIndex = IndexCoordinates.of(SearchIndexConstants.VIDEO_INDEX_ALIAS);
        when(esOps.search(any(NativeQuery.class), eq(VideoDoc.class), eq(videoIndex))).thenReturn(hits);
        when(videoLookup.findPublishedIds(List.of(2001L, 2002L))).thenReturn(Set.of(2001L));

        PageResult<VideoSearchVO> result = service.searchVideos(" 弹幕 ", 1, 10);

        ArgumentCaptor<NativeQuery> queryCaptor = ArgumentCaptor.forClass(NativeQuery.class);
        verify(esOps).search(queryCaptor.capture(), eq(VideoDoc.class), eq(videoIndex));
        NativeQuery sentQuery = queryCaptor.getValue();
        assertEquals(0, sentQuery.getPageable().getPageNumber());
        assertEquals(10, sentQuery.getPageable().getPageSize());
        assertEquals("弹幕", sentQuery.getQuery().multiMatch().query());

        assertEquals(1, result.getCurrent());
        assertEquals(10, result.getPageSize());
        assertEquals(1L, result.getTotal());
        assertEquals(1, result.getRecords().size());
        VideoSearchVO vo = result.getRecords().get(0);
        assertEquals(2001L, vo.videoId());
        assertEquals("弹幕视频教程", vo.title());
        assertEquals(List.of("弹幕", "Java"), vo.tags());
    }

    @Test
    @SuppressWarnings("unchecked")
    void searchUsersMapsResultsAndReturnsEmptyWhenNoHits() {
        ElasticsearchOperations esOps = mock(ElasticsearchOperations.class);
        VideoLookup videoLookup = mock(VideoLookup.class);
        SearchServiceImpl service = new SearchServiceImpl(esOps, videoLookup);

        UserDoc doc = UserDoc.builder()
                .id(1001L)
                .nickname("弹幕架构师")
                .avatar("/media/a1.png")
                .description("后端开发")
                .followers(500L)
                .videoCount(8L)
                .build();
        SearchHit<UserDoc> hit = mock(SearchHit.class);
        when(hit.getContent()).thenReturn(doc);
        SearchHits<UserDoc> hits = mock(SearchHits.class);
        when(hits.getSearchHits()).thenReturn(List.of(hit));
        when(hits.getTotalHits()).thenReturn(1L);

        IndexCoordinates userIndex = IndexCoordinates.of(SearchIndexConstants.USER_INDEX_ALIAS);
        when(esOps.search(any(NativeQuery.class), eq(UserDoc.class), eq(userIndex))).thenReturn(hits);

        PageResult<UserSearchVO> result = service.searchUsers("架构师", 2, 5);
        assertEquals(2, result.getCurrent());
        assertEquals(5, result.getPageSize());
        assertEquals(1L, result.getTotal());
        assertEquals(1, result.getRecords().size());
        assertEquals("弹幕架构师", result.getRecords().get(0).nickname());
        assertEquals(500L, result.getRecords().get(0).followers());
        verifyNoInteractions(videoLookup);

        SearchHits<VideoDoc> emptyVideoHits = mock(SearchHits.class);
        when(emptyVideoHits.getSearchHits()).thenReturn(List.of());
        when(esOps.search(any(NativeQuery.class), eq(VideoDoc.class),
                eq(IndexCoordinates.of(SearchIndexConstants.VIDEO_INDEX_ALIAS)))).thenReturn(emptyVideoHits);
        PageResult<VideoSearchVO> emptyResult = service.searchVideos("不存在", null, null);
        assertTrue(emptyResult.getRecords().isEmpty());
        assertEquals(0L, emptyResult.getTotal());
        assertEquals(SearchService.DEFAULT_CURRENT, emptyResult.getCurrent());
        assertEquals(SearchService.DEFAULT_PAGE_SIZE, emptyResult.getPageSize());
    }

    @Test
    void rejectsInvalidSearchBoundariesAndMissingElasticsearchBean() {
        ElasticsearchOperations esOps = mock(ElasticsearchOperations.class);
        VideoLookup videoLookup = mock(VideoLookup.class);
        SearchServiceImpl service = new SearchServiceImpl(esOps, videoLookup);

        assertParamsError(() -> service.searchVideos(null, 1, 20));
        assertParamsError(() -> service.searchVideos("   ", 1, 20));
        assertParamsError(() -> service.searchUsers("a".repeat(SearchService.MAX_KEYWORD_LENGTH + 1), 1, 20));
        assertParamsError(() -> service.searchVideos("弹幕", 0, 20));
        assertParamsError(() -> service.searchVideos("弹幕", 1, 0));
        assertParamsError(() -> service.searchVideos("弹幕", 1, SearchService.MAX_PAGE_SIZE + 1));
        assertParamsError(() -> service.searchVideos("弹幕", 21, 50));

        SearchServiceImpl disabledService = new SearchServiceImpl((ElasticsearchOperations) null, videoLookup);
        BusinessException ex = assertThrows(BusinessException.class,
                () -> disabledService.searchVideos("弹幕", 1, 10));
        assertEquals(ErrorCode.SYSTEM_ERROR.getCode(), ex.getCode());
    }

    private static void assertParamsError(Runnable action) {
        BusinessException ex = assertThrows(BusinessException.class, action::run);
        assertEquals(ErrorCode.PARAMS_ERROR.getCode(), ex.getCode());
    }
}
