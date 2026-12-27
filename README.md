# GY Music

自托管的音乐服务：曲库扫描、流式播放、每日推荐、歌单同步，配套 Android / HarmonyOS / Windows 三端客户端，以及一个只负责配置的管理后台。

> 下载能力不自己造。SQMusic 这类多源下载器以**外部插件**的形式接入——填一个 API 地址就能用，它升级你不用跟着改代码。

---

## 下载

所有安装包统一放在 **[Releases](https://github.com/1240882294/gy-music/releases/latest)**，每个版本对应一个 tag。

| 端 | 文件 | 大小 | 安装方式 |
|---|---|---|---|
| Android | [`gy-music-0.10.83.apk`](https://github.com/1240882294/gy-music/releases/download/v0.10.83/gy-music-0.10.83.apk) | 13.2 MB | 直接安装，支持覆盖升级；App 内可自动更新 |
| Windows | [`GY-Music_0.10.87_x64-setup.exe`](https://github.com/1240882294/gy-music/releases/download/v0.10.87/GY-Music_0.10.87_x64-setup.exe) | 2.2 MB | 双击安装，x64；App 内可自动更新 |
| HarmonyOS | [`gy-music-0.10.84-harmony-unsigned.hap`](https://github.com/1240882294/gy-music/releases/download/v0.10.84/gy-music-0.10.84-harmony-unsigned.hap) | 663 KB | **未签名 HAP**，用自己的证书签完即可侧载 |
| HarmonyOS 源码 | [`gy-music-harmony-src-0.10.84.zip`](https://github.com/1240882294/gy-music/releases/download/v0.10.84/gy-music-harmony-src-0.10.84.zip) | 180 KB | 完整 DevEco 工程，想自己构建时用 |
| 服务端 | Docker 镜像 | — | 见下节，`docker compose up -d` |
| 更新清单 | [`latest.json`](https://github.com/1240882294/gy-music/releases/download/v0.10.87/latest.json) | 0.6 KB | 客户端自动读取，无需手动下载 |

不想开浏览器逐个点，用仓库里的脚本一条命令拉到本地（默认取最新版，自动校验 APK 完整性并打印 SHA256）：

```bash
./scripts/pull-apk.sh                 # 最新版 → dist/android/
./scripts/pull-apk.sh v0.9.0 ./tmp    # 指定版本 → ./tmp
```

镜像地址（公开，无需登录）：

```
ghcr.io/1240882294/gy-music-server:latest   # 最新发布，linux/amd64 + linux/arm64
ghcr.io/1240882294/gy-music-admin:latest
ghcr.io/1240882294/gy-music-server:0.10.87    # 也可以钉具体版本
```

**关于签名**：

- APK 使用仓库内固定的调试证书 `clients/android/keystore/debug.keystore`，好处是每个版本签名一致、可以直接覆盖安装；要上架应用商店需换成你自己的 keystore。
- 鸿蒙发的是**未签名 HAP**，不代签。签名链是「证书 + 私钥 + 绑定设备 UDID 的调试 Profile」，`.p7b` 由你的华为账号在 AGC 签发，只有你本机能生成。你用自己的签名工具签一次即可安装。
- 这个 HAP 用 OpenHarmony 5.0.0（API 12）SDK 编译，包内 `compileSdkType` 为 `OpenHarmony`、`targetAPIVersion` 为 12。如果你的签名工具要求 HarmonyOS SDK 标识，用附带的源码包在 DevEco 里重新构建再签。

---

## 服务器部署（Docker Compose）

> 第一次装、或者装完打不开，直接看 **[docs/INSTALL.md](docs/INSTALL.md)**——从空机器到三端能播放的完整步骤，含验证命令和故障排查表。本节只讲关键配置。
>
> **0.10.87 更新说明**：修复电脑端「点击检查更新仍显示已是最新」。① 桌面端环境识别同时认 Tauri v2 的 `__TAURI_INTERNALS__` 与 `tauri.localhost`，不会再被当成网页端而跳过 Release 清单；② 桌面端取不到内嵌版本时不再回落成服务器版本（旧服务器 0.10.80 会把本机版本显示成 0.10.80），设置页「应用版本」只反映本机安装的版本；③ 更新清单新增 jsDelivr / GitHub raw 两条直连兜底，加速源不可达时也能发现新版；④ 检查结果直接写出当前版本，例如「已是最新（0.10.87）」。本次只改电脑端（0.10.87）与服务端（0.10.87），安卓保持 0.10.83、鸿蒙保持 0.10.84 不变。若服务器镜像还是 0.10.80，请 `docker compose pull && docker compose up -d --force-recreate server`；电脑端在 0.10.86 及以下版本需先手动安装一次 `GY-Music_0.10.87_x64-setup.exe`。

### 环境要求

| 项 | 要求 |
|---|---|
| Docker | 20.10 以上，带 compose v2 插件（`docker compose version` 有输出） |
| 架构 | `linux/amd64` 或 `linux/arm64`（x86 小主机、群晖/威联通 NAS、树莓派 4 及以上均可） |
| 内存 | 512 MB 可用即可，Postgres 会占约 100 MB |
| 磁盘 | 音乐目录之外，镜像加数据约 400 MB |
| 端口 | 默认占用 `8080`（API / 流媒体）、`8081`（管理后台） |

### 三步启动

```bash
mkdir -p /opt/gymusic && cd /opt/gymusic

# 1. 只取运行所需的三个文件，不用 clone 整个仓库
curl -fsSLO https://raw.githubusercontent.com/1240882294/gy-music/main/compose/docker-compose.yml
curl -fsSLO https://raw.githubusercontent.com/1240882294/gy-music/main/compose/.env.example
cp .env.example .env

# 2. 改配置：至少改 MUSIC_DIR，顺手把三个密码换成随机串
vi .env
#   MUSIC_DIR=/volume1/music          ← 你服务器上真实的音乐目录
#   ADMIN_PASSWORD=...                 ← 后台密码
#   PG_PASSWORD=$(openssl rand -hex 16)
#   JWT_SECRET=$(openssl rand -hex 32)

# 3. 启动
docker compose up -d
docker compose logs -f server        # 看到 listening on :8080 即就绪
```

打开 `http://<服务器IP>:8081`，用 `.env` 里的 `ADMIN_USER` / `ADMIN_PASSWORD` 登录。
首次进去先点 **曲库 → 重新扫描**，扫描完成后客户端就能看到歌了。

也可以用仓库里的安装脚本，它会自动生成随机密码，第一次运行停下让你改 `.env`，改完再跑一次就启动：

```bash
curl -fsSLO https://raw.githubusercontent.com/1240882294/gy-music/main/compose/install.sh
chmod +x install.sh && ./install.sh
```

想连源码一起拿到本地（改代码、自己构建时用）：

```bash
git clone https://github.com/1240882294/gy-music.git /opt/gymusic
cd /opt/gymusic/compose && cp .env.example .env && vi .env
docker compose up -d
```

本地改完代码重新构建，用覆盖文件，不用改主 compose：

```bash
docker compose -f compose/docker-compose.yml -f compose/docker-compose.build.yml --env-file compose/.env up -d --build
```

### NAS 专用版

NAS 上的三个坑——端口被系统占了、`ghcr.io` 拉不动、对音乐父目录只读挂载导致 `read-only file system`——通用 compose 都没法替你先兜住。所以单独放了一份逐行注释的 [`compose/docker-compose.nas.yml`](compose/docker-compose.nas.yml)：

```bash
cd /volume1/docker/gymusic
curl -fsSLO https://raw.githubusercontent.com/1240882294/gy-music/main/compose/docker-compose.nas.yml
curl -fsSLO https://raw.githubusercontent.com/1240882294/gy-music/main/compose/.env.nas.example
mv docker-compose.nas.yml docker-compose.yml
cp .env.nas.example .env && vi .env     # 改 MUSIC_DIR 和三个密码
docker compose up -d
```

与通用版的差异，都是为 NAS 让路：

| 项 | 通用版 | NAS 版 | 为什么 |
|---|---|---|---|
| 端口 | `8080` / `8081` | `18080` / `18081` | NAS 的 8080 基本已被占用 |
| 镜像源 | `ghcr.io` | `ghcr.1ms.run` | 国内直连 ghcr 大概率超时，改 `IMAGE_REGISTRY=ghcr.io` 可切回 |
| `extra_hosts` | 有 | 无 | 部分 NAS 的 docker 不认 `host-gateway`，会直接启动失败 |
| 音乐目录 | 单目录 | 主目录 + 两个附加目录，分别挂到 `/music/Library`、`/music/LyraNest`、`/music/SQMusic` | 下载器的目录和主曲库通常不在一起，且不能对父目录做只读挂载 |
| 数据库 | 命名卷 `pgdata` | 宿主机绝对路径 `${DATA_DIR}` | 方便在文件管理器里直接备份 |

不需要附加目录就把 compose 里对应那两行挂载删掉，或者让 `.env` 里留空（会挂一个空目录，扫描自动跳过）。

### 配置项

只列会改到的，其余保持默认即可。

| 变量 | 默认 | 说明 |
|---|---|---|
| `MUSIC_DIR` | `../music` | 音乐目录。**相对路径按 compose 文件所在目录解析**，NAS 建议写绝对路径 |
| `API_PORT` | `8080` | 客户端与服务端通信端口 |
| `ADMIN_PORT` | `8081` | 管理后台端口 |
| `ADMIN_USER` / `ADMIN_PASSWORD` | `admin` / 必填 | 首次启动创建的管理员；之后改这里无效，请在后台改密码 |
| `PG_PASSWORD` | 必填 | Postgres 密码，只在容器内网使用 |
| `JWT_SECRET` | 必填 | 登录 token 的签名密钥，至少 32 位随机串，**换掉会让所有客户端掉登录** |
| `TAG` | `latest` | 镜像版本。默认跟随最新发布；想锁版本就写 `0.9.0`，避免重启时被动升级 |
| `GITHUB_REPO` | `1240882294/gy-music` | 拉取 `latest.json` 用，fork 后改成你自己的 |
| `UPDATE_MIRRORS` | 空 | 覆盖默认加速源，逗号分隔，带结尾斜杠 |
| `UPDATE_MANIFEST_URL` | 空 | 直接指定清单地址，内网自建更新源时用 |
| `TZ` | `Asia/Shanghai` | 时区，影响日志和每日推荐的时间分桶 |

### 目录与权限

```yaml
volumes:
  - ${MUSIC_DIR}:/music:ro     # 只读挂载
```

`ro` 是刻意的：服务只读不写，删歌请走文件管理器，避免容器误删整库。

扫描规则是 `歌手/专辑/序号 - 曲名.flac`，也兼容 `歌手 - 曲名.mp3` 平铺结构。支持 `flac / mp3 / m4a / aac / ogg / wav / ape / wv`。

**标签优先，文件名兜底**：扫描时会读 ID3v2（mp3）、Vorbis Comment（flac/ogg）、MP4 ilst（m4a）里的曲名、歌手、专辑、专辑艺术家、音轨号、年份、流派和内嵌封面；标签缺失的字段才回退到目录名和文件名。所以哪怕下载器写进去的标签一塌糊涂，列表也不会变成一片"未知曲目"。

时长不是估算——flac 读 STREAMINFO 的总采样数，mp3 优先读 Xing/Info 的帧数，m4a 读 mvhd 的 timescale，ogg 读末页 granule，全部是精确值，误差在 30ms 以内。

内嵌封面按内容哈希去重后存进 Postgres（`covers` 表），同一张专辑的多首歌只占一份空间。不额外挂载可写目录，NAS 上少一个要配的路径，封面也会跟着 `pgdata` 一起备份。没有内嵌封面时，`/api/v1/cover/{id}` 会退回去找同目录的 `cover.jpg` / `folder.jpg`。

**歌词**同样离线：优先找与音频同名的 `.lrc`（自动识别 UTF-8 / GBK，支持 `[offset:]` 与一行多时间标签），没有就退回音频文件里内嵌的歌词。不联网搜词——匹配错了比没有更糟。

**运行日志**是内存环形缓冲，服务端保留最近 600 条，重启即清空（长期留存交给 `docker logs`）。管理后台、网页端和安卓都能直接看，出错时一键复制。日志里含内网地址和文件路径，所以接口只对管理员开放。

如果扫出来是 0 首，九成是 `MUSIC_DIR` 写错或者容器内无权读取。先确认：

```bash
docker compose exec server ls /music | head
```

### 常用操作

```bash
docker compose ps                     # 状态
docker compose logs -f server         # 服务端日志
docker compose restart server         # 重启
docker compose down                   # 停止（数据卷保留）
docker compose pull && docker compose up -d   # 升级镜像
```

数据库在 `pgdata` 卷里，`docker compose down -v` 会**连库一起删**，谨慎使用。

备份只需要两样：`.env` 和 `pgdata` 卷。

```bash
docker run --rm -v gymusic_pgdata:/data -v $(pwd):/backup alpine \
  tar czf /backup/pgdata-$(date +%F).tar.gz -C /data .
```

### 放到公网

后台不要直接暴露到公网。标准做法是只反代 `8080`，后台走内网或加一层 Basic Auth：

```nginx
server {
    listen 443 ssl http2;
    server_name music.example.com;

    # 流媒体要放开，否则大文件会卡
    client_max_body_size 0;
    proxy_read_timeout 3600s;

    location / {
        proxy_pass http://127.0.0.1:8080;
        proxy_http_version 1.1;
        proxy_set_header Host $host;
        proxy_set_header X-Real-IP $remote_addr;
        proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
        proxy_set_header X-Forwarded-Proto $scheme;
        # Range 必须透传，否则拖进度条失效
        proxy_set_header Range $http_range;
        proxy_set_header If-Range $http_if_range;
        proxy_buffering off;
    }
}
```

后台 `8081` 建议绑定到 `127.0.0.1`，需要时用 SSH 隧道访问：

```bash
ssh -L 8081:127.0.0.1:8081 user@服务器
```

### 开启自动更新（可选）

```bash
docker compose --profile auto-update up -d
```

会拉起 Watchtower，只更新带 `com.centurylinklabs.watchtower.enable=true` 标签的两个容器。后台「版本与更新」页的「立即更新」按钮会调它的 HTTP API；没开也不会报错，会退化成一条可复制的命令。

> Watchtower 需要挂 `docker.sock`，等于给了容器 root 级权限。介意的话别开，手动 `docker compose pull` 也一样。

---

## 三端安装

三端都做同一件事：**自动判断你在内网还是公网**。首次打开填服务器地址即可，之后会并发探测所有候选地址的 `/healthz`（超时 900ms），取最快的那个并缓存，连续失败两次才重新探测。整段过程不显示"探测中"，不会卡住界面。

### Android

1. 下载 `gy-music-0.10.64.apk`，手机上允许「安装未知来源应用」
2. 安装后打开，填服务器地址：内网 `http://192.168.x.x:8080`，公网 `https://music.example.com`
3. 登录后曲库自动同步

系统要求 Android 8.0（API 26）及以上。播放用 Media3 + `MediaSessionService`，锁屏、通知栏、蓝牙耳机控制都可用，切到后台不会被挂起。

### HarmonyOS

已提供构建好的**未签名 HAP**，直接用你自己的签名工具签，不用装 DevEco：

| 项 | 值 |
|---|---|
| 文件 | `GY-Music_0.2.0_harmony_unsigned.hap`（126 KB） |
| bundleName | `com.gymusic.app` |
| versionName / versionCode | `0.2.0` / `2` |
| targetAPIVersion | 12（HarmonyOS NEXT / API 12 及以上） |
| deviceTypes | `phone`、`tablet`、`2in1` |

签名后安装：

```bash
# 用你手机上的签名工具签完后，回到电脑执行
hdc install gy-music-signed.hap
```

签名材料只有你账号里有，别人签的包你手机不认，所以这一步只能你自己做。

想用 DevEco 的自动签名（它会替你申请证书和 profile）：

```bash
unzip gy-music-harmony-src-0.7.0.zip -d gy-music-harmony
```

1. DevEco Studio → **File → Open** → 选 `gy-music-harmony`，等 Sync 完成（首次拉依赖需要几分钟）
2. **File → Project Structure → Signing Configs** → 勾 **Automatically generate signature** → **Sign In** 登录华为账号 → **OK**
3. **Build → Build Hap(s)**，产物在 `entry/build/default/outputs/default/entry-default-signed.hap`
4. 手机开「开发者模式 + USB 调试」，连上电脑后 DevEco 右上角直接 Run，或命令行 `hdc install entry-default-signed.hap`

已经有证书的话，也可以用工程里的脚本离线签：

```bash
cd gy-music-harmony
mkdir -p signing && cp 你的证书/* signing/     # release.p12 / release.p7b / release.cer
P12_PASS=私钥密码 ./sign-hap.sh GY-Music_0.2.0_harmony_unsigned.hap gy-music-signed.hap
```

系统要求 HarmonyOS NEXT（API 12）及以上。播放用 `AVPlayer` + `AVSession`，同样支持后台与锁屏控制。

### Windows

1. 下载 `GY-Music_0.10.64_x64-setup.exe`，双击安装
2. 首次运行时 Windows 可能提示「已保护你的电脑」，点 **更多信息 → 仍要运行**（安装包未做代码签名，这是正常的）
3. 填服务器地址，登录

系统要求 Windows 10 及以上（x64）。Tauri 2 打包，安装后约 8 MB，比 Electron 同功能体积小一个量级。

---

## 版本与更新

一条链路解决三件事：镜像怎么更新、客户端怎么更新、国内下载慢怎么办。

```
打 tag v0.7.0
  ├─ CI 构建镜像 → ghcr.io/1240882294/gy-music-server:0.7.0（amd64 + arm64）
  ├─ CI 构建 APK / Windows 安装包
  ├─ CI 生成 latest.json（含每个包的 size 与 sha256）
  └─ 挂到 GitHub Release

服务端每 5 分钟拉一次 latest.json（带缓存）
  ├─ 管理后台「版本与更新」看状态、一键更新
  └─ 客户端问同一个接口，拿版本 + 加速源列表
```

**客户端更新**走四步：多源竞速 → 分片并发 → 断点续传 → SHA256 校验。实测数据见 [docs/UPDATE.md](docs/UPDATE.md)。

### 应用内更新与提示

- 手机、桌面、网页的**设置页**都能看到当前版本号、服务端地址与「这一版改了什么」；
- 启动时静默问一次 `GET /api/v1/system/update/check?current=<客户端版本>`，有新版本就在首页挂提示条、设置入口打红点；
- 手机端点「下载并安装」直接下载 APK 并拉起系统安装器，覆盖安装不丢数据；
- 没有 FCM / 厂商推送通道时，「推送」落在 `GET /api/v1/system/notice`：客户端前台轮询，新条目显示为横幅；临时公告用 `APP_NOTICE` 环境变量下发，不必发版。

### 下载慢，到底慢在哪

同一个网络、同一个 8 MB 文件，两种下法：

| 方式 | 速度 | 倍数 |
|---|---|---|
| 单连接 | 5.94 MB/s | 1.0× |
| 8 连接分片 | **23.95 MB/s** | **4.0×** |

这不是线路问题，是 CDN 的**单连接限速**。所以更新器把文件切 8 段并发拉，而不是换个"更快的源"。

对加速源的实测（同一台机器，4 MB 采样）：

| 源 | 速度 | 结论 |
|---|---|---|
| GitHub 直连 | 3.32 MB/s | 境外线路好的时候最快 |
| ghfast.top | 0.33 MB/s | 可用，慢 10 倍 |
| gh-proxy.com | 0.12 MB/s | 勉强 |
| ghproxy.net | 0.01 MB/s | 几乎不可用 |
| moeyy / llkk / gitmirror | 502 / 超时 / DNS 失败 | 不可用 |

**结论：没有一个源能长期信任。** 所以不写死任何镜像，把候选列表随版本下发，客户端每次现场竞速。你换网络环境、某家镜像跑路，都不影响更新能不能成功。

---

## 项目结构

```
gy-music/
├─ services/server/        Go 服务端（鉴权 / 曲库 / 流式 / 更新）
├─ clients/
│  ├─ admin/               管理后台（原生 JS，无构建步骤）
│  ├─ ui/                  客户端共用 UI（Windows 直接复用，也是三端的设计基准）
│  ├─ android/             Kotlin + Compose + Media3
│  ├─ harmony/             ArkTS + AVPlayer + AVSession
│  └─ windows/             Tauri v2（Rust 壳 + 同一套 UI）
├─ compose/                docker compose（通用版 / NAS 版）、install.sh、.env 模板
├─ deploy/                 多架构构建、清单生成、测速、SQMusic 模拟端
├─ .github/workflows/      打 tag 自动出镜像 + 安装包 + Release
└─ docs/                   安装指导、UI 规范、更新机制说明
```

各端构建方式：

| 端 | 命令 |
|---|---|
| 服务端 | `cd services/server && go build -o gymusic-server .` |
| 管理后台 | 无构建，改完直接刷新 |
| Android | `cd clients/android && gradle assembleRelease` |
| Windows | `cd clients/windows && pnpm install && pnpm tauri build` |
| HarmonyOS | DevEco Studio 打开 `clients/harmony` |

---

## 服务端

Go 单二进制，22 MB，无外部依赖（除 Postgres）。

| 方法 | 路径 | 说明 |
|---|---|---|
| GET | `/healthz` | 探活，客户端选路用 |
| POST | `/api/v1/auth/login` | 登录，返回 7 天有效的 HMAC token |
| GET | `/api/v1/library/tracks` | 曲目列表 |
| GET | `/api/v1/stream/{id}` | 流式播放，支持 Range |
| GET | `/api/v1/cover/{id}` | 专辑封面：内嵌图优先，回退同目录图片，带 ETag |
| GET | `/api/v1/lyrics/{id}` | 歌词：同名 .lrc 优先，其次内嵌歌词，返回带时间轴的行 |
| POST | `/api/v1/library/scan` | 重新扫描曲库 |
| GET/PUT | `/api/v1/plugins/sqmusic` | 下载插件配置 |
| POST | `/api/v1/plugins/sqmusic/test` | 连接测试 / 单音源测试 |
| GET | `/api/v1/search?q=&scope=` | 本地 + 在线搜索 |
| GET/POST/PATCH/DELETE | `/api/v1/users` | 用户与角色 |
| GET/PUT | `/api/v1/system/network` | 内外网判定与候选地址 |
| GET | `/api/v1/system/update/check?current=` | 版本检查：用客户端自己的版本号比较，返回是否有更新、安装包与加速源 |
| GET | `/api/v1/system/changelog` | 更新历史（设置页「更新内容」） |
| GET | `/api/v1/system/notice` | 应用内公告 / 更新提醒，客户端前台轮询 |
| POST | `/api/v1/system/update/apply` | 触发更新（管理员） |
| GET | `/api/v1/system/update/download` | 代下载安装包 + 校验 |
| GET | `/api/v1/system/logs` | 最近运行日志（管理员），供三端「日志」页读取 |
| GET/PUT/DELETE | `/api/v1/favorites[/{id}]` | 收藏列表 / 收藏 / 取消收藏（幂等） |
| GET | `/api/v1/favorites/ids` | 仅返回收藏 id，客户端点亮爱心用 |
| GET/POST | `/api/v1/history[/{id}]` | 播放历史 / 起播上报（30 秒内同曲合并） |
| GET | `/api/v1/recommend/daily?refresh=1` | 每日推荐：收藏 + 近期播放的歌手/流派加权；不带 `refresh` 当天顺序固定，带上则「换一批」（换随机盐并剔除 24 小时内听过的） |
| GET | `/api/v1/recommend/similar?id=` | 相似歌曲（电台续播）：同歌手/专辑/流派加权，排除近 2 小时听过的 |
| GET | `/api/v1/library/search` | 曲库搜索，按标题/歌手/专辑相关度排序，并返回歌手/专辑聚合 |
| GET | `/api/v1/library/albums` | 专辑列表（按入库时间/名称/曲目数） |
| GET | `/api/v1/library/albums/tracks` | 某张专辑的曲目，按碟号、音轨号排序 |
| GET | `/api/v1/library/artists` | 歌手列表（曲目数、专辑数） |
| GET | `/api/v1/library/artists/tracks` | 某位歌手的全部曲目 |
| GET | `/api/v1/stats/listening` | 聆听报告：时长、次数、天数、热门歌曲/歌手/流派、182 天热力 |
| GET/POST | `/api/v1/playlists` | 歌单列表 / 新建（同名返回 409） |
| GET/PATCH/DELETE | `/api/v1/playlists/{id}` | 歌单详情（含曲目）/ 改名 / 删除 |
| POST | `/api/v1/playlists/{id}/items` | 加歌，支持 `trackId` 或 `trackIds[]`，重复加幂等 |
| DELETE | `/api/v1/playlists/{id}/items/{trackId}` | 从歌单移除 |
| PUT | `/api/v1/playlists/{id}/order` | 按 `trackIds[]` 重排 |

流式播放用 `http.ServeContent`，Range 请求返回 `206`。**这是拖进度条的前提**，手写 `io.Copy` 会直接导致播放器 seek 失效。

## 许可

MIT（不含以外部插件方式接入的第三方服务）
