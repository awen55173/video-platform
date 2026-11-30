-- V4: 弹幕域核心表（bullet / deleted_bullet）

CREATE TABLE IF NOT EXISTS `bullet` (
    `bullet_id`     BIGINT       NOT NULL,
    `video_id`      BIGINT       NOT NULL,
    `user_id`       BIGINT       NOT NULL,
    `content`       VARCHAR(512) NOT NULL DEFAULT '',
    `color`         VARCHAR(32)  NOT NULL DEFAULT '#FFFFFF',
    `playback_time` DOUBLE       NOT NULL DEFAULT 0,
    `like_count`    BIGINT       NOT NULL DEFAULT 0,
    `create_time`   DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (`bullet_id`),
    KEY `idx_bullet_video_playback` (`video_id`, `playback_time`, `bullet_id`),
    KEY `idx_bullet_video_created` (`video_id`, `create_time`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE IF NOT EXISTS `deleted_bullet` (
    `bullet_id`    BIGINT                                        NOT NULL,
    `video_id`     BIGINT                                        NOT NULL,
    `user_id`      BIGINT                                        NOT NULL,
    `payload_hash` CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    `deleted_at`   DATETIME(3)                                   NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (`bullet_id`),
    KEY `idx_deleted_bullet_video_deleted` (`video_id`, `deleted_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
