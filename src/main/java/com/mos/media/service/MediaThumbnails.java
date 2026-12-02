package com.mos.media.service;

/**
 * 安全图片缩略图生成与缓存服务接口
 */
public interface MediaThumbnails {

    /**
     * 编码后的缩略图字节与内容类型
     */
    record ThumbnailData(byte[] bytes, String contentType) {
    }

    /**
     * 获取或生成指定目标宽度的缩略图（仅允许白名单宽度，防图片炸弹）
     */
    ThumbnailData getOrCreateThumbnail(String objectName, String etag, int targetWidth);
}
