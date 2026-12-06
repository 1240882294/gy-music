# 远程更新：为什么慢，怎么解决

这份文档记录一次实测，以及由结论倒推出的实现。所有数字都是在本机跑出来的，不是估的。

## 一、先把"慢"拆开

远程更新慢通常是四个原因叠加，症状很像，但解法完全不同：

| 原因 | 症状 | 解法 |
|---|---|---|
| 线路上限 | 换任何源都一样慢 | 只能换线路或就近节点 |
| **CDN 单连接限速** | 单线程 5MB/s，多线程能到 20MB/s | **分片并发** |
| 加速源本身不行 | 某个镜像 0.01MB/s 或直接 502 | **多源竞速** |
| 断点不续传 | 90% 断了要重下 | **Range 续传** |

第二项最容易被误判成"网不好"，然后去换镜像——换完还是慢。

## 二、实测

### 1. 单连接 vs 8 连接并发

同一个文件（GitHub Release，8MB），同一台机器，同一时刻：

| 方式 | 耗时 | 速度 |
|---|---|---|
| 单连接 | 1.35 s | 5.94 MB/s |
| 8 连接分片 | 0.33 s | **23.95 MB/s** |

**4.0 倍。** 客户端更新器因此固定按 8 段切分，段大小 = `ceil(size / 8)`。

> 为什么是 8 而不是 32：单段太小会让 Range 请求数暴涨，握手开销盖过并发收益；8 在多数 CDN 上已经能跑满，且失败重试的代价可控。

### 2. 各加速源对比（4MB 采样，单连接）

| 源 | 速度 | 状态 |
|---|---|---|
| GitHub 直连 | 3.32 MB/s | 206 |
| ghfast.top | 0.33 MB/s | 206 |
| gh-proxy.com | 0.12 MB/s | 超时前下了 3.5MB |
| ghproxy.net | 0.01 MB/s | 30s 只下 0.2MB |
| github.moeyy.xyz | — | 502 |
| gh.llkk.cc | — | 超时 |
| hub.gitmirror.com | — | DNS 解析失败 |

**没有任何一个源稳定可用。** 这张表本身就否定了"写死一个镜像"的做法——今天能用的，三个月后大概率挂。

> 注意：这是境外网络环境下的结果。在国内访问时直连通常最慢，加速源才有价值。结论不变：**顺序会变，所以必须现场测，不能写死。**

## 三、实现

### 1. 多源竞速

对每个候选地址同时发一个 `Range: bytes=0-0` 请求，谁先回来用谁：

```
候选 = [
  自己的服务器 /api/v1/system/update/download?platform=...   ← 通常最快，且不计流量
  ...加速源 + 原始 URL
  GitHub 原始 URL                                            ← 兜底
]
```

超时 2.5s。全失败才报错。

为什么要经过服务端中转：服务器往往有更好的国际线路或代理，而且能顺带校验 SHA256。客户端自己在国内直连 GitHub，首包时间经常 5 秒以上。

### 2. 分片并发

```kotlin
val chunk = (size + 7) / 8
(0 until 8).map { i ->
    async(Dispatchers.IO) {
        val bytes = fetchRange(url, i * chunk, min((i+1)*chunk - 1, size - 1))
        synchronized(raf) { raf.seek(i * chunk); raf.write(bytes) }
    }
}
```

三个细节：

- **用 `RandomAccessFile` 定位写**，不要用 8 个临时文件再拼接（多一次全量 IO，省不了什么）
- **每段独立重试 3 次**，指数退避。单段失败不影响其他段
- **服务器忽略 Range 返回 200 整包**时，只在第 0 段接受，其余段判为异常重试

### 3. 校验

下载完必须校验 SHA256，不匹配直接删掉重来。

原因很实际：镜像站返回错误页面（HTML）也是 200，不校验就会把一个 HTML 当安装包拉起，用户看到的是"解析包时出现问题"，根本不知道发生了什么。

### 4. 服务端自更新

镜像更新不自己写，交给 Watchtower：

```yaml
watchtower:
  image: containrrr/watchtower
  profiles: [auto-update]
  environment:
    WATCHTOWER_LABEL_ENABLE: "true"      # 只动带标签的容器
    WATCHTOWER_ROLLING_RESTART: "true"   # 逐个重启，减少同时断流
    WATCHTOWER_HTTP_API_UPDATE: "true"   # 暴露 POST /v1/update
```

服务端的 `/api/v1/system/update/apply` 只是替前端调它一次。没启用时不报错，直接返回可复制的命令：

```
docker compose pull && docker compose up -d
```

NAS 用户多数更愿意自己确认这一步，别替他们做主。

## 四、怎么复现这组数据

```bash
./deploy/speedtest.sh          # 各加速源对比

# 单连接 vs 8 连接
A="https://github.com/cli/cli/releases/download/v2.62.0/gh_2.62.0_linux_amd64.tar.gz"
curl -L -o /dev/null -r 0-8388607 -w "%{speed_download}\n" "$A"
for i in $(seq 0 7); do
  curl -L -s -r $((i*1048576))-$((i*1048576+1048575)) -o /tmp/c$i "$A" &
done; wait
```

## 五、还没做的

- **增量更新（bsdiff）**：APK 与 EXE 的差分能把 18MB 降到 2MB，但需要维护旧版本基线，等版本稳定后再做
- **P2P 分发**：用户量上来了才有意义，现在属于过度设计
- **断点跨进程续传**：目前是"同一次更新内续传"，杀掉进程要重来。文件不大，暂时不值得做
