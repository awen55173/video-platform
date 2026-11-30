# Mos 本地中间件部署说明

本目录通过 Docker Compose 管理 Mos 后端本地开发所需的全部中间件。所有命令默认在 `deploy/` 目录下执行。

---

## 1. 首次准备

1. 复制环境变量模板生成本地配置：

   ```powershell
   Copy-Item .env.example .env
   ```

2. 编辑 `.env` 填入本地密码与密钥：
   - `MINIO_ROOT_PASSWORD` **至少 8 位**，否则 MinIO 无法启动。
   - `JWT_SECRET_BASE64` 需为至少 32 字节（256 bit）随机值的 Base64 编码。
   - `.env` 已被根目录 `.gitignore` 忽略，**严禁提交到 Git**。

---

## 2. 服务与端口清单

| 服务 | 容器名 | 宿主机端口 | 说明 |
| --- | --- | --- | --- |
| `mysql` | `mos-mysql` | `3306` | MySQL 8.0（UTC 时区、`utf8mb4`、ROW Binlog、`server-id=1`） |
| `redis` | `mos-redis` | `6379` | Redis 7（密码鉴权、AOF、256MB LRU） |
| `minio` | `mos-minio` | `9000` / `9001` | 对象存储 API（9000）与 Web 控制台（9001），镜像 `pgsty/minio:RELEASE.2026-08-04T00-00-00Z` |
| `elasticsearch` | `mos-elasticsearch` | `9200` | Elasticsearch 8.19.5 + 同版本 `analysis-ik` 分词器（单节点、512MB 堆） |
| `rmqnamesrv` | `mos-rmqnamesrv` | `9876` | RocketMQ 5.3.1 NameServer |
| `rocketmq-init` | `mos-rocketmq-init` | — | 一次性 Init 容器，初始化并修正 Broker 数据/日志卷属主为 `rocketmq:rocketmq` 后退出 |
| `rmqbroker` | `mos-rmqbroker` | `10911` / `10909` / `10912` | RocketMQ 5.3.1 Broker（以非 root `uid=3000` 运行，读取 `rocketmq/broker.conf`） |
| `canal` | `mos-canal` | `11111` | Canal Server v1.1.7，监听 `mos` 库 Binlog |

---

## 3. 常用运维命令

### 启动与重建

```powershell
# 启动全部中间件（若含自定义 ES 镜像首次启动建议加 --build）
docker compose up -d --build

# 仅启动或重启某个服务
docker compose up -d --wait mysql redis
```

### 查看状态与日志

```powershell
# 查看所有容器状态（含已退出的一次性 rocketmq-init）
docker compose ps -a

# 实时查看指定服务日志
docker compose logs -f canal
```

### 停止与清空重建

```powershell
# 停止容器（保留持久化数据卷）
docker compose stop

# 停止并移除容器与网络（保留持久化数据卷）
docker compose down

# 清空全部数据卷并销毁容器（会重置数据库与对象存储，重新触发 mysql-init 与 rocketmq-init）
docker compose down -v
```

### 初始化 MinIO Bucket（`mos-upload`）

首次启动或 `down -v` 重建后，可用 `pgsty/mc` 自动创建 bucket（直接读取 `.env`，不暴露明文密码）：

```powershell
@'
mc alias set local http://mos-minio:9000 "$MINIO_ROOT_USER" "$MINIO_ROOT_PASSWORD" >/dev/null
mc mb --ignore-existing local/"${MINIO_BUCKET:-mos-upload}"
mc ls local
'@ | docker run --rm -i --network mos-net --env-file .env --entrypoint /bin/sh pgsty/mc:latest -s
```

---

## 4. 快速自检命令

- **MySQL（检查 Binlog 与账号）**：
  ```powershell
  @'
  MYSQL_PWD="$MOS_DB_PASSWORD" mysql -u"$MOS_DB_USER" -D"$MYSQL_DATABASE" -e "SHOW VARIABLES WHERE Variable_name IN ('log_bin','binlog_format','server_id','time_zone');"
  '@ | docker compose exec -T mysql sh -s
  ```
- **Elasticsearch + IK 分词**：
  ```powershell
  '{"analyzer":"ik_max_word","text":"弹幕视频社区"}' | curl.exe -s -X POST "http://localhost:9200/_analyze" -H "Content-Type: application/json" --data-binary "@-"
  ```
- **RocketMQ 集群状态**：
  ```powershell
  docker exec mos-rmqbroker sh -c "cd /home/rocketmq/rocketmq-5.3.1/bin && sh mqadmin clusterList -n rmqnamesrv:9876"
  ```
- **Canal 日志检查**：
  ```powershell
  docker exec mos-canal sh -c "tail -n 30 /home/admin/canal-server/logs/example/example.log"
  ```

---

## 5. 注意事项

1. **MySQL 初始化脚本触发时机**：`mysql-init/01-init.sh` 仅在 `mysql_data` 卷为空时执行；若修改了初始化脚本，必须先执行 `docker compose down -v` 再重新启动。
2. **Canal 过滤规则**：服务端已通过环境变量配置 `canal.instance.filter.regex=mos\..*`；后续在业务代码（第 09 步）中使用 `CanalConnector` 时，建议调用无参 `canalConnector.subscribe()` 以沿用服务端配置（传入参数会覆盖服务端过滤规则）。
3. **跨平台脚本换行**：`mysql-init/*.sh` 需保持 `LF` 换行（仓库根目录 `.gitattributes` 已配置 `*.sh text eol=lf`）。
