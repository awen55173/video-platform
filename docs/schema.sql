-- Mos 业务库全量参考 DDL（MySQL 8.0）
-- 约定：统一 UTC DATETIME(3)、utf8mb4_0900_ai_ci、逻辑删除 is_delete TINYINT(0/1)、计数 BIGINT DEFAULT 0
-- 实际迁移将按实施步骤拆分为 src/main/resources/db/migration/V1__*.sql ...

SET NAMES utf8mb4;

-- ==========================================
-- 1. 用户域（user / user_stats / follow）
-- ==========================================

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

-- ==========================================
-- 2. 视频域（category / video / video_stats）
-- ==========================================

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

-- ==========================================
-- 3. 互动域（video_like / coin / favorite / comment / feedback_reaction）
-- ==========================================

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

-- ==========================================
-- 4. 弹幕域（bullet / deleted_bullet）
-- ==========================================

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

-- ==========================================
-- 5. 文件与上传域（upload_session / file）
-- ==========================================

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

-- ==========================================
-- 6. 历史域（user_video_history）
-- ==========================================

CREATE TABLE IF NOT EXISTS `user_video_history` (
    `user_id`          BIGINT      NOT NULL,
    `video_id`         BIGINT      NOT NULL,
    `position_seconds` DOUBLE      NOT NULL DEFAULT 0,
    `watched_at`       DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (`user_id`, `video_id`),
    KEY `idx_history_user_watched` (`user_id`, `watched_at`, `video_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
