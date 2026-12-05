# Mos 视频社区后端（Mos Video Platform）

Mos 是一个基于 **Java 25 + Spring Boot 3.5** 的模块化单体视频社区后端，覆盖账号认证、大文件分片上传与私有对象存储、HTTP Range 视频流代理、互动（点赞/投币/收藏/三连/关注/评论）、高并发实时弹幕网关与异步削峰落库、基于 Canal Binlog + Elasticsearch 的中文全文检索及 Redis 缓存同步、创作者工作台与每日在线奖励等完整链路。

---

## 技术栈

| 类别 | 组件与版本 | 用途 |
| --- | --- | --- |
| 运行时与框架 | Java 25、Spring Boot 3.5.16 | 核心 Web 与业务容器 |
| 数据持久化 | MySQL 8.0、MyBatis-Plus 3.5.18、Flyway | 事务型业务存储与版本化库表迁移（`V1`–`V6`） |
| 缓存与分布式限流 | Redis 7、Spring Data Redis、Redisson 3.52.0 | 会话/状态/详情缓存、分布式限流 |
| 对象存储与媒体 | MinIO（`io.minio:minio` 8.5.17） | 分片直传、服务端 `composeObject` 合并与私有读取代理 |
| 实时弹幕 | Netty（WebSocket `:9101/ws/bulletScreen`）、RocketMQ 5.3.1 | 房间合批广播、背压保护、削峰落库与毒丸延迟重试隔离 |
| 搜索与数据同步 | Canal 1.1.7、Elasticsearch 8.19.5 + `analysis-ik` | Binlog 增量同步 ES 索引与 Redis 视频详情缓存失效/局部更新 |
| 鉴权与安全 | JJWT 0.12.7、BCrypt | 无状态 JWT + Redis 会话校验、多端/登出即失效 |
| 可观测性 | Spring Boot Actuator、Micrometer Prometheus、Logback | `liveness`/`readiness` 探针、自定义弹幕指标、`traceId` MDC 与慢请求告警 |
| 测试体系 | JUnit 5、Mockito、H2、Testcontainers（`mysql:8.0`）、ArchUnit 1.4.1 | 分层标签测试、真实 MySQL 并发/幂等验证、架构依赖约束 |
| 部署与网关 | 多阶段 Docker 镜像、Docker Compose、Nginx 1.27 | 非 root 容器运行、媒体 Range 透传、WS 代理、限流与外部访问收敛 |

---

## 目录结构

```text
video-platform/
├── Dockerfile                        # Maven + Eclipse Temurin 25 JRE 多阶段构建（非 root 运行）
├── .dockerignore
├── pom.xml                           # 依赖管理与 Surefire 标签筛选配置
├── deploy/
│   ├── compose.yaml                  # MySQL / Redis / MinIO / ES / RocketMQ / Canal / mos-app / Nginx 编排
│   ├── .env.example                  # 环境变量模板（真实 deploy/.env 已加入 .gitignore）
│   ├── README.md                     # 中间件与容器常用运维命令
│   ├── Dockerfile.elasticsearch      # 集成 analysis-ik 分词器的 ES 8.19.5 镜像
│   ├── mysql-init/                   # 初始化库表权限脚本（Binlog ROW）
│   ├── nginx/nginx.conf              # API/媒体代理/WebSocket 转发、限流、Actuator 拦截与脱敏日志
│   └── rocketmq/broker.conf          # RocketMQ Broker 配置
└── src/
    ├── main/
    │   ├── java/com/mos/
    │   │   ├── common/               # BaseResponse、BusinessException、GlobalExceptionHandler、TraceIdFilter、HealthController
    │   │   ├── config/               # WebConfig、Redis/Redisson、MinIO、Canal、RocketMQ、Netty、MyBatis-Plus 等配置
    │   │   ├── security/             # JwtUtil、PasswordHasher、SessionAuthentication、AuthInterceptor、CurrentUser
    │   │   ├── infra/                # 雪花 IdGenerator、RedissonRateLimiter、MailSender
    │   │   ├── user/                 # 注册登录、验证码、资料维护、关注/取关、每日在线领币奖励
    │   │   ├── upload/               # 分片上传会话、预签名直传、进度查询、租约与栅栏防重合并、定时清理
    │   │   ├── media/                # 私有媒体流代理（支持 HTTP Range 拖动播放）与封面校验/引用统计
    │   │   ├── video/                # 分类、投稿、列表/详情（Redis Cache + 防穿透）、观看历史
    │   │   ├── interaction/          # 点赞、收藏、投币、一键三连、评论/弹幕点赞（FeedbackReaction）
    │   │   ├── comment/              # 一级/楼中楼评论发布、分页与级联软删
    │   │   ├── creator/              # 创作者工作台稿件管理、乐观并发编辑、上下架/删除、评论/弹幕反馈治理
    │   │   ├── danmaku/              # Netty WebSocket 网关、合批广播、RocketMQ 发布/批量消费与墓碑防复活
    │   │   └── search/               # ES 索引初始化（容错）、Canal Binlog 分发与同步、搜索及全量重建
    │   └── resources/
    │       ├── application.yml       # 核心配置与环境变量占位符
    │       ├── application-local.yml # 本地开发 Flyway 额外加载 db/seed-local
    │       ├── logback-spring.xml    # 含 [%X{traceId:-no-trace}] 的结构化日志格式
    │       └── db/
    │           ├── migration/        # Flyway V1–V6 生产表结构与分类种子迁移
    │           └── seed-local/       # 仅 local profile 使用的开发演示数据
    └── test/
        ├── java/com/mos/
        │   ├── architecture/         # ArchUnit 依赖边界与分包规范测试（MosArchitectureTest）
        │   ├── testsupport/          # @UnitTest/@SliceTest/@IntegrationTest/@LoadTest 标签、分类守卫、MySQL 容器基类
        │   └── ...                   # 各业务域单测、MockMvc 切片测试、Testcontainers MySQL 集成测试与网关压测
        └── resources/
            ├── application-test.yml
            └── application-mysql-test.yml
```

