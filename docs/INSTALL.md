# 安装指导

从一台空机器到三端能播放，全文按顺序走一遍即可。全程只需要 Docker，不需要装 Go、Node、JDK。

- 只想要最快路径 → 看 [§1 服务器：三步启动](#1-服务器三步启动)
- NAS 用户（群晖 / 绿联 / 威联通）→ 看 [§2 NAS 部署](#2-nas-部署)
- 装完打不开、扫不到歌 → 直接跳 [§7 故障排查](#7-故障排查)

---

## 0. 前置条件

| 项 | 要求 | 怎么确认 |
|---|---|---|
| Docker | 20.10+ | `docker --version` |
| Compose | v2 插件（命令是 `docker compose`，不是 `docker-compose`） | `docker compose version` |
| 架构 | `linux/amd64` 或 `linux/arm64` | `uname -m`：`x86_64` / `aarch64` |
| 内存 | 512 MB 可用 | Postgres 约占 100 MB |
| 磁盘 | 镜像 + 数据约 400 MB，音乐另算 | `df -h` |
| 端口 | 默认 `8080`（API）、`8081`（后台）；NAS 版默认 `18080` / `18081` | `ss -ltnp \| grep -E '8080\|8081'` |

音乐文件的目录结构推荐 `歌手/专辑/序号 - 曲名.flac`，也兼容 `歌手 - 曲名.mp3` 平铺。
支持 `flac / mp3 / m4a / aac / ogg / wav / ape / wv`。

---

## 1. 服务器：三步启动

```bash
mkdir -p /opt/gymusic && cd /opt/gymusic

# 1) 只下载运行需要的两个文件，不必 clone 整个仓库
curl -fsSLO https://raw.githubusercontent.com/1240882294/gy-music/main/compose/docker-compose.yml
curl -fsSLO https://raw.githubusercontent.com/1240882294/gy-music/main/compose/.env.example
cp .env.example .env

# 2) 改配置：至少 MUSIC_DIR，顺手把三个密码换成随机串
vi .env
#   MUSIC_DIR=/data/music
#   ADMIN_PASSWORD=$(openssl rand -hex 8)
#   PG_PASSWORD=$(openssl rand -hex 16)
#   JWT_SECRET=$(openssl rand -hex 32)

# 3) 启动
docker compose up -d
docker compose logs -f server      # 出现 listening on :8080 就是好了
```

打开 `http://<服务器IP>:8081`，用 `.env` 里的 `ADMIN_USER` / `ADMIN_PASSWORD` 登录。

> **默认账号是什么？** 没有内置账号。第一次启动时服务端用 `.env` 里的
> `ADMIN_USER`（默认 `admin`）和 `ADMIN_PASSWORD` 创建一个管理员，
> 密码就是你写进 `.env` 的那个值。忘了就去 `.env` 里看，或
> `docker compose exec server env | grep ADMIN`。

也可以用安装脚本，它会自动生成随机密码并停下来让你确认：

```bash
curl -fsSLO https://raw.githubusercontent.com/1240882294/gy-music/main/compose/install.sh
chmod +x install.sh && ./install.sh
```

### 首次进入后台要做的事

1. **曲库 → 重新扫描**。扫完会显示曲目数，为 0 见 §7。
2. **系统设置 → 修改密码**（`ADMIN_PASSWORD` 之后再改无效，只认后台）。
3. **插件与音源**（可选）：填 SQMusic 的 API 地址，比如 `http://192.168.1.10:8096`，点测试。

---

## 2. NAS 部署

NAS 上的坑集中在三处：端口被占、拉不动镜像、只读父目录导致启动失败。所以单独提供了一份
[`docker-compose.nas.yml`](../compose/docker-compose.nas.yml)，默认值已经按 NAS 环境调好。

### 2.1 放文件

以群晖/绿联为例，共享文件夹 `docker` 对应 `/volume1/docker`，建一个子目录：

```
/volume1/docker/gymusic/
├─ docker-compose.yml        ← 用仓库里的 docker-compose.nas.yml，改名为这个名字
├─ .env                      ← 用 .env.nas.example 复制改名
└─ pgdata/                   ← 首次启动自动生成，这是数据库
```

威联通把 `/volume1` 换成 `/share`，Unraid 换成 `/mnt/user`。

### 2.2 改 .env

```ini
PG_PASSWORD=<openssl rand -hex 16 的结果>
ADMIN_USER=admin
ADMIN_PASSWORD=<你自己定的后台密码>
JWT_SECRET=<openssl rand -hex 32 的结果>

MUSIC_DIR=/volume1/music                        # 主曲库
MUSIC_DIR_2=/volume1/docker/lyranest/downloads  # 下载器目录，没有就留空
MUSIC_DIR_3=/volume1/docker/sqmusic/file        # 另一个下载器目录，没有就留空

DATA_DIR=/volume1/docker/gymusic/pgdata
API_PORT=18080
ADMIN_PORT=18081
IMAGE_REGISTRY=ghcr.dockerproxy.net             # 国内直连用这个前缀
TAG=latest                                      # 跟随最新发布；想锁版本就写 0.5.0
```

### 2.3 启动

NAS 的「项目 / 容器」界面里通常有「新增项目 → 选 compose 文件」，也可以 SSH 进去：

```bash
cd /volume1/docker/gymusic
docker compose up -d
docker compose ps          # 三个容器都 Up (healthy) 才算成功
```

浏览器开 `http://NAS的IP:18081`。

### 2.4 NAS 上最容易踩的三个坑

| 现象 | 原因 | 处理 |
|---|---|---|
| `mkdirat .../music/xxx: read-only file system` | 把多个音乐目录的**父目录**整体只读挂载了，容器在子目录建不了挂载点 | 每个目录单独挂到 `/music/` 下的不同子目录，不要挂父级 |
| `Error response from daemon: ... no matching manifest` 或长时间卡住 | 直连 `ghcr.io` 在国内基本不通 | `IMAGE_REGISTRY=ghcr.dockerproxy.net` |
| `Project launch failed` / 端口绑定失败 | 8080、8081 被 NAS 系统占用 | 用 `18080` / `18081`，或 `ss -ltnp` 查空闲端口 |

---

## 3. 验证服务端真的好了

三条命令，依次过一遍：

```bash
# 1) 探活：应返回 ok / healthy
curl -s http://127.0.0.1:8080/healthz

# 2) 登录：应返回 token
curl -s -X POST http://127.0.0.1:8080/api/v1/auth/login \
  -H 'Content-Type: application/json' \
  -d '{"username":"admin","password":"你的密码"}'

# 3) 流式播放：必须返回 206 Partial Content，这是拖进度条的前提
curl -s -o /dev/null -w '%{http_code}\n' \
  -H "Authorization: Bearer <上一步的 token>" \
  -H 'Range: bytes=0-1023' \
  http://127.0.0.1:8080/api/v1/stream/1
```

返回 `200` 而不是 `206`，说明 Range 没生效，播放器里拖进度条会失效。

再看一眼元数据有没有解析出来（时长和封面都是扫描阶段从文件里读的）：

```bash
curl -s "http://127.0.0.1:8080/api/v1/library/tracks?limit=3" \
  -H "Authorization: Bearer <token>" | grep -o '"durationMs":[0-9]*\|"hasCover":[a-z]*'
```

`durationMs` 是 `0` 说明这个格式的时长还解析不出来（ape/wv/aiff 暂不支持，属正常）；
`hasCover` 是 `false` 说明文件里没有内嵌封面，也没有同目录的 `cover.jpg`。

---

## 4. 安装客户端

三个端做的事一样：首次打开填服务器地址 → 登录 → 曲库自动同步。
地址填内网 `http://192.168.1.10:8080` 或公网 `https://music.example.com`（NAS 版是 `:18080`）。

| 端 | 文件 | 系统要求 |
|---|---|---|
| Android | `gy-music-0.5.0.apk` | Android 8.0（API 26）+ |
| Windows | `GY-Music_0.5.0_x64-setup.exe` | Windows 10 x64 |
| HarmonyOS | `GY-Music_0.2.0_harmony_unsigned.hap` | HarmonyOS NEXT / API 12+ |

全部在 [Releases](https://github.com/1240882294/gy-music/releases/latest) 下载。

### Android

1. 传到手机安装，允许「安装未知来源应用」。
2. 打开 → 填地址 → 登录。
3. 播放走 Media3 + `MediaSessionService`，锁屏、通知栏、蓝牙耳机都能控制，切后台不会被挂起。

签名用的是仓库内固定的调试证书，**同签名覆盖升级**，新版本直接装，不用先卸载。

### Windows

1. 双击 `GY-Music_0.5.0_x64-setup.exe`。
2. 首次运行 Windows 可能弹「已保护你的电脑」→ **更多信息 → 仍要运行**（安装包未做代码签名，属正常）。
3. 填地址登录。Tauri 2 打包，装完约 8 MB。

### HarmonyOS

发的是**未签名 HAP**，签名只能你自己做——证书、私钥、绑了设备 UDID 的调试 Profile 都在你的华为账号里，别人的包你手机不认。

```bash
# 用你手机上的签名工具签完后，连电脑执行
hdc install gy-music-signed.hap
```

包信息：`bundleName=com.gymusic.app`，`versionName=0.2.0`，`versionCode=2`，`targetAPIVersion=12`，
`deviceTypes=phone/tablet/2in1`。

想自己构建或让 DevEco 自动签名，下载 `gy-music-harmony-src-0.5.0.zip` 解压后用 DevEco Studio 打开：
**Project Structure → Signing Configs → Automatically generate signature → Sign In → OK**，
然后 **Build → Build Hap(s)**。

---

## 5. 升级

`TAG=latest`（默认）时，升级就是三件事：

```bash
cd /volume1/docker/gymusic
docker compose pull        # 拉最新发布版
docker compose up -d       # 重建容器，迁移自动执行
docker compose logs -f server   # 看到 initial scan done 即可
```

数据库迁移在服务端启动时自动跑，不需要手工执行 SQL。升级过程中旧容器会先停，
播放会中断几秒；库里几千首的话，新版首次启动可能多花几十秒重解析标签。

想**锁定版本**（只在你有空的时候升级）：把 `.env` 里 `TAG` 写成具体版本号 `0.5.0`，
之后 `docker compose pull` 只会拉这个版本，不会因为某次重启被悄悄换掉。

客户端：App 内「设置 → 检查更新」，或直接下新包覆盖安装。

想让它自己升级（可选，有代价）：

```bash
docker compose --profile auto-update up -d
```

Watchtower 只更新带 `com.centurylinklabs.watchtower.enable=true` 标签的容器。
它需要挂 `docker.sock`，等于给了容器 root 级权限，不能接受就别开，手动 `pull` 一样。

---

## 6. 备份

只需要两样：`.env` 和数据库。

```bash
cd /volume1/docker/gymusic
tar czf ~/gymusic-backup-$(date +%F).tar.gz .env pgdata/
```

音乐是只读挂载的，服务端从不写入，所以不用备份音乐目录。

`docker compose down -v` 会删掉 `pgdata` 卷，**连库一起没**，别顺手敲。

---

## 7. 故障排查

| 症状 | 大概率原因 | 处理 |
|---|---|---|
| 后台打不开，容器在重启 | 数据库没起来 / 密码不符 | `docker compose logs postgres`，看是不是 `password authentication failed` |
| `server` 一直 `unhealthy` | 端口被占或库连不上 | `docker compose logs server \| tail -50` |
| 扫描出 0 首 | `MUSIC_DIR` 写错，或容器读不到 | `docker compose exec server ls /music/Library \| head` |
| 扫描有歌但客户端看不到 | 扫完没刷新 / 客户端缓存 | 后台点「重新扫描」，客户端下拉刷新 |
| 能登录但播放报 401 | 旧版 Android 客户端的已知问题 | 升级到 0.2.0 及以上（已修复：播放请求动态带 token） |
| 播放卡、拖进度条无效 | 反代没透传 Range | 见 README「放到公网」里的 nginx 配置 |
| 拉镜像超时 | ghcr.io 国内不通 | 换 `IMAGE_REGISTRY=ghcr.dockerproxy.net` |
| 鸿蒙安装失败 `signature verify failed` | 签名 Profile 没绑这台设备的 UDID | 在 AGC 里把这台设备加进调试 Profile，重新签名 |

日志怎么看：

```bash
docker compose logs -f --tail=100 server   # 服务端
docker compose logs -f --tail=100 postgres # 数据库
docker compose exec server sh              # 进容器里看文件和网络
```

---

## 8. 最小可用清单

部署完对照一遍，全打勾就是好了：

- [ ] `docker compose ps` 三个容器都是 `Up`
- [ ] `curl http://IP:8080/healthz` 返回正常
- [ ] 后台能登录，曲库扫描出的数量和实际文件数接近
- [ ] 三端都能登录，能播放，能拖进度条
- [ ] `.env` 已备份，三个密码不是示例值
