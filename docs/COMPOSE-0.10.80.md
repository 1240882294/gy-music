# GY Music 0.10.80 · Docker Compose 部署与升级说明

> 结论先说：**0.10.80 不需要修改 `docker-compose.yml`，也不需要改 `.env`。**
> 这次是服务端镜像内部的改动（登录令牌滑动续期 + 各端版本发布表），
> 没有新增端口、没有新增环境变量、没有改挂载和数据库结构。
> 你现有的 compose 文件原样继续用即可，只要把 `server` 镜像升到 0.10.80。

## 一、这次到底改了什么

| 项 | 是否变化 |
|---|---|
| `compose/docker-compose.yml` | 不变 |
| `compose/docker-compose.nas.yml` | 不变 |
| `.env` 配置项 | 不变（无新变量） |
| 端口 / 挂载 / 数据库 | 不变，无需迁移 |
| 服务端镜像 | **更新**：`ghcr.io/1240882294/gy-music-server:0.10.80`（`:latest` 已指向它） |

服务端代码变化：登录 token 过半时通过 `X-New-Token` 响应头静默换发新 token，
解决每 7 天过期导致全端 401、播放报 `ERROR_CODE_IO_BAD_HTTP_STATUS` 的问题。
这是纯代码逻辑，与 compose 配置无关。

## 二、升级步骤（二选一）

### 方式 A：拉 GHCR 官方镜像（推荐）

```bash
cd <你的 docker-compose.yml 所在目录>
docker compose pull server
docker compose up -d --force-recreate server
docker compose logs -f server        # 看到 listening on :8080 即就绪
```

如果你在 `.env` 里把 `TAG` 锁成了具体版本号，把它改成 `0.10.80`（或改回 `latest`）再执行上面的命令。

### 方式 B：离线镜像（NAS 访问 GitHub 慢时用）

```bash
gunzip -c gy-music-server-0.10.80-amd64.tar.gz | docker load
docker compose up -d --force-recreate server
```

离线包与 GHCR 官方镜像的服务端逻辑完全一致，只是额外内置了 0.10.80 安卓 APK，客户端可走局域网秒下。

## 三、两个必须注意的点

1. **`.env` 里的 `JWT_SECRET` 必须固定不变。** 如果没设，服务端每次重启会随机生成密钥，所有客户端会被踢下线；如果这次顺手改了它，所有客户端也会掉登录，需要重新登录一次。
2. **升级后先重新登录一次**，让客户端拿到 0.10.80 的新 token。之后服务端会在 token 过半时静默换发、三端自动保存，正常使用不会再过期。

## 四、完整 `docker-compose.yml`（通用版，可直接复制）

这与仓库 `compose/docker-compose.yml` 完全一致，无需任何改动：