---

## 核心特性与接口概览

HTTP 接口统一挂载在 `/api` 上下文路径下（[application.yml](src/main/resources/application.yml)），WebSocket 弹幕通道默认挂载在 `/ws/bulletScreen`。

| 模块 | 主要路径 | 核心设计与要点 |
| --- | --- | --- |
| 健康检查 | `GET /api/health` | 返回 MySQL 与 Redis 连通性状态 |
| 用户与关注 | `GET /api/user/sendVerificationCode`、`POST /api/user/register`、`POST /api/user/loginPassword`、`POST /api/user/loginCode`、`GET /api/user/logout`、`GET /api/user/info`、`POST /api/user/update`、`POST /api/follow`、`POST /api/follow/cancel`、`GET /api/user/focus/list`、`GET /api/user/fans/list` | JWT + Redis 会话双向校验；关注计数原子更新与幂等防护 |
| 每日奖励 | `POST /api/reward/online` | 基于固定东八区业务时区（`Asia/Shanghai`）注入 `Clock` 的条件原子更新，防跨零点重复领币 |
| 分片上传 | `POST /api/file/uploads`、`GET /api/file/uploads/{uploadId}/urls`、`GET /api/file/uploads/{uploadId}/progress`、`POST /api/file/uploads/{uploadId}/merge` | 秒传去重、MinIO 预签名直传、租约 + `fence` 栅栏防止并发重复合并 |
| 私有媒体 | `GET /api/media/{objectName}`、`GET /api/media/**` | Bucket 保持私有；由后端代理转发 `Range`/`If-Range`，Nginx 关闭代理缓冲支持拖动播放 |
| 视频与历史 | `GET /api/category/list`、`POST /api/video/submit`、`GET /api/video/list`、`POST /api/video/detail`、`GET /api/video/submit/list`、`POST/GET/DELETE /api/history` | Redis 视频详情缓存与空值占位；观看历史原子 `UPSERT` |
| 互动与反馈 | `POST /api/video/like`、`POST /api/video/cancel/like`、`POST /api/video/coin`、`POST /api/video/favorite`、`POST /api/video/cancel/favorite`、`POST /api/video/triple/action`、`PUT/GET /api/feedback/reactions` | 唯一键防重；一键三连使用 Savepoint 局部回滚投币并用 `FOR SHARE` 消除 InnoDB S→X 锁升级死锁；游客可匿名 `GET /api/feedback/reactions` |
| 评论区 | `POST /api/video/create/comment`、`POST /api/video/delete/comment`、`GET /api/video/comment/list`、`GET /api/video/comment/replies` | 一级/二级回复树结构，删除主评级联软删子树并精确扣减 `comment_count` |
| 创作者工作台 | `GET /api/creator/videos`、`PATCH /api/creator/videos/{id}`、`PUT /api/creator/videos/{id}/status`、`DELETE /api/creator/videos/{id}`、`GET /api/creator/feedback`、`DELETE /api/creator/feedback/{source}/{id}` | 乐观并发标题/简介冲突检测；发布态改稿降级重审；弹幕删除写入 `deleted_bullet` 墓碑并递增 `bullet_revision` |
| 实时弹幕 | `WS /ws/bulletScreen`、`GET /api/video/bullets/window` | Netty 房间合批广播与队列背压；RocketMQ 异步削峰、批量入库、毒丸单条隔离与 `sendMessageBack` 延迟重试 |
| 搜索与同步 | `GET /api/search/video`、`GET /api/search/user`、`POST /api/admin/search/rebuild` | ES 未就绪时容错启动与延迟补建 IK 索引；Canal 消费 Binlog 幂等刷新 ES 文档与 Redis Lua 原子更新缓存 |

