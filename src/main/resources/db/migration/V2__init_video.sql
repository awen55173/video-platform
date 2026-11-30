-- V2: 视频域核心表（category / video / video_stats）

CREATE TABLE IF NOT EXISTS `category` (
    `category_id`   INT         NOT NULL AUTO_INCREMENT,
    `category_name` VARCHAR(64) NOT NULL,
    `sort_order`    INT         NOT NULL DEFAULT 0,
    `create_time`   DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    `update_time`   DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    `is_delete`     TINYINT     NOT NULL DEFAULT 0,
    PRIMARY KEY (`category_id`),
    UNIQUE KEY `uk_category_name` (`category_name`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE IF NOT EXISTS `video` (
    `video_id`    BIGINT        NOT NULL,
    `user_id`     BIGINT        NOT NULL,
    `category_id` INT           NOT NULL DEFAULT 0,
    `title`       VARCHAR(255)  NOT NULL DEFAULT '',
    `cover_url`   VARCHAR(2048) NOT NULL DEFAULT '',
    `file_url`    VARCHAR(2048) NOT NULL DEFAULT '',
    `type`        TINYINT       NOT NULL DEFAULT 0,
    `duration`    DOUBLE        NOT NULL DEFAULT 0,
    `tags`        VARCHAR(2048) NOT NULL DEFAULT '[]',
    `description` VARCHAR(4096) NOT NULL DEFAULT '',
    `status`      TINYINT       NOT NULL DEFAULT 0,
    `create_time` DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    `update_time` DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    `is_delete`   TINYINT       NOT NULL DEFAULT 0,
    PRIMARY KEY (`video_id`),
    KEY `idx_video_user_created` (`user_id`, `is_delete`, `create_time`),
    KEY `idx_video_status_created` (`status`, `is_delete`, `create_time`),
    KEY `idx_video_category_created` (`category_id`, `status`, `is_delete`, `create_time`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE IF NOT EXISTS `video_stats` (
    `video_id`        BIGINT      NOT NULL,
    `view_count`      BIGINT      NOT NULL DEFAULT 0,
    `like_count`      BIGINT      NOT NULL DEFAULT 0,
    `coin_count`      BIGINT      NOT NULL DEFAULT 0,
    `favorite_count`  BIGINT      NOT NULL DEFAULT 0,
    `comment_count`   BIGINT      NOT NULL DEFAULT 0,
    `bullet_count`    BIGINT      NOT NULL DEFAULT 0,
    `bullet_revision` BIGINT      NOT NULL DEFAULT 0,
    `create_time`     DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    `update_time`     DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    `is_delete`       TINYINT     NOT NULL DEFAULT 0,
    PRIMARY KEY (`video_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
