-- V1: 用户域核心表（user / user_stats / follow）

CREATE TABLE IF NOT EXISTS `user` (
    `user_id`     BIGINT        NOT NULL,
    `phone`       VARCHAR(32)   NULL,
    `email`       VARCHAR(128)  NULL,
    `password`    VARCHAR(255)  NOT NULL DEFAULT '',
    `nickname`    VARCHAR(64)   NOT NULL DEFAULT '',
    `avatar`      VARCHAR(2048) NOT NULL DEFAULT '',
    `gender`      TINYINT       NOT NULL DEFAULT 0,
    `description` VARCHAR(1024) NOT NULL DEFAULT '',
    `state`       VARCHAR(32)   NOT NULL DEFAULT 'normal',
    `role`        VARCHAR(32)   NOT NULL DEFAULT 'user',
    `create_time` DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    `update_time` DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    `is_delete`   TINYINT       NOT NULL DEFAULT 0,
    PRIMARY KEY (`user_id`),
    UNIQUE KEY `uk_user_phone` (`phone`),
    UNIQUE KEY `uk_user_email` (`email`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE IF NOT EXISTS `user_stats` (
    `user_id`                 BIGINT      NOT NULL,
    `followers`               BIGINT      NOT NULL DEFAULT 0,
    `following`               BIGINT      NOT NULL DEFAULT 0,
    `video_count`             BIGINT      NOT NULL DEFAULT 0,
    `coin_count`              BIGINT      NOT NULL DEFAULT 0,
    `last_online_reward_date` DATE        NULL,
    `create_time`             DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    `update_time`             DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    `is_delete`               TINYINT     NOT NULL DEFAULT 0,
    PRIMARY KEY (`user_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE IF NOT EXISTS `follow` (
    `follow_id`   BIGINT      NOT NULL,
    `follower_id` BIGINT      NOT NULL,
    `followee_id` BIGINT      NOT NULL,
    `create_time` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (`follow_id`),
    UNIQUE KEY `uk_follow_pair` (`follower_id`, `followee_id`),
    KEY `idx_follow_followee_created` (`followee_id`, `create_time`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
