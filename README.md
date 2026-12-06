# GY Music

自托管的音乐服务：曲库扫描、流式播放、每日推荐、歌单同步，配套 Android / HarmonyOS / Windows 三端客户端与一个只管配置的管理后台。

> 下载能力不自己造。像 SQMusic 这类多源下载器以**外部插件**的形式接入——填一个 API 地址就能用，它升级你不用跟着改代码。

![客户端首页](docs/screenshots/ui-home.png)

<p align="center">
  <img src="docs/screenshots/ui-lyrics.png" width="32%" alt="歌词页" />
  <img src="docs/screenshots/ui-stats.png" width="32%" alt="聆听报告" />
  <img src="docs/screenshots/ui-desktop.png" width="32%" alt="桌面端" />
</p>

---

## 目录

```
gy-music/
├─ services/server/        Go 服务端（鉴权 / 曲库 / 流式 / 更新）
├─ clients/
│  ├─ admin/               管理后台（原生 JS，无构建步骤）
│  ├─ ui/                  客户端共用 UI（Windows 直接复用，也是三端的设计基准）
│  ├─ android/             Kotlin + Compose + Media3
│  ├─ harmony/             ArkTS + AVPlayer + AVSession
│  └─ windows/             Tauri v2（Rust 壳 + 同一套 UI）
├─ compose/                docker compose、install.sh、.env.example
├─ deploy/                 多架构构建、清单生成、测速、SQMusic 模拟端
├─ .github/workflows/      打 tag 自动出镜像 + 安装包 + Release
└─ docs/                   截图、UI 规范、更新机制说明
```

---

## 快速开始

服务器上一条命令拉下来，改一个变量就能起：

```bash
git clone https://github.com/1240882294/gy-music.git /opt/gymusic
cd /opt/gymusic/compose
cp .env.example .env
vi .env                # 必改：MUSIC_DIR 指向你真实的音乐目录；顺带改三个密码
docker compose up -d
```

镜像直接从 `ghcr.io/1240882294/gy-music-server` 拉，双架构（amd64 / arm64），
NAS、树莓派、x86 小主机都能用，不需要在本地编译。

后台 `http://<服务器>:8081`，账号是 `.env` 里的 `ADMIN_USER`。

只想拿 compose 文件、不要整个仓库也可以：

```bash
mkdir -p /opt/gymusic && cd /opt/gymusic
curl -fsSLO https://raw.githubusercontent.com/1240882294/gy-music/main/compose/docker-compose.yml
curl -fsSLO https://raw.githubusercontent.com/1240882294/gy-music/main/compose/.env.example
cp .env.example .env && vi .env
docker compose up -d
```

本地改代码时用构建覆盖文件：

```bash
cp compose/.env.example compose/.env
docker compose -f compose/docker-compose.yml -f compose/docker-compose.build.yml --env-file compose/.env up -d --build
```

> `MUSIC_DIR` 的相对路径按 **compose 文件所在目录**解析，默认 `../music` 即仓库根下的 `music/`。NAS 上建议直接写 `/volume1/music`。

---

## 版本与更新

一条链路解决三件事：镜像怎么更新、客户端怎么更新、国内下载慢怎么办。

```
打 tag v0.2.0
  ├─ CI 构建镜像 → ghcr.io/1240882294/gy-music-server:0.2.0（amd64 + arm64）
  ├─ CI 构建 APK / Windows 安装包
  ├─ CI 生成 latest.json（含每个包的 size 与 sha256）
  └─ 挂到 GitHub Release

服务端每 5 分钟拉一次 latest.json（带缓存）
  ├─ 管理后台「版本与更新」看状态、一键更新
  └─ 客户端问同一个接口，拿版本 + 加速源列表
```

**服务端更新**交给 Watchtower，只更新带标签的容器：

```bash
docker compose --profile auto-update up -d
```

开了之后，后台的「立即更新」会调 Watchtower 的 HTTP API 触发 pull + 重建；没开就退化成一条可复制的命令——不报错，不摆技术错误给用户看。

**客户端更新**走四步：多源竞速 → 分片并发 → 断点续传 → SHA256 校验。实测数据见 [docs/UPDATE.md](docs/UPDATE.md)。

---

## 下载慢，到底慢在哪

在同一个网络下对同一个 8MB 文件测两种下法：

| 方式 | 速度 | 倍数 |
|---|---|---|
| 单连接 | 5.94 MB/s | 1.0× |
| 8 连接分片 | **23.95 MB/s** | **4.0×** |

这不是线路问题，是 CDN 的**单连接限速**。所以客户端的更新器把文件切 8 段并发拉，而不是换个"更快的源"。

对加速源的实测（同一台机器，4MB 采样）：

| 源 | 速度 | 结论 |
|---|---|---|
| GitHub 直连 | 3.32 MB/s | 境外线路好的时候最快 |
| ghfast.top | 0.33 MB/s | 可用，慢 10 倍 |
| gh-proxy.com | 0.12 MB/s | 勉强 |
| ghproxy.net | 0.01 MB/s | 几乎不可用 |
| moeyy / llkk / gitmirror | 502 / 超时 / DNS 失败 | 不可用 |

**结论：没有一个源能长期信任。** 所以不写死任何镜像，而是把候选列表随版本下发，客户端每次现场竞速。你换网络环境、某家镜像跑路，都不影响更新能不能成功。

---

## 三端客户端

