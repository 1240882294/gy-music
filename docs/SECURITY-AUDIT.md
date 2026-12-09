# GY Music 安全审计报告

- **审计对象**：GY Music 0.10.58（服务端 core-api + 三端客户端 + 部署编排）
- **审计时间**：2026-12-10
- **方法**：源码审计（Go 服务端全量、客户端网络层、管理后台前端）+ 线上黑盒探测（自有实例）+ 本地端到端复现（PostgreSQL 16 + 真实二进制）
- **结论**：**未发现可直接获取宿主机 root 的通路**；发现 2 个高危、3 个中危、若干低危问题，已在 0.10.59 全部修复。

---

## 一、总体判断

| 问题 | 结论 |
|---|---|
| SQL 注入 | **不存在**。全部查询使用 `$1` 占位参数；动态拼接的只有 `WHERE` 片段与 `LIMIT/OFFSET` 占位符编号，均不含用户输入；`ORDER BY` 全部来自白名单常量 |
| 路径穿越 | **不存在**。文件路径一律来自数据库 `tracks.path`（扫描器写入），不来自请求参数；删歌接口另有 `MusicDir` 前缀校验；nginx 已规范化 `..`（实测 403/404） |
| 命令执行 | **不存在**。全仓无 `os/exec`，无 shell 调用 |
| 任意文件读取 | **不存在**（同上） |
| 越权 / IDOR | 歌单、收藏、历史全部带 `user_id` 条件（实测他人歌单 404）；**但插件配置接口存在越权（已修）** |
| SSRF | **存在两处（已修）**，其中一处可与越权组合成「完整读内网 HTTP 响应」 |
| 认证与会话 | JWT 用 HMAC-SHA256 + 恒定时间比较，实现正确；**但角色快照不可撤销（已修）**、**登录无限流（已修）** |
| 容器逃逸 → 宿主机 root | **当前不可达**，见第六节 |

---

## 二、高危（已修复）

### H-1 普通账号可改插件配置 → 凭据外泄 + SSRF

**位置**：`PUT /api/v1/plugins/{id}`、`POST /api/v1/plugins/{id}/test`

**问题**：这两个接口只校验了「已登录」，没有校验角色。而插件配置里同时存着：

- `baseUrl` —— 服务端接下来去哪发请求；
- `username` / `password` —— 上游 SQMusic 的账号密码。

`sanitize` 只要求 `baseUrl` 以 `http(s)://` 开头。于是任意普通账号可以：

1. 把 `baseUrl` 改成自己的服务器；
2. 之后任何一次在线搜歌 / 播放，服务端都会带着**管理员配置的上游凭据**去请求这个地址 —— 明文收到账号密码；
3. 同时把地址指向 `http://169.254.169.254` 之类，借服务端网络位置访问内网。

**验证（修复前逻辑）**：`PUT /api/v1/plugins/sqmusic` 携带普通用户 token 返回 200 并落库。

**修复**：两个 handler 前置 `roleOf(r) != "admin"` 判断。

**验证（修复后）**：
```
PUT /api/v1/plugins/sqmusic  (bob/user)  → 403 {"error":"forbidden","message":"需要管理员权限"}
POST /api/v1/plugins/sqmusic/test (bob)  → 403
```

---

### H-2 歌单导入 SSRF

**位置**：`POST /api/v1/import/preview`、`POST /api/v1/import/playlist` → `resolveExtPlaylist` → `expandShortURL`

**问题**：用户粘贴的「分享链接」会被抽取成 URL，若不匹配已知平台规则，就直接 `GET` 这个地址看看跳到哪。**没有任何域名或地址限制**。任意登录用户可让服务器访问：

- `http://127.0.0.1:8080/api/...`（本机服务）
- `http://192.168.1.1/cgi-bin/luci`（家用路由器，部分 GET 即可改配置）
- `http://169.254.169.254/latest/meta-data/…`、`http://100.100.100.200/…`（云主机元数据，可拿临时凭据）
- `http://host.docker.internal:8082/v1/update`（若开了 Watchtower）

配合 H-1 的「音频代理」还能把内网响应**原样回显**给攻击者，从盲打升级为完整读取。

