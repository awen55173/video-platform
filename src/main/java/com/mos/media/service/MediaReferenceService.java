package com.mos.media.service;

/**
 * 媒体对象数据库引用鉴权接口（防止遍历未发布或未被引用的存储对象）
 */
public interface MediaReferenceService {

    /**
     * 判断对象名是否被已发布视频（正片或封面）或有效用户头像引用
     */
    boolean isReferenced(String objectName);
}
