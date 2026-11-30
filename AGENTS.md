# Mos 项目 Agent 协作与开发约定（AGENTS.md）

本文件用于约束所有在本仓库（`video-platform`）中执行的 AI Agent 与自动化助手的行为规范。每次开始新任务前，应先阅读本文件与 [mos-plan/README.md](mos-plan/README.md)。

---

## 1. 项目定位与目录约定

- **主项目根目录**：以当前仓库根目录（`video-platform/`）直接作为 Mos 主项目目录，**不要**再在下面新建 `Mos/` 子目录。
- **业务边界**：专注纯业务后端（用户、视频、互动、实时弹幕、创作者工作台、媒体代理、搜索与数据同步），不包含 AI Agent 及其桥接层。
- **包结构**：Java 代码位于 `src/main/java/com/mos/`，严格**按业务域分包**（如 `user`、`video`、`interaction`、`comment`、`upload`、`media`、`danmaku`、`search`、`sync`、`creator`），每个域内部再分 `controller / service / repository / model`；通用地基放 `common / config / security / infra`。

---

## 2. 技术栈与环境红线

- **语言与框架**：Java 25 (LTS) + Spring Boot 3.5.x。`pom.xml` 中必须显式覆盖 `<lombok.version>` 为 `>= 1.18.40`（推荐 `1.18.42`）以兼容 JDK 25。
- **ORM 分工**：常规 CRUD 使用 MyBatis-Plus（`mybatis-plus-spring-boot3-starter`），并发敏感 SQL 使用 `JdbcTemplate`。
- **全链路字符集与时区**：统一 `utf8mb4` + `UTC`（`+00:00`），避免 emoji 写入报错及跨时区 8 小时偏差。
- **配置与密钥外置**：
  - 所有密码、Token 密钥（如数据库密码、Redis 密码、MinIO 密钥、`JWT_SECRET_BASE64`）统一放在 `deploy/.env`，**严禁**写死在源码、`application.yml`、初始化脚本或提交到 Git。
  - 在命令输出与最终回复中，**禁止**回显或打印 `deploy/.env` 中的明文密钥值。
- **跨平台脚本与容器规范**：
  - 容器内执行的 `.sh` 脚本必须使用 `LF` 换行（仓库 `.gitattributes` 已配置 `*.sh text eol=lf`）。
  - Docker Compose 镜像应固定具体版本 Tag（避免使用漂移的 `:latest`）；本地 MinIO 使用 `pgsty/minio:RELEASE.2026-08-04T00-00-00Z`。
  - 常驻容器进程优先以非 root 用户运行；若挂载命名卷需要权限初始化（如 RocketMQ Broker），使用一次性 Init Container（`restart: "no"` + `service_completed_successfully`）修正属主后退出。

---

## 3. 核心架构与业务开发原则

1. **MySQL 是唯一权威**：Redis、Elasticsearch 均属派生数据，必须做到可丢、可重建。
2. **身份只信服务端**：用户 ID 一律从已验证的 Token（`CurrentUser`）获取，绝不信任请求体中的 `userId`。
3. **数据库约束兜底并发**：使用唯一索引 + 条件更新处理并发写入，禁止“先查再插”。
4. **长 I/O 不占事务**：调用 MinIO、RocketMQ 等外部网络 I/O 时不要持有数据库事务。
5. **消息必须幂等**：MQ 为至少一次投递，消费端必须基于业务 ID 去重。
6. **有界资源**：线程池、队列、分页大小、缓存 Key 必须设置上限。
7. **Canal 订阅约定（第 09 步）**：表过滤正则统一在 Canal Server 端维护（`mos\..*`），Java 客户端 `CanalClient` 调用无参 `canalConnector.subscribe()` 沿用服务端规则，避免传参覆盖服务端配置。
8. **步步可验证**：每完成一步或一次改动，必须执行对应验收命令或测试确认通过。

---

## 4. 交付输出约定（必须遵守）

每次完成开发、配置或排障任务并向用户汇报结果时，**必须**在回复中包含以下内容：

- **遇到的问题与解决方案**：明确列出本轮任务中实际遇到的报错现象、定位出的根本原因以及最终采用的解决方案；若本轮执行全程顺利未遇到任何报错，也必须显式保留该小节并注明“无”。
- **实际变更与验证结果**：只陈述已核实的文件路径、命令输出与测试结果，不虚构未执行的检查。

---

## 5. Git 提交与进度跟踪约定（必须遵守）

1. **改后及时提交**：每次代码、文档或配置修改并验证通过后，**必须及时完成 Git 提交**，不要长期堆积未提交改动。
2. **提交前安全检查**：执行 `git status` 与待提交文件检查，确认不包含 `deploy/.env`、`*.log`、`target/` 或任何明文密钥/敏感配置。
3. **Commit 规范**：使用清晰的语义化提交信息（如 `feat(user): ...`、`fix(danmaku): ...`、`chore(step-01): ...`、`docs(plan): ...`）。
4. **主计划进度与标签同步**：每完成 [mos-plan/README.md](mos-plan/README.md) 中的一个实施步骤，同步更新第 6 节进度跟踪表（状态、完成日期、备注），并在本地打上对应标签（如 `step-01`、`step-02`）。
5. **远程仓库安全边界**：默认仅在本地提交（`git commit`）和打标签（`git tag`）；涉及向远程仓库推送（`git push`）时，仅在用户明确指令时执行。
