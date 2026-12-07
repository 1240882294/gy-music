# GY Music · HarmonyOS 客户端

## 功能

和 Web、Android 三端对齐，用的同一套服务端接口：

- **登录与选路**：可以填多个地址（逗号分隔），并发探测 `/healthz` 取最快
- **首页**：每日推荐（可换一批）、最近播放、我喜欢的音乐、曲库
- **搜索**：实时搜索，回车记录历史，历史标签一点即搜
- **我的**：喜欢 / 最近 / 推荐三个页签，统一列表
- **全屏播放页**（整页跳转，不是弹窗）
  - 大封面、标题艺人、实时进度条（可拖动 seek，松手才跳转）
  - 随机、上一首、播放/暂停、下一首、三态循环（列表 / 单曲 / 关）
  - 电台续播（队列播完自动补相似歌曲）、倍速（0.75×–2×）
  - 睡眠定时（15 / 30 / 45 / 60 分钟，或播完当前这首）
  - 歌词页签：按时间轴高亮并自动居中，支持 ±0.5s 偏移微调
  - 队列页签：完整队列、当前曲目高亮、点任意一首跳播
  - 「接下来」提示，放完之前就知道下一首是谁
- **底部迷你播放条** + 三个入口（首页 / 搜索 / 我的）

## 直接取未签名 HAP

Releases 里放了编译好的 `gy-music-0.8.0-harmony-unsigned.hap`，不需要装 DevEco：

| 项 | 值 |
|---|---|
| bundleName | `com.gymusic.app` |
| versionName / versionCode | `0.8.0` / `3` |
| targetAPIVersion | 12 |
| deviceTypes | `phone`、`tablet`、`2in1` |
| 编译 SDK | OpenHarmony 5.0.0.71（API 12），`compileSdkType: OpenHarmony` |

用你自己的签名工具签完之后：

```bash
hdc install gy-music-signed.hap
```

HAP 的签名链绑定了证书、私钥和设备 UDID，只有你自己的账号能签出你手机认可的包，所以仓库不发已签名的成品。

## 为什么不能代签

HAP 和 Android 的 APK 不一样，**真机安装时校验签名链**：

```
你的开发者证书 (.cer)
  + 私钥 (.p12)
  + 调试 Profile (.p7b)   ← 里面写死了这台设备的 UDID
```

`.p7b` 由华为 AGC 按你的账号签发，并且调试类型必须把你手机的 UDID 加进去。
这三样都在你自己的华为开发者账号里，别人拿不到，也签不出能装到你手机上的包。

所以正确做法是：**在你自己的开发环境里签一次**，之后每次改代码重新构建即可。

## 三步出包（DevEco Studio）

1. **打开工程**：File → Open → 选 `clients/harmony`，等待 Sync 完成（首次会拉依赖，几分钟）。

2. **配置自动签名**：File → Project Structure → Project → Signing Configs
   - 勾选 **Automatically generate signature**
   - 点 **Sign In** 登录你的华为账号
   - 回到页面点 **OK**，DevEco 会自动申请证书、生成 `.p12` 和 `.p7b`

3. **构建**：Build → Build Hap(s)/APP(s) → Build Hap(s)

产物在：

```
entry/build/default/outputs/default/entry-default-signed.hap
```

手机连上电脑后，DevEco 右上角直接 Run，或者命令行：

```bash
hdc install entry/build/default/outputs/default/entry-default-signed.hap
```

## 手动签名（不想用自动签名时）

把三件套放进 `signing/`：

```
signing/release.p12
signing/release.p7b
signing/release.cer
```

然后：

```bash
P12_PASS=你的私钥密码 ./sign-hap.sh entry-default-unsigned.hap gy-music-signed.hap
```

找不到 `hap-sign-tool.jar` 时用 `HAP_SIGN_TOOL=/绝对路径/hap-sign-tool.jar` 指定。

## 复现这个未签名包

发布用的 HAP 是在 Linux 上用 OpenHarmony 5.0.0.71（API 12）命令行构建的，不依赖 DevEco：

```bash
export DEVECO_SDK_HOME=/opt/ohos-sdk/linux      # 解压后的 SDK 根目录
npm i @ohos/hvigor@5.8.9 @ohos/hvigor-ohos-plugin@5.8.9 --registry=https://repo.harmonyos.com/npm/

# 去掉签名配置，产物就是未签名的
node node_modules/@ohos/hvigor/bin/hvigor.js \
  --mode module -p product=default -p buildMode=release assembleHap

# 输出：entry/build/default/outputs/default/entry-default-unsigned.hap
```

两处容易踩的坑：

- `hvigor/hvigor-config.json5` 需要有 `"modelVersion": "5.0.0"`，且不能带 `hvigorVersion` 字段（新版 schema 已移除）。
- OpenHarmony SDK 要按 `sdk/{apiVersion}/ets` 的层级放，组件目录在根下会被判为 "SDK management mode has changed"。

## 工程结构

```
harmony/
├─ AppScope/                    应用级配置（bundleName、图标、版本）
├─ entry/                       主模块
│  └─ src/main/
│     ├─ ets/entryability/      Ability 生命周期
│     ├─ ets/pages/Index.ets    主界面与全屏播放页
│     ├─ ets/common/Api.ets     服务端接口
│     ├─ ets/common/Player.ets  AVPlayer 播放内核（进度、seek、倍速）
│     ├─ ets/common/Store.ets   本地偏好（搜索历史、歌词偏移）
│     ├─ resources/             字符串、颜色、图标
│     └─ module.json5           模块声明与权限
├─ hvigor/hvigor-config.json5   构建工具版本
├─ build-profile.json5          产物配置（API 12 / HarmonyOS）
└─ sign-hap.sh                  手动签名脚本
```

## 版本

`0.8.0`，`bundleName` 为 `com.gymusic.app`。改 bundleName 后需要重新在 AGC 申请 profile。