**修复**（三层）：

1. **域名白名单**：只有 QQ 音乐 / 酷狗 / 酷我 / 网易云及其短链域名才允许跟跳转；
2. **地址校验**：解析出的 IP 不得落在回环、RFC1918、链路本地、CGNAT（含阿里云 `100.100.100.200`）、组播、`0.0.0.0`；域名黑名单覆盖各云厂商元数据主机名；
3. **拨号期复检**：`DialContext` 拿到真实 IP 后再判一次，防 DNS rebinding；每跳重定向同样校验。

顺带修掉 `isQQShareHost` 的 `strings.Contains(link, "y.qq.com")` —— `http://evil.com/?y.qq.com` 也能过，而这个函数的下游会真的去 GET。

**验证**：

```
单测：TestImportDoesNotReachInternalServer
  内网起陷阱服务 → 贴入其地址 → 陷阱命中 0 次  ✔
  169.254.169.254 / 192.168.31.1 / 100.100.100.200 / evil.com/y.qq.com → 全部拒绝  ✔
公网平台地址 → 正常放行（TestCheckOutboundURL）  ✔
现有 5 个 proxyMedia / probe 测试全部通过（音频代理未被误伤）  ✔
```

---

## 三、中危（已修复）

### M-1 令牌里的角色不可撤销

`token = base64(user|role|exp) + HMAC`。`role` 是**签发那一刻**的快照，验签后直接使用。后果：

- 管理员被降级为普通用户 → 旧 token 仍能以 admin 身份操作，最长 7 天；
- 账号被删除 → token 仍然有效（403 只在具体 handler 里查不到数据时才出现，部分接口照常可用）。

**修复**：每个请求按用户名查一次真实角色（5 秒缓存，避免流式播放打爆数据库），查不到即 401；改角色/删号时主动使缓存失效。

**验证**：
```
carol(admin) 访问 /users → 200
管理员把 carol 降级为 user
同一 token 再访问 /users → 403  ✔
删除 carol 后旧 token → 401 {"message":"账号不存在或已被删除"}  ✔
```

### M-2 登录无速率限制

连续 6 次错误密码，响应时间稳定 43ms、无延迟、无 429。配合「密码至少 6 位」的下限，弱口令在公网被跑穿只是时间问题。

**修复**：按「来源 IP + 用户名」计数，连续 5 次失败锁 5 分钟，返回 429 + `Retry-After`；成功即清零；15 分钟无活动自动过期。**不使用 `X-Forwarded-For`**（客户端可伪造，按它计数等于没计数）。

**验证**：
```
1:401 2:401 3:401 4:401 5:401 6:429 7:429
{"error":"too_many_attempts","message":"登录尝试过于频繁，请 5 分钟后再试"}
```

### M-3 桌面端封面地址注入（XSS）

`clients/ui/app.js`：

```js
return `<img src="${src}" ...>`;                    // coverImg
bg.style.backgroundImage = `url("${bgSrc}")`;        // 播放页背景
<span class="glyph">${t.title.slice(0,1)}</span>     // 首字占位
```

`coverUrl` 来自上游音源，属不可信输入。一个带 `"` 的地址即可闭合属性注入 `onerror`，在 Tauri WebView 中执行脚本 —— 而登录令牌就在 `localStorage`。

**修复**：新增 `safeSrc()`，只放行 `http(s)://` 与站内相对路径，并转义引号/括号/空白；`glyph` 补 `esc()`。

---

## 四、低危（已修复）