| 端 | 技术 | 状态 | 构建方式 |
|---|---|---|---|
| Windows | Tauri v2 + 同一套 Web UI | 可用 | `cd clients/windows && tauri build`，CI 出 NSIS 安装包 |
| Android | Kotlin + Compose + Media3 | 可用 | `cd clients/android && gradle assembleRelease`，CI 出 APK |
| HarmonyOS | ArkTS + AVPlayer + AVSession | 可用 | DevEco Studio 打开 `clients/harmony` 构建 |

**鸿蒙为什么不在 CI 出包**：HAP 必须用你自己的签名证书（`.p12` + `.p7b`），证书不该进仓库。CI 只产源码包，本地 DevEco 一键构建即可。这是刻意的取舍，不是没做完。

三个端的共同点：

- **选路**：并发探测所有候选地址的 `/healthz`（超时 900ms），取最快，缓存结果；连续失败再重探。串行探测在慢链路上会卡 3 秒，用户直接感知成"App 打不开"。
- **后台播放**：安卓用 `MediaSessionService`，鸿蒙用 `AVSession`。这两个不是可选项——没有它们，应用一进后台就被挂起。
- **更新**：同一套算法，参数一致。

---

## 服务端

Go 单二进制，22MB，无外部依赖（除 Postgres）。

| 方法 | 路径 | 说明 |
|---|---|---|
| GET | `/healthz` | 探活，客户端选路用 |
| POST | `/api/v1/auth/login` | 登录，返回 7 天有效的 HMAC token |
| GET | `/api/v1/library/tracks` | 曲目列表 |
| GET | `/api/v1/stream/{id}` | 流式播放，支持 Range |
| POST | `/api/v1/library/scan` | 重新扫描曲库 |
| GET/PUT | `/api/v1/plugins/sqmusic` | 下载插件配置 |
| POST | `/api/v1/plugins/sqmusic/test` | 连接测试 / 单音源测试 |
| GET | `/api/v1/search?q=&scope=` | 本地 + 在线搜索 |
| GET/POST/PATCH/DELETE | `/api/v1/users` | 用户与角色 |
| GET/PUT | `/api/v1/system/network` | 内外网判定与候选地址 |
| GET | `/api/v1/system/update/check` | 版本检查（含加速源列表） |
| POST | `/api/v1/system/update/apply` | 触发更新（管理员） |
| GET | `/api/v1/system/update/download` | 代下载安装包 + 校验 |

流式播放用 `http.ServeContent`，Range 请求返回 `206`。**这是拖进度条的前提**，手写 `io.Copy` 会直接导致播放器 seek 失效。

---

## 接入 SQMusic

它在管理后台是「插件」，不是依赖：

1. 单独用 docker 跑 SQMusic，暴露后端端口（如 `8096`）
2. 后台 → 插件与音源 → 填 `http://192.168.1.x:8096` → 测试连接
3. 每个音源右侧有独立的「测试」，能单独验证哪个源现在还活着

对接的是它真实的 API 契约：`/api/config/version`（探活，免登录）、`/api/config/login`（拿 JWT，请求头 `sqmusic: <token>`）、`/api/music/searchSong`、`/api/download/downloadSong`。

**它没有 LICENSE 文件**，默认"保留所有权利"。所以架构上我们只调 API、不复制代码——这既是法律上的安全做法，也避免上游升级时跟着解冲突。

---

## 设计规范

写在 [docs/UI-SPEC.md](docs/UI-SPEC.md)。三条最容易做错的：

**毛玻璃**不是"半透明"，三个条件缺一不可：

```css
background: linear-gradient(...);            /* 纯色看不出厚度 */
backdrop-filter: blur(34px) saturate(180%);  /* 只 blur 不饱和会发灰 */
box-shadow:
  0 16px 44px -12px rgba(0,0,0,.85),
  inset 0 1px 0 rgba(255,255,255,.12);       /* 这行才是边缘高光 */
```

**鸿蒙的渐变文字**：ArkUI 的 `Text` 不支持 `background-clip: text`。要么 `Canvas` + `drawTextBlob`，要么叠两层用 `blendMode: SRC_IN` 抠。先用后者。

**配色克制**：90% 的面积是灰阶，颜色只出现在"要你点"和"正在播"的地方。

---

## 已验证

在 Docker 27 + Postgres 16 实机跑过：

- 镜像构建（server 22MB / admin 48MB，alpine 多阶段）
- 三容器编排、健康检查、依赖顺序
- 登录 → token → 鉴权；普通用户访问管理接口返回 403
- 目录扫描：`歌手/专辑/01 - 曲目.flac` 正确解析
- Range 请求返回 `206` + 正确的 `Content-Range`
- 插件配置保存（密码回显掩码）、连接测试、单音源测试、在线搜索透传
- 更新链路：清单拉取、版本比对、`hasUpdate`、降级为手动命令
- 下载测速：单连接 vs 8 连接并发

## 路线图

- [x] M0 骨架：compose、鉴权、曲库扫描、插件对接
- [x] 用户体系、内外网探测、更新体系
- [x] 三端首版 + CI 出包
- [ ] 元数据解析（ID3 / 封面 / 时长）
- [ ] 每日推荐（音频 embedding + 行为序列）
- [ ] QQ 歌单同步与缺口补齐
- [ ] 歌词接口与逐行滚动

## 许可

MIT（不含以外部插件方式接入的第三方服务）
