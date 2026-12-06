# GY Music · HarmonyOS 客户端

## 为什么仓库里只给源码，不给签好的 HAP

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

## 工程结构

```
harmony/
├─ AppScope/                    应用级配置（bundleName、图标、版本）
├─ entry/                       主模块
│  └─ src/main/
│     ├─ ets/entryability/      Ability 生命周期
│     ├─ ets/pages/Index.ets    主界面
│     ├─ ets/common/Api.ets     服务端接口
│     ├─ ets/common/Player.ets  AVPlayer 播放内核
│     ├─ resources/             字符串、颜色、图标
│     └─ module.json5           模块声明与权限
├─ hvigor/hvigor-config.json5   构建工具版本
├─ build-profile.json5          产物配置（API 12 / HarmonyOS）
└─ sign-hap.sh                  手动签名脚本
```

## 版本

`0.2.0`，`bundleName` 为 `com.gymusic.app`。改 bundleName 后需要重新在 AGC 申请 profile。
