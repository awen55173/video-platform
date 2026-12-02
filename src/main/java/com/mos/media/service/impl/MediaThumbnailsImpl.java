package com.mos.media.service.impl;

import com.mos.common.BusinessException;
import com.mos.common.ErrorCode;
import com.mos.common.ThrowUtils;
import com.mos.media.MediaPolicy;
import com.mos.media.service.MediaThumbnails;
import com.mos.upload.service.UploadObjects;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 安全图片缩略图实现：有界 LRU 缓存 + 源图字节上限 + 解码前宽高像素检查（防图片炸弹）
 */
@Slf4j
@Service
public class MediaThumbnailsImpl implements MediaThumbnails {

    private final UploadObjects uploadObjects;
    private final Map<String, ThumbnailData> cache;

    public MediaThumbnailsImpl(UploadObjects uploadObjects) {
        this.uploadObjects = uploadObjects;
        this.cache = Collections.synchronizedMap(
                new LinkedHashMap<>(16, 0.75f, true) {
                    @Override
                    protected boolean removeEldestEntry(Map.Entry<String, ThumbnailData> eldest) {
                        return size() > MediaPolicy.THUMBNAIL_CACHE_MAX_ENTRIES;
                    }
                }
        );
    }

    @Override
    public ThumbnailData getOrCreateThumbnail(String objectName, String etag, int targetWidth) {
        ThrowUtils.throwIf(!MediaPolicy.isImage(objectName),
                ErrorCode.PARAMS_ERROR, "仅支持对图片生成缩略图");
        ThrowUtils.throwIf(!MediaPolicy.isAllowedThumbnailWidth(targetWidth),
                ErrorCode.PARAMS_ERROR, "不支持的缩略图宽度");

        String cacheKey = objectName + ":" + (etag == null ? "" : etag) + ":" + targetWidth;
        ThumbnailData cached = cache.get(cacheKey);
        if (cached != null) {
            return cached;
        }

        byte[] sourceBytes = readBoundedSourceBytes(objectName);
        ThumbnailData generated = renderThumbnail(objectName, sourceBytes, targetWidth);
        cache.put(cacheKey, generated);
        return generated;
    }

    private byte[] readBoundedSourceBytes(String objectName) {
        try (InputStream stream = uploadObjects.openObjectStream(objectName, 0L, null)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            long total = 0L;
            int read;
            while ((read = stream.read(buffer)) != -1) {
                total += read;
                ThrowUtils.throwIf(total > MediaPolicy.MAX_SOURCE_IMAGE_BYTES,
                        ErrorCode.PARAMS_ERROR, "源图片超过缩略图处理大小上限");
                out.write(buffer, 0, read);
            }
            return out.toByteArray();
        } catch (BusinessException ex) {
            throw ex;
        } catch (IOException ex) {
            log.error("Failed to read source image {}", objectName, ex);
            throw new BusinessException(ErrorCode.OPERATION_ERROR, "读取源图片失败");
        }
    }

    private ThumbnailData renderThumbnail(String objectName, byte[] sourceBytes, int targetWidth) {
        try (ImageInputStream iis = ImageIO.createImageInputStream(new ByteArrayInputStream(sourceBytes))) {
            ThrowUtils.throwIf(iis == null, ErrorCode.PARAMS_ERROR, "无法解析图片流");
            Iterator<ImageReader> readers = ImageIO.getImageReaders(iis);
            ThrowUtils.throwIf(!readers.hasNext(), ErrorCode.PARAMS_ERROR, "不支持的图片格式");

            ImageReader reader = readers.next();
            try {
                reader.setInput(iis, true, true);
                int srcWidth = reader.getWidth(0);
                int srcHeight = reader.getHeight(0);
                validateSourceDimensions(srcWidth, srcHeight);

                BufferedImage sourceImage = reader.read(0);
                ThrowUtils.throwIf(sourceImage == null, ErrorCode.PARAMS_ERROR, "图片解码失败");

                int outWidth = srcWidth <= targetWidth ? srcWidth : targetWidth;
                int outHeight = srcWidth <= targetWidth
                        ? srcHeight
                        : Math.max(1, (int) Math.round((double) srcHeight * targetWidth / srcWidth));

                boolean preserveAlpha = objectName.endsWith(".png") && sourceImage.getColorModel().hasAlpha();
                int imageType = preserveAlpha ? BufferedImage.TYPE_INT_ARGB : BufferedImage.TYPE_INT_RGB;
                String formatName = preserveAlpha ? "png" : "jpg";
                String contentType = preserveAlpha ? "image/png" : "image/jpeg";

                BufferedImage resized = new BufferedImage(outWidth, outHeight, imageType);
                Graphics2D g2d = resized.createGraphics();
                try {
                    g2d.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                    g2d.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
                    g2d.drawImage(sourceImage, 0, 0, outWidth, outHeight, null);
                } finally {
                    g2d.dispose();
                }

                ByteArrayOutputStream encoded = new ByteArrayOutputStream();
                boolean written = ImageIO.write(resized, formatName, encoded);
                ThrowUtils.throwIf(!written, ErrorCode.OPERATION_ERROR, "缩略图编码失败");
                return new ThumbnailData(encoded.toByteArray(), contentType);
            } finally {
                reader.dispose();
            }
        } catch (BusinessException ex) {
            throw ex;
        } catch (IOException ex) {
            log.warn("Failed to decode/render thumbnail for {}", objectName, ex);
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "无法处理该图片文件");
        }
    }

    private void validateSourceDimensions(int width, int height) {
        ThrowUtils.throwIf(width <= 0 || height <= 0,
                ErrorCode.PARAMS_ERROR, "图片宽高非法");
        ThrowUtils.throwIf(width > MediaPolicy.MAX_DECODE_DIMENSION
                        || height > MediaPolicy.MAX_DECODE_DIMENSION
                        || (long) width * height > MediaPolicy.MAX_DECODE_PIXELS,
                ErrorCode.PARAMS_ERROR, "图片尺寸超过安全限制");
    }
}
