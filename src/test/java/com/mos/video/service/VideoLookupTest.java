package com.mos.video.service;

import com.mos.testsupport.UnitTest;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.mos.common.BusinessException;
import com.mos.common.ErrorCode;
import com.mos.video.model.entity.Video;
import com.mos.video.model.enums.VideoStatus;
import com.mos.video.repository.VideoMapper;
import com.mos.video.service.impl.VideoLookupImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentMatchers;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@UnitTest
class VideoLookupTest {

    @Mock
    private VideoMapper videoMapper;

    private VideoLookup videoLookup;

    @BeforeEach
    void setUp() {
        videoLookup = new VideoLookupImpl(videoMapper);
    }

    @Test
    void requireExistsReturnsVideoWhenFound() {
        Video expected = buildVideo(200001L, VideoStatus.PENDING_REVIEW.getCode());
        when(videoMapper.selectById(200001L)).thenReturn(expected);

        Video actual = videoLookup.requireExists(200001L);

        assertSame(expected, actual);
        verify(videoMapper).selectById(200001L);
    }

    @Test
    void requireExistsRejectsInvalidIdsWithoutQueryingMapper() {
        for (Long invalidId : Arrays.asList(null, 0L, -10L)) {
            BusinessException ex = assertThrows(BusinessException.class, () -> videoLookup.requireExists(invalidId));
            assertEquals(ErrorCode.PARAMS_ERROR.getCode(), ex.getCode());
        }
        verify(videoMapper, never()).selectById(any());
    }

    @Test
    void requireExistsThrowsNotFoundWhenMissing() {
        when(videoMapper.selectById(999999L)).thenReturn(null);

        BusinessException ex = assertThrows(BusinessException.class, () -> videoLookup.requireExists(999999L));

        assertEquals(ErrorCode.NOT_FOUND_ERROR.getCode(), ex.getCode());
    }

    @Test
    void requirePublishedReturnsVideoWhenPublished() {
        Video expected = buildVideo(200001L, VideoStatus.PUBLISHED.getCode());
        when(videoMapper.selectById(200001L)).thenReturn(expected);

        Video actual = videoLookup.requirePublished(200001L);

        assertSame(expected, actual);
    }

    @Test
    void requirePublishedRejectsUnpublishedOrMissingVideo() {
        when(videoMapper.selectById(200002L)).thenReturn(buildVideo(200002L, VideoStatus.OFFLINE.getCode()));
        when(videoMapper.selectById(200003L)).thenReturn(buildVideo(200003L, VideoStatus.PENDING_REVIEW.getCode()));
        when(videoMapper.selectById(200004L)).thenReturn(buildVideo(200004L, null));
        when(videoMapper.selectById(200005L)).thenReturn(null);

        for (Long id : List.of(200002L, 200003L, 200004L, 200005L)) {
            BusinessException ex = assertThrows(BusinessException.class, () -> videoLookup.requirePublished(id));
            assertEquals(ErrorCode.NOT_FOUND_ERROR.getCode(), ex.getCode());
        }
    }

    @Test
    void requirePublishedRejectsInvalidId() {
        BusinessException ex = assertThrows(BusinessException.class, () -> videoLookup.requirePublished(0L));
        assertEquals(ErrorCode.PARAMS_ERROR.getCode(), ex.getCode());
        verify(videoMapper, never()).selectById(any());
    }

    @Test
    void lockPublishedUsesForUpdateQueryWithPublishedStatus() {
        Video expected = buildVideo(200001L, VideoStatus.PUBLISHED.getCode());
        when(videoMapper.selectByIdAndStatusForUpdate(200001L, VideoStatus.PUBLISHED.getCode())).thenReturn(expected);

        Video actual = videoLookup.lockPublished(200001L);

        assertSame(expected, actual);
        verify(videoMapper).selectByIdAndStatusForUpdate(200001L, VideoStatus.PUBLISHED.getCode());
    }

    @Test
    void lockPublishedThrowsNotFoundWhenNullAndRejectsInvalidId() {
        when(videoMapper.selectByIdAndStatusForUpdate(200002L, VideoStatus.PUBLISHED.getCode())).thenReturn(null);

        BusinessException notFound = assertThrows(BusinessException.class, () -> videoLookup.lockPublished(200002L));
        assertEquals(ErrorCode.NOT_FOUND_ERROR.getCode(), notFound.getCode());

        BusinessException invalid = assertThrows(BusinessException.class, () -> videoLookup.lockPublished(-1L));
        assertEquals(ErrorCode.PARAMS_ERROR.getCode(), invalid.getCode());
    }

    @Test
    void lockExistingUsesForUpdateQueryAndValidatesResult() {
        Video expected = buildVideo(200001L, VideoStatus.OFFLINE.getCode());
        when(videoMapper.selectByIdForUpdate(200001L)).thenReturn(expected);
        when(videoMapper.selectByIdForUpdate(200002L)).thenReturn(null);

        Video actual = videoLookup.lockExisting(200001L);
        assertSame(expected, actual);

        BusinessException notFound = assertThrows(BusinessException.class, () -> videoLookup.lockExisting(200002L));
        assertEquals(ErrorCode.NOT_FOUND_ERROR.getCode(), notFound.getCode());

        BusinessException invalid = assertThrows(BusinessException.class, () -> videoLookup.lockExisting(null));
        assertEquals(ErrorCode.PARAMS_ERROR.getCode(), invalid.getCode());
    }

    @Test
    void findPublishedIdsSkipsMapperForNullEmptyOrOnlyInvalidIds() {
        assertTrue(videoLookup.findPublishedIds(null).isEmpty());
        assertTrue(videoLookup.findPublishedIds(Collections.emptyList()).isEmpty());
        assertTrue(videoLookup.findPublishedIds(Arrays.asList(null, 0L, -5L)).isEmpty());
        verify(videoMapper, never()).selectList(any());
    }

    @Test
    void findPublishedIdsReturnsReturnedPublishedIds() {
        Video v1 = buildVideo(200001L, VideoStatus.PUBLISHED.getCode());
        Video v3 = buildVideo(200003L, VideoStatus.PUBLISHED.getCode());
        when(videoMapper.selectList(ArgumentMatchers.<Wrapper<Video>>any())).thenReturn(List.of(v1, v3));

        Set<Long> publishedIds = videoLookup.findPublishedIds(Arrays.asList(200001L, 200002L, 200003L, null, -1L, 200001L));

        assertEquals(Set.of(200001L, 200003L), publishedIds);
        verify(videoMapper).selectList(ArgumentMatchers.<Wrapper<Video>>any());
    }

    private Video buildVideo(Long videoId, Integer status) {
        Video video = new Video();
        video.setVideoId(videoId);
        video.setUserId(100001L);
        video.setStatus(status);
        video.setIsDelete(0);
        return video;
    }
}
