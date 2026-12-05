package com.mos.upload.service.impl;

import com.mos.testsupport.UnitTest;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.mos.common.BusinessException;
import com.mos.common.ErrorCode;
import com.mos.upload.model.entity.UploadSession;
import com.mos.upload.model.vo.UploadedChunkInfo;
import com.mos.upload.repository.UploadSessionMapper;
import com.mos.upload.service.UploadObjects;
import com.mos.video.repository.VideoMapper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@UnitTest
class UploadCleanupServiceTest {

    @Mock
    private UploadSessionMapper uploadSessionMapper;

    @Mock
    private VideoMapper videoMapper;

    @Mock
    private UploadObjects uploadObjects;

    private UploadCleanupServiceImpl cleanupService;

    @BeforeAll
    static void initLambdaCache() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), UploadSession.class);
    }

    @BeforeEach
    void setUp() {
        Clock fixedClock = Clock.fixed(Instant.parse("2026-12-02T08:00:00Z"), ZoneOffset.UTC);
        cleanupService = new UploadCleanupServiceImpl(uploadSessionMapper, videoMapper, uploadObjects, fixedClock);
    }

    @Test
    void leavesCleanedAtNullOnFailureForRetryWhileContinuingOtherSessions() {
        UploadSession failing = session("u-fail", null);
        UploadSession succeeding = session("u-ok", "/media/upload_u-ok_1.mp4");

        when(uploadSessionMapper.selectList(any())).thenReturn(List.of(failing, succeeding));
        when(uploadObjects.listChunks("u-fail")).thenReturn(List.of(
                new UploadedChunkInfo(0, "uploads/u-fail/chunks/0", 1024L, "e0")
        ));
        doThrow(new BusinessException(ErrorCode.OPERATION_ERROR, "MinIO 临时故障"))
                .when(uploadObjects).removeObject("uploads/u-fail/chunks/0");

        when(uploadObjects.listChunks("u-ok")).thenReturn(List.of(
                new UploadedChunkInfo(0, "uploads/u-ok/chunks/0", 1024L, "e1")
        ));
        when(uploadObjects.listObjectKeysByPrefix("upload_u-ok_")).thenReturn(List.of("upload_u-ok_1.mp4"));
        when(videoMapper.exists(any())).thenReturn(false);
        when(uploadSessionMapper.update(isNull(), any())).thenReturn(1);

        int cleaned = cleanupService.cleanupExpiredSessions();

        assertEquals(1, cleaned);
        verify(uploadObjects).removeObject("uploads/u-ok/chunks/0");
        verify(uploadObjects).removeObject("upload_u-ok_1.mp4");
        // 仅成功的那 1 条会写入 cleaned_at，失败的留待下次调度重试
        verify(uploadSessionMapper, times(1)).update(isNull(), any());
    }

    private UploadSession session(String uploadId, String fileUrl) {
        UploadSession s = new UploadSession();
        s.setUploadId(uploadId);
        s.setFileUrl(fileUrl);
        s.setExpiresAt(LocalDateTime.of(2026, 12, 2, 7, 0, 0));
        return s;
    }
}
