-- V3: 互动域核心表（video_like / coin / favorite / comment / feedback_reaction）

CREATE TABLE IF NOT EXISTS `video_like` (
    `like_id`     BIGINT      NOT NULL,
    `user_id`     BIGINT      NOT NULL,
    `video_id`    BIGINT      NOT NULL,
    `create_time` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (`like_id`),
    UNIQUE KEY `uk_video_like_user_video` (`user_id`, `video_id`),
    KEY `idx_video_like_video_created` (`video_id`, `create_time`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE IF NOT EXISTS `coin` (
    `coin_id`     BIGINT      NOT NULL,
    `user_id`     BIGINT      NOT NULL,
    `video_id`    BIGINT      NOT NULL,
    `amount`      TINYINT     NOT NULL DEFAULT 1,
    `create_time` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (`coin_id`),
    UNIQUE KEY `uk_coin_user_video` (`user_id`, `video_id`),
    KEY `idx_coin_video_created` (`video_id`, `create_time`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE IF NOT EXISTS `favorite` (
    `favorite_id` BIGINT      NOT NULL,
    `user_id`     BIGINT      NOT NULL,
    `video_id`    BIGINT      NOT NULL,
    `create_time` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (`favorite_id`),
    UNIQUE KEY `uk_favorite_user_video` (`user_id`, `video_id`),
    KEY `idx_favorite_video_created` (`video_id`, `create_time`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE IF NOT EXISTS `comment` (
    `comment_id`       BIGINT        NOT NULL,
    `video_id`         BIGINT        NOT NULL,
    `user_id`          BIGINT        NOT NULL,
    `parent_id`        BIGINT        NOT NULL DEFAULT 0,
    `root_id`          BIGINT        NOT NULL DEFAULT 0,
    `reply_to_user_id` BIGINT        NOT NULL DEFAULT 0,
    `content`          VARCHAR(4096) NOT NULL DEFAULT '',
    `like_count`       BIGINT        NOT NULL DEFAULT 0,
    `create_time`      DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    `update_time`      DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    `is_delete`        TINYINT       NOT NULL DEFAULT 0,
    PRIMARY KEY (`comment_id`),
    KEY `idx_comment_video_created` (`video_id`, `is_delete`, `create_time`),
    KEY `idx_comment_root_created` (`root_id`, `is_delete`, `create_time`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE IF NOT EXISTS `feedback_reaction` (
    `reaction_id`   BIGINT      NOT NULL,
    `source`        VARCHAR(16) NOT NULL,
    `item_id`       BIGINT      NOT NULL,
    `user_id`       BIGINT      NOT NULL,
    `reaction_type` TINYINT     NOT NULL DEFAULT 1,
    `create_time`   DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (`reaction_id`),
    UNIQUE KEY `uk_feedback_reaction_target_user` (`source`, `item_id`, `user_id`),
    KEY `idx_feedback_reaction_user_created` (`user_id`, `create_time`),
    CONSTRAINT `ck_feedback_reaction_source` CHECK (`source` IN ('COMMENT', 'BULLET'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
