-- Repeatable 迁移：仅本地开发（local profile）加载的幂等测试用户与示例视频种子数据

INSERT IGNORE INTO `user` (`user_id`, `phone`, `email`, `password`, `nickname`, `avatar`, `gender`, `description`, `state`, `role`)
VALUES
    (100001, '13800000001', 'creator@mos.local', '{noop}DISABLED_SEED_ACCOUNT', '测试UP主', '', 1, '本地测试创作者账号', 'normal', 'user'),
    (100002, '13800000002', 'viewer@mos.local', '{noop}DISABLED_SEED_ACCOUNT', '普通观众', '', 0, '本地测试观众账号', 'normal', 'user'),
    (100003, NULL, 'admin@mos.local', '{noop}DISABLED_SEED_ACCOUNT', 'Mos管理员', '', 0, '本地测试管理员账号', 'normal', 'admin');

INSERT IGNORE INTO `user_stats` (`user_id`, `followers`, `following`, `video_count`, `coin_count`)
VALUES
    (100001, 1, 0, 3, 100),
    (100002, 0, 1, 0, 50),
    (100003, 0, 0, 0, 1000);

INSERT IGNORE INTO `video` (`video_id`, `user_id`, `category_id`, `title`, `cover_url`, `file_url`, `type`, `duration`, `tags`, `description`, `status`)
VALUES
    (200001, 100001, 7, 'Mos 架构演进：从零搭建视频社区后端', '', '/media/demo/mos-arch.mp4', 0, 360.0, '["Java","SpringBoot","架构"]', '第 03 步本地示例视频 1', 2),
    (200002, 100001, 6, '为什么用唯一索引兜底并发点赞', '', '/media/demo/unique-index.mp4', 0, 240.0, '["MySQL","并发","后端"]', '第 03 步本地示例视频 2', 2),
    (200003, 100001, 5, 'Netty 实时弹幕网关设计与压测', '', '/media/demo/danmaku-netty.mp4', 0, 480.0, '["Netty","WebSocket","弹幕"]', '第 03 步本地示例视频 3', 2);

INSERT IGNORE INTO `video_stats` (`video_id`, `view_count`, `like_count`, `coin_count`, `favorite_count`, `comment_count`, `bullet_count`, `bullet_revision`)
VALUES
    (200001, 100, 12, 4, 8, 2, 5, 1),
    (200002, 56, 6, 2, 3, 1, 0, 0),
    (200003, 210, 30, 10, 15, 4, 18, 3);

UPDATE `video` SET `status` = 2 WHERE `video_id` IN (200001, 200002, 200003) AND `status` = 1;
