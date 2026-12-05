package com.mos.media.service.impl;

import com.mos.testsupport.UnitTest;
import com.mos.common.BusinessException;
import com.mos.common.ErrorCode;
import com.mos.config.TestUploadObjectsConfig.InMemoryUploadObjects;
import com.mos.media.service.MediaThumbnails;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

@UnitTest
class MediaThumbnailsImplTest {

    private InMemoryUploadObjects uploadObjects;
    private MediaThumbnailsImpl mediaThumbnails;

    @BeforeEach
    void setUp() {
        uploadObjects = spy(new InMemoryUploadObjects(Clock.system(ZoneOffset.UTC)));
        mediaThumbnails = new MediaThumbnailsImpl(uploadObjects);
    }

    @Test
    void scalesImageProportionallyAndCachesResultByObjectEtagAndWidth() throws Exception {
        byte[] pngBytes = createTestPng(800, 400);
        uploadObjects.putObject("cover_1.png", pngBytes, "image/png");

        MediaThumbnails.ThumbnailData first = mediaThumbnails.getOrCreateThumbnail("cover_1.png", "etag-1", 320);
        assertEquals("image/png", first.contentType());

        BufferedImage decoded = ImageIO.read(new ByteArrayInputStream(first.bytes()));
        assertNotNull(decoded);
        assertEquals(320, decoded.getWidth());
        assertEquals(160, decoded.getHeight());

        // 命中 LRU 缓存，不应再次打开存储流
        MediaThumbnails.ThumbnailData cached = mediaThumbnails.getOrCreateThumbnail("cover_1.png", "etag-1", 320);
        assertSame(first, cached);
        verify(uploadObjects, times(1)).openObjectStream(eq("cover_1.png"), eq(0L), any());

        // ETag 变化后重新生成
        MediaThumbnails.ThumbnailData refreshed = mediaThumbnails.getOrCreateThumbnail("cover_1.png", "etag-2", 320);
        assertNotNull(refreshed);
        verify(uploadObjects, times(2)).openObjectStream(eq("cover_1.png"), eq(0L), any());
    }

    @Test
    void doesNotUpscaleSmallerImagesAndRejectsInvalidWidthsOrCorruptImages() throws Exception {
        byte[] smallJpg = createTestJpg(100, 50);
        uploadObjects.putObject("cover_small.jpg", smallJpg, "image/jpeg");

        MediaThumbnails.ThumbnailData thumb = mediaThumbnails.getOrCreateThumbnail("cover_small.jpg", "e1", 640);
        assertEquals("image/jpeg", thumb.contentType());
        BufferedImage decoded = ImageIO.read(new ByteArrayInputStream(thumb.bytes()));
        assertEquals(100, decoded.getWidth());
        assertEquals(50, decoded.getHeight());

        BusinessException badWidth = assertThrows(BusinessException.class,
                () -> mediaThumbnails.getOrCreateThumbnail("cover_small.jpg", "e1", 200));
        assertEquals(ErrorCode.PARAMS_ERROR.getCode(), badWidth.getCode());

        BusinessException nonImage = assertThrows(BusinessException.class,
                () -> mediaThumbnails.getOrCreateThumbnail("video_1.mp4", "e1", 160));
        assertEquals(ErrorCode.PARAMS_ERROR.getCode(), nonImage.getCode());

        uploadObjects.putObject("corrupt.png", "not-real-png".getBytes(StandardCharsets.UTF_8), "image/png");
        BusinessException corruptEx = assertThrows(BusinessException.class,
                () -> mediaThumbnails.getOrCreateThumbnail("corrupt.png", "e2", 160));
        assertEquals(ErrorCode.PARAMS_ERROR.getCode(), corruptEx.getCode());
        verify(uploadObjects, times(1)).openObjectStream(eq("corrupt.png"), anyLong(), any());
    }

    private byte[] createTestPng(int width, int height) throws Exception {
        BufferedImage img = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        g.setColor(new Color(0, 161, 214, 200));
        g.fillRect(0, 0, width, height);
        g.dispose();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(img, "png", out);
        return out.toByteArray();
    }

    private byte[] createTestJpg(int width, int height) throws Exception {
        BufferedImage img = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setColor(Color.ORANGE);
        g.fillRect(0, 0, width, height);
        g.dispose();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(img, "jpg", out);
        return out.toByteArray();
    }
}