---

## 快速启动

### 前置条件

- **全栈容器运行**：Docker Desktop / Docker Engine（带 `docker compose` v2）
- **宿主机源码调试 / 跑测试**：JDK 25、Maven 3.9+、Docker（供 Testcontainers 运行真实 `mysql:8.0` 集成测试）

### 方式一：Docker Compose 全栈启动（推荐）

1. 复制环境变量模板为 `deploy/.env` 并填写真实密码与密钥：

   ```powershell
   Copy-Item deploy/.env.example deploy/.env
   ```

   重点检查以下配置：
   - `MINIO_ROOT_PASSWORD`：至少 8 位
   - `JWT_SECRET_BASE64`：至少 32 字节（256 bit）随机字节的 Base64 编码
   - `MOS_CORS_ALLOWED_ORIGIN_PATTERNS`：按实际前端来源配置

2. 构建并启动全部服务（MySQL、Redis、MinIO、Elasticsearch、RocketMQ、Canal、`mos-app`、`nginx`）：

   ```powershell
   # 全新空库或生产模式（默认 SPRING_PROFILES_ACTIVE=prod，仅运行 V1–V6 迁移）
   docker compose -f deploy/compose.yaml --env-file deploy/.env up -d --build
   ```

   > 若你复用了曾经以 `local` Profile 运行过的本地 `mysql_data` 数据卷（库内已写入 `R__seed_local_dev_data.sql` 记录），启动前请设置 `$env:SPRING_PROFILES_ACTIVE='local'` 再执行 `up -d`。

3. 首次启动（或 `down -v` 清空重建后）初始化 MinIO 存储桶（见 [deploy/README.md](deploy/README.md)）：

   ```powershell
   @'
   mc alias set local http://mos-minio:9000 "$MINIO_ROOT_USER" "$MINIO_ROOT_PASSWORD" >/dev/null
   mc mb --ignore-existing local/"${MINIO_BUCKET:-mos-upload}"
   mc ls local
   '@ | docker run --rm -i --network mos-net --env-file deploy/.env --entrypoint /bin/sh pgsty/mc:latest -s
   ```

4. 验证访问入口：
   - **HTTP API（经 Nginx）**：`http://127.0.0.1/api/health`
   - **弹幕 WebSocket（经 Nginx）**：`ws://127.0.0.1/ws/bulletScreen`
   - **容器状态**：`docker ps`（各服务均应显示 `(healthy)`）

### 方式二：宿主机运行 Maven 后端（中间件走 Docker）

1. 停掉容器内的 `mos-app` 与 `nginx`，仅保留中间件运行：

   ```powershell
   docker compose -f deploy/compose.yaml --env-file deploy/.env up -d mysql redis minio elasticsearch rmqnamesrv rmqbroker canal
   docker compose -f deploy/compose.yaml --env-file deploy/.env stop mos-app nginx
   ```

   > 如需在宿主机直连 RocketMQ 收发弹幕，请将 [broker.conf](deploy/rocketmq/broker.conf) 中的 `brokerIP1` 临时改回 `127.0.0.1` 并重启 `rmqbroker`（容器化部署时保持 `rmqbroker`）。

