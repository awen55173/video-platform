-- V5: 文件上传与观看历史表（upload_session / file / user_video_history）

CREATE TABLE IF NOT EXISTS `upload_session` (
    `upload_id`   CHAR(36)    CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    `owner_id`    BIGINT                                            NOT NULL,
    `file_hash`   VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    `size_bytes`  BIGINT                                            NOT NULL,
    `file_type`   VARCHAR(16)                                       NOT NULL,
    `status`      VARCHAR(16)                                       NOT NULL,
    `fence`       BIGINT                                            NOT NULL DEFAULT 0,
    `lease_until` DATETIME(3)                                       NULL,
    `file_url`    VARCHAR(2048)                                     NULL,
    `create_time` DATETIME(3)                                       NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    `update_time` DATETIME(3)                                       NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    `expires_at`  DATETIME(3)                                       NOT NULL,
    `cleaned_at`  DATETIME(3)                                       NULL,
    PRIMARY KEY (`upload_id`),
    KEY `idx_upload_owner_hash_size` (`owner_id`, `file_hash`, `size_bytes`),
    KEY `idx_upload_cleanup` (`expires_at`, `cleaned_at`),
    CONSTRAINT `ck_upload_status` CHECK (`status` IN ('UPLOADING', 'MERGING', 'COMPLETE')),
    CONSTRAINT `ck_upload_size` CHECK (`size_bytes` BETWEEN 1 AND 3221225472)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE IF NOT EXISTS `file` (
    `file_id`     BIGINT                                            NOT NULL,
    `file_hash`   VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    `size_bytes`  BIGINT                                            NOT NULL DEFAULT 0,
    `file_url`    VARCHAR(2048)                                     NOT NULL DEFAULT '',
    `create_time` DATETIME(3)                                       NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    `update_time` DATETIME(3)                                       NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    `is_delete`   TINYINT                                           NOT NULL DEFAULT 0,
    PRIMARY KEY (`file_id`),
    KEY `idx_file_hash` (`file_hash`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE IF NOT EXISTS `user_video_history` (
    `user_id`          BIGINT      NOT NULL,
    `video_id`         BIGINT      NOT NULL,
    `position_seconds` DOUBLE      NOT NULL DEFAULT 0,
    `watched_at`       DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (`user_id`, `video_id`),
    KEY `idx_history_user_watched` (`user_id`, `watched_at`, `video_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
