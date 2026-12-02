package com.mos.upload.scheduler;

import com.mos.upload.service.UploadCleanupService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 过期分片上传定时清理触发器
 */
@Slf4j
@Component
@ConditionalOnProperty(prefix = "mos.scheduling", name = "enabled", havingValue = "true", matchIfMissing = true)
public class UploadCleanupScheduler {

    private final UploadCleanupService uploadCleanupService;

    public UploadCleanupScheduler(UploadCleanupService uploadCleanupService) {
        this.uploadCleanupService = uploadCleanupService;
    }

    /**
     * 按固定间隔小批量清理超过宽限期的上传会话与孤儿对象
     */
    @Scheduled(fixedDelayString = "${mos.upload.cleanup-interval-ms:60000}")
    public void runCleanup() {
        int cleaned = uploadCleanupService.cleanupExpiredSessions();
        if (cleaned > 0) {
            log.info("Cleaned {} expired upload sessions", cleaned);
        }
    }
}