```yaml
name: gymusic

# GY Music · 自托管音乐服务
#
# 生产用：docker compose up -d
# 本地构建用：docker compose -f docker-compose.yml -f docker-compose.build.yml up -d --build
# 自动更新：docker compose --profile auto-update up -d

x-common: &common
  restart: unless-stopped
  networks: [gymusic]

services:
  postgres:
    <<: *common
    image: postgres:16-alpine
    environment:
      POSTGRES_DB: gymusic
      POSTGRES_USER: gymusic
      POSTGRES_PASSWORD: ${PG_PASSWORD:?请在 .env 设置 PG_PASSWORD}
      TZ: ${TZ:-Asia/Shanghai}
    volumes:
      - pgdata:/var/lib/postgresql/data
    healthcheck:
      test: ["CMD-SHELL", "pg_isready -U gymusic -d gymusic"]
      interval: 10s
      timeout: 5s
      retries: 10

  server:
    <<: *common
    image: ${IMAGE_PREFIX:-ghcr.io/1240882294}/gy-music-server:${TAG:-latest}
    labels:
      # 只让 Watchtower 动我们自己的容器
      com.centurylinklabs.watchtower.enable: "true"
    environment:
      PORT: "8080"
      DATABASE_URL: postgres://gymusic:${PG_PASSWORD}@postgres:5432/gymusic?sslmode=disable
      MUSIC_DIR: /music
      ADMIN_USER: ${ADMIN_USER:-admin}
      ADMIN_PASSWORD: ${ADMIN_PASSWORD:?请在 .env 设置 ADMIN_PASSWORD}
      JWT_SECRET: ${JWT_SECRET:?请在 .env 设置 JWT_SECRET}
      TZ: ${TZ:-Asia/Shanghai}

      # ---- 版本与更新 ----
      GITHUB_REPO: ${GITHUB_REPO:-}
      # 也可以直接指定清单地址（自建镜像站 / 内网 Release 用）
      UPDATE_MANIFEST_URL: ${UPDATE_MANIFEST_URL:-}
      UPDATE_IMAGE: ${IMAGE_PREFIX:-ghcr.io/1240882294}/gy-music-server:${TAG:-latest}
      # 可选：覆盖默认加速源（逗号分隔，记得带结尾斜杠）
      UPDATE_MIRRORS: ${UPDATE_MIRRORS:-}
      # 可选：接 Watchtower 的 HTTP API 实现"后台一键更新"
      WATCHTOWER_URL: http://watchtower:8080
      WATCHTOWER_TOKEN: ${WATCHTOWER_TOKEN:-}
    volumes:
      # 音乐库只读挂载：防止误删，删歌请走文件管理器
      - ${MUSIC_DIR:-./music}:/music:ro
    ports:
      - "${API_PORT:-8080}:8080"
    extra_hosts:
      # 让容器能访问宿主机上的 SQMusic（Linux 必需）
      - "host.docker.internal:host-gateway"
    healthcheck:
      test: ["CMD", "wget", "-qO-", "http://127.0.0.1:8080/healthz"]
      interval: 20s
      timeout: 4s
      retries: 3
    depends_on:
      postgres:
        condition: service_healthy

  admin:
    <<: *common
    image: ${IMAGE_PREFIX:-ghcr.io/1240882294}/gy-music-admin:${TAG:-latest}
    labels:
      com.centurylinklabs.watchtower.enable: "true"
    ports:
      - "${ADMIN_PORT:-8081}:80"
    depends_on:
      - server

  # 可选：容器自动更新。默认不启动，用 --profile auto-update 打开。
  # 注意：它需要挂 docker.sock（等于给了容器 root 级权限），
  # 只在你能接受这个前提时启用。
  watchtower:
    image: containrrr/watchtower:latest
    profiles: [auto-update]
    restart: unless-stopped
    networks: [gymusic]
    volumes:
      - /var/run/docker.sock:/var/run/docker.sock
    environment:
      TZ: ${TZ:-Asia/Shanghai}
      WATCHTOWER_LABEL_ENABLE: "true"        # 只更新带 enable 标签的容器
      WATCHTOWER_CLEANUP: "true"             # 更新后删旧镜像
      WATCHTOWER_ROLLING_RESTART: "true"     # 逐个重启，减少同时断流
      WATCHTOWER_HTTP_API_UPDATE: "true"     # 暴露 POST /v1/update
      WATCHTOWER_HTTP_API_TOKEN: ${WATCHTOWER_TOKEN:-gymusic-update}
      WATCHTOWER_POLL_INTERVAL: ${UPDATE_POLL_INTERVAL:-86400}
    command: ["--http-api-update", "--http-api-periodic-polls"]
    ports:
      - "127.0.0.1:${WATCHTOWER_PORT:-8082}:8080"

networks:
  gymusic:
    driver: bridge

volumes:
  pgdata:
```

## 五、NAS 用户

NAS 用 [`compose/docker-compose.nas.yml`](../compose/docker-compose.nas.yml)（逐行注释版，端口 18080/18081、镜像走 `ghcr.1ms.run`、多目录挂载），同样**无需改动**，按上面第二节升镜像即可。

`.env` 关键项参考 [`compose/.env.example`](../compose/.env.example) / [`compose/.env.nas.example`](../compose/.env.nas.example)：
`PG_PASSWORD`、`ADMIN_PASSWORD`、`JWT_SECRET`（至少 32 位随机串，固定不改）、`MUSIC_DIR`、`TAG=latest`（或 `0.10.80`）。