2. 在 PowerShell 中导入 `deploy/.env` 环境变量后启动：

   ```powershell
   Get-Content deploy/.env | Where-Object { $_ -and $_ -notmatch '^\s*#' } | ForEach-Object {
       $k, $v = $_ -split '=', 2
       [Environment]::SetEnvironmentVariable($k.Trim(), $v.Trim(), 'Process')
   }
   mvn spring-boot:run
   ```

   直连访问地址：`http://127.0.0.1:8101/api/health` 与 `ws://127.0.0.1:9101/ws/bulletScreen`。

---

## 测试体系

项目通过 JUnit 5 元注解（[TestTags.java](src/test/java/com/mos/testsupport/TestTags.java)）对全套测试进行分层，并由 [TestClassificationTest.java](src/test/java/com/mos/testsupport/TestClassificationTest.java) 自动守卫所有测试类均带有唯一分类标签：

| 标签 | 说明 | 命令 |
| --- | --- | --- |
| `unit` | 纯单元测试 + ArchUnit 架构约束（无需 Docker/Spring） | `mvn test "-Dgroups=unit"` |
| `slice` | `MockMvc` 控制器切片测试、拦截器/异常处理及配置绑定测试 | `mvn test "-Dgroups=slice"` |
| `integration` | `@SpringBootTest` 集成测试（核心并发/幂等用例基于 **Testcontainers 真实 `mysql:8.0` + Flyway**） | `mvn test "-Dgroups=integration"` |
| `load` | Netty 弹幕网关并发广播压测（[DanmakuGatewayLoadTest.java](src/test/java/com/mos/danmaku/gateway/DanmakuGatewayLoadTest.java)） | `mvn test "-Dgroups=load"` |
| 全量 | 运行全部单元测试、切片测试、ArchUnit、Testcontainers 与压测 | `mvn clean test` |

架构依赖护栏（[MosArchitectureTest.java](src/test/java/com/mos/architecture/MosArchitectureTest.java)）自动校验以下约束：
- `interaction` 域禁止直接依赖 `VideoService` / `video.service.impl`（统一经 `VideoLookup` 解耦）
- `FollowServiceImpl` 禁止依赖 `UserService` / `UserServiceImpl`
- `controller` 禁止直接依赖 `mapper` / `repository`
- `danmaku.gateway` 运行时内部类对外屏蔽
- 所有 `*ServiceImpl` 必须置于 `service/impl/` 子包下

---

## 可观测性与网关安全边界

- **全链路追踪（`traceId`）与慢请求日志**：[TraceIdFilter.java](src/main/java/com/mos/common/TraceIdFilter.java) 校验透传或生成 `X-Trace-Id` 响应头，注入 SLF4J MDC 并在 [logback-spring.xml](src/main/resources/logback-spring.xml) 中统一打印；超过阈值（`MOS_SLOW_REQUEST_THRESHOLD_MS`，默认 `500ms`）记录 `WARN` 日志，且仅记录 URI 路径而不记录查询参数。
- **Actuator 探针与 Prometheus 指标**：暴露 `/api/actuator/health/liveness`、`/api/actuator/health/readiness`、`/api/actuator/metrics` 与 `/api/actuator/prometheus`，包含弹幕网关分阶段耗时（`mos.danmaku.gateway.stage.duration`）、队列水位与消费者批处理/毒丸隔离指标（[DanmakuMetrics.java](src/main/java/com/mos/danmaku/gateway/DanmakuMetrics.java)、[DanmakuConsumerMetrics.java](src/main/java/com/mos/danmaku/consumer/DanmakuConsumerMetrics.java)）。
- **Nginx 网关安全策略**（[nginx.conf](deploy/nginx/nginx.conf)）：
  - `/api/actuator/` 在公网网关层直接返回 `403`，仅允许宿主机/内网容器通过 `docker exec mos-app` 或同网段监控组件抓取；
  - `access_log` 使用 `$uri` 而不记录 `$args`，防止查询参数中的临时令牌或敏感参数落盘；
  - 对 `/api/` 启用请求限流（`30r/s`、`burst=60`），并预留生产 HTTPS（TLS 1.2/1.3）配置模板。

---

## 相关文档与配置

- 中间件部署与自检命令：[deploy/README.md](deploy/README.md)
- 容器编排定义：[deploy/compose.yaml](deploy/compose.yaml)
- 环境变量模板：[deploy/.env.example](deploy/.env.example)
- Nginx 网关配置：[deploy/nginx/nginx.conf](deploy/nginx/nginx.conf)
