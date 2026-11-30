# Mos 数据库设计文档（ER 图与索引规范）

> 本文档对应实施路线第 03 步，借鉴 EchoFrame `business-schema.sql` 并结合 Mos 规范统一演进，共包含 **16 张业务表**。

---

## 1. 全局 ER 图

```mermaid
erDiagram
    user ||--|| user_stats : has_stats
    user ||--o{ follow : follower
    user ||--o{ follow : followee
    user ||--o{ video : publishes
    user ||--o{ video_like : likes
    user ||--o{ coin : coins
    user ||--o{ favorite : favorites
    user ||--o{ comment : writes
    user ||--o{ feedback_reaction : reacts
    user ||--o{ bullet : sends
    user ||--o{ upload_session : initiates
    user ||--o{ user_video_history : watches

    category ||--o{ video : classifies
    video ||--|| video_stats : has_stats
    video ||--o{ video_like : receives
    video ||--o{ coin : receives
    video ||--o{ favorite : receives
    video ||--o{ comment : has_comments
    video ||--o{ bullet : has_bullets
    video ||--o{ deleted_bullet : tombstones
    video ||--o{ user_video_history : watched_in

    bullet ||--o| deleted_bullet : tombstone_on_delete
```

---

## 2. 相对 EchoFrame `business-schema.sql` 的改进点

| 改进项 | EchoFrame 原状 | Mos 统一规范 | 原因 |
| --- | --- | --- | --- |
| **字符集与精度** | `utf8mb4_bin`、混用 `INT`/`BIGINT` 与 `DATETIME(3)`/`DATETIME(6)` | 统一 `utf8mb4_0900_ai_ci`、时间列统一 `DATETIME(3)`、逻辑删除 `is_delete TINYINT`、计数列 `BIGINT NOT NULL DEFAULT 0` | 与 MySQL 8.0 容器默认排序规则及全链路 UTC 毫秒精度一致，避免计数器溢出与 NULL 运算陷阱 |
| **账号唯一约束** | `phone`/`email` 为 `NOT NULL DEFAULT ''` 且缺唯一索引 | 允许 `NULL` 并加唯一索引 `uk_user_phone`、`uk_user_email` | 防止并发重复注册；未绑定手机号/邮箱时存 `NULL`（不参与唯一冲突），应用层将空串规范化为 `NULL` |
| **保留字与关系表** | `like` 为关键字表名；`follow` 无唯一约束 | 改名为 `video_like`；`follow` 补齐 `UNIQUE (follower_id, followee_id)` 与 `idx_follow_followee_created` | 避开 SQL 保留字；数据库约束兜底并发重复关注 |
| **物理删除互动表** | `like`/`coin`/`favorite`/`follow` | 均不设 `is_delete`，取消互动时执行物理删除 | 避免逻辑删除后再次点赞/关注触发唯一索引冲突 |
| **楼中楼评论模型** | `comment` 仅含 `parent_comment_id` | 拆出 `parent_id` + `root_id` + `reply_to_user_id` + `like_count` + `is_delete`，补索引 | 支持一级评论分页与楼中楼回复一次查全 |
| **评论/弹幕表态** | 原基线未含该表 | 补齐 `feedback_reaction`（`UNIQUE (source, item_id, user_id)` + `CHECK`） | 支持第 10 步评论/弹幕点赞防重 |
| **分片上传会话** | `file_hash` 固定 `CHAR(32)`、`DATETIME(6)` | `file_hash` 放宽为 `VARCHAR(64)`，时间统一 `DATETIME(3)`，保留 `fence` 与 `lease_until` | 兼容 MD5/SHA-256 哈希，统一时间精度并保留栅栏合并机制 |

> [!NOTE]
> `category` 属于极少变动的静态分区字典表，沿用 `INT NOT NULL AUTO_INCREMENT` 主键；其余业务实体表均使用应用层雪花 `BIGINT` 主键（`upload_session` 使用 `CHAR(36)` UUID）。

---

## 3. 关键约束与索引用途说明

| 表 | 约束 / 索引名 | 定义列 | 设计目的 |
| --- | --- | --- | --- |
| `user` | `uk_user_phone` / `uk_user_email` | `(phone)` / `(email)` | 防止并发下手机号或邮箱重复注册 |
| `follow` | `uk_follow_pair` | `(follower_id, followee_id)` | 防止并发重复关注同一创作者 |
| `follow` | `idx_follow_followee_created` | `(followee_id, create_time)` | 粉丝列表按关注时间分页查询 |
| `video` | `idx_video_user_created` | `(user_id, is_delete, create_time)` | “我的稿件”列表按时间排序查询 |
| `video` | `idx_video_status_created` | `(status, is_delete, create_time)` | 首页已过审视频列表与推荐拉取 |
| `video` | `idx_video_category_created` | `(category_id, status, is_delete, create_time)` | 分区视频列表过滤与排序 |
| `video_like` / `coin` / `favorite` | `uk_*_user_video` | `(user_id, video_id)` | 并发点赞/投币/收藏幂等兜底 |
| `comment` | `idx_comment_video_created` | `(video_id, is_delete, create_time)` | 视频一级评论列表分页 |
| `comment` | `idx_comment_root_created` | `(root_id, is_delete, create_time)` | 楼中楼回复列表查询 |
| `feedback_reaction` | `uk_feedback_reaction_target_user` | `(source, item_id, user_id)` | 保证每人对每条评论/弹幕仅能表态一次 |
| `bullet` | `idx_bullet_video_playback` | `(video_id, playback_time, bullet_id)` | 历史弹幕按播放时间窗口分段读取 |
| `deleted_bullet` | `PRIMARY KEY` / `idx_deleted_bullet_video_deleted` | `(bullet_id)` / `(video_id, deleted_at)` | MQ 重试投递时防止已删弹幕复活 |
| `upload_session` | `idx_upload_owner_hash_size` | `(owner_id, file_hash, size_bytes)` | 断点续传与同用户文件秒传查找 |
| `upload_session` | `idx_upload_cleanup` | `(expires_at, cleaned_at)` | 定时扫描过期未完成会话并清理分片 |
| `file` | `idx_file_hash` | `(file_hash)` | 已完成文件的哈希检索 |
| `user_video_history` | `PRIMARY KEY` + `idx_history_user_watched` | `(user_id, video_id)` + `(user_id, watched_at, video_id)` | 每用户每视频仅保留一条最新进度并支持倒序列表 |