| 编号 | 问题 | 处理 |
|---|---|---|
| L-1 | 未登录即可从 `/system/info` 读到曲库规模（385 首 / 3.4 GB）与磁盘路径 `/music` | 改为此接口带有效令牌且具备曲库权限时才返回 `library` / `musicDir` |
| L-2 | `POST /library/scan` 只受「曲库可见」约束，有权限的家人账号可反复触发全盘扫描 | 改为仅管理员 |
| L-3 | `JWT_SECRET` 缺省值 `dev-secret-change-me`、长度无下限 | 为空/默认值/短于 16 位时随机生成并告警 |
| L-4 | 无 `X-Content-Type-Options` / `X-Frame-Options` / `Referrer-Policy`；CORS 写死 `*` | 补三个响应头；CORS 改为回显 `Origin` + `Vary` |
| L-5 | 管理后台 nginx 无安全头，可被第三方页面 iframe 套壳（点击劫持） | 补 `X-Frame-Options: DENY` 与 `frame-ancestors 'none'`（不限制 `script-src`，避免打白内联 onclick） |
| L-6 | 请求体上限 1 MB，超限时 JSON 解析报 `unexpected EOF` 而非明确提示 | 行为已足够安全（不会 OOM），仅文案不友好，暂不改 |

---

## 五、线上黑盒探测结果（gy.jypp.top:6433）

| 探测项 | 结果 | 判断 |
|---|---|---|
| TLS | `ssl_verify_result=0`，HTTP/2 | 正常 |
| 未授权访问 `/users` `/library/tracks` `/system/logs` `/plugins` | 全部 401 | 正常 |
| 伪造 / 篡改 token | 401 `bad signature` | 正常 |
| `TRACE` 方法 | 405 | 正常 |
| 路径穿越 `/api/v1/../healthz`、`%2e%2e` | 403（nginx 规范化） | 正常 |
| 管理后台 8081 / Watchtower 8082 | 公网不可达（连接失败） | 正常 |
| 登录失败限流 | 修复前无限制 | 已在 0.10.59 修复 |
| `/system/info` 匿名信息 | 暴露曲库统计与 `/music` 路径 | 已在 0.10.59 修复 |

---

## 六、能否攻击到服务器 / 拿到宿主机 root？

**当前版本：不能。** 逐层看：

1. **容器内提权**：core-api 以 root 运行（为兼容 NAS 挂载权限），一旦拿到进程执行能力，容器内即为 root。但要先拿到执行能力 —— 全仓无命令拼接、无模板执行、无文件上传，`update/apply` 只调 Watchtower 且要求管理员 + 镜像地址固定。
2. **容器 → 宿主机**：
   - 编排未开启 `privileged`、未挂 `docker.sock`（`docker.sock` 只在**默认不启动**的 `watchtower` profile 里，且端口绑 `127.0.0.1`）；
   - 音乐目录以 `:ro` 只读挂载，容器内无法写入宿主机任何路径；
   - 因此即便容器内 root，也没有直接逃逸面。剩下的只有内核漏洞（与本项目无关）。
3. **云主机元数据**：这是最现实的「一步到位拿云账号临时凭据」的路径，H-2 修复后已封死。
4. **Watchtower**：默认不启动；若启用，其 HTTP API 默认 token 为 `gymusic-update`（弱），但端口只绑 `127.0.0.1`。**建议启用时改成随机串**，且不要把 `WATCHTOWER_PORT` 暴露到公网。

**残余风险**（需要运维配合，不在代码层）：

- 服务器前置的 Lucky 网页认证若未按 `docs/REVERSE-PROXY-AUTH.md` 放行 `/api/*`、`/healthz`，客户端会全挂（功能问题，非安全）。
- 建议给对外域名配 HSTS，并只开放 443/6433，不直接暴露 8080。
- 密码策略目前下限 6 位，建议改 8 位以上（会提示重新设置）。

---

## 七、验证命令（可复现）

```bash
# 服务端单测（含 SSRF / 越权 / 限速）
cd services/server && go test ./...

# 只跑安全相关
go test -run 'TestIsBlockedIP|TestCheckOutboundURL|TestImportHostAllowed|TestSensitiveHandlersRequireAdmin|TestImportRejectsInternalTargets|TestImportDoesNotReachInternalServer|TestLoginLimiter' -v
```

线上自检（部署 0.10.59 后）：

```bash
# 匿名不应再看到曲库与路径
curl -s https://你的域名/api/v1/system/info

# 应被网关放行且返回 JSON
curl -s -o /dev/null -w '%{http_code} %{content_type}\n' https://你的域名/api/v1/system/info
curl -s -o /dev/null -w '%{http_code} %{content_type}\n' https://你的域名/healthz
```
