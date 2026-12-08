#!/usr/bin/env bash
# ============================================================================
#  GY Music · 用 OpenHarmony SDK 在 Linux 上构建未签名 HAP
#
#  为什么需要这个脚本：
#    工程默认按 DevEco Studio（HarmonyOS SDK）配置——runtimeOS: HarmonyOS、
#    compatibleSdkVersion "5.0.0(12)"。而服务器 / CI 上装的是 OpenHarmony SDK，
#    它要求 runtimeOS: OpenHarmony、版本号写成整数 12，否则报
#    "SDK component missing" / "Schema validate failed"。
#    脚本只临时切换这三份配置，构建完立刻还原，仓库对 DevEco 保持友好。
#
#  用法：
#    ./build-oh.sh
#    DEVECO_SDK_HOME=/opt/ohos-sdk/linux ./build-oh.sh
#
#  产物：
#    entry/build/default/outputs/default/entry-default-unsigned.hap
# ============================================================================
set -euo pipefail
cd "$(dirname "$0")"

# 更新日志只维护 services/server/changelog.json 一份，客户端常量由它生成。
# 放进构建流程，免得改完日志忘了同步、客户端又落后一版。
python3 ../../scripts/gen-changelog-ets.py

SDK="${DEVECO_SDK_HOME:-/opt/ohos-sdk/linux}"
NODE_BIN="${NODE_BIN:-/root/.nvm/versions/node/v22.22.3/bin/node}"
HVIGOR="${HVIGOR_JS:-/root/.nvm/versions/node/v22.22.3/lib/node_modules/@ohos/hvigor/bin/hvigor.js}"

[ -d "$SDK" ] || { echo "找不到 SDK：$SDK（用 DEVECO_SDK_HOME 指定）"; exit 1; }
[ -f "$HVIGOR" ] || { echo "找不到 hvigor：$HVIGOR（用 HVIGOR_JS 指定）"; exit 1; }

BP="build-profile.json5"
EBP="entry/build-profile.json5"
HVC="hvigor/hvigor-config.json5"
BAK="$(mktemp -d)"
cp "$BP" "$BAK/bp"
cp "$EBP" "$BAK/ebp"
cp "$HVC" "$BAK/hvc"
restore() {
  cp "$BAK/bp" "$BP"
  cp "$BAK/ebp" "$EBP"
  cp "$BAK/hvc" "$HVC"
  rm -rf "$BAK"
}
trap restore EXIT

# 切到 OpenHarmony 配置
python3 - "$BP" "$EBP" "$HVC" <<'PY'
import sys
bp, ebp, hvc = sys.argv[1], sys.argv[2], sys.argv[3]

s = open(bp, encoding='utf-8').read()
s = s.replace('"compatibleSdkVersion": "5.0.0(12)"',
              '"compileSdkVersion": 12,\n        "compatibleSdkVersion": 12')
s = s.replace('"runtimeOS": "HarmonyOS"', '"runtimeOS": "OpenHarmony"')
# OpenHarmony 配置不需要 signingConfig，去掉避免 "No signingConfig" 干扰
s = s.replace('        "signingConfig": "default",\n', '')
open(bp, 'w', encoding='utf-8').write(s)

s = open(ebp, encoding='utf-8').read()
s = s.replace('"runtimeOS": "HarmonyOS"', '"runtimeOS": "OpenHarmony"')
open(ebp, 'w', encoding='utf-8').write(s)

# OpenHarmony 的 hvigor schema 不接受 hvigorVersion，且插件版本必须与 SDK 匹配（5.8.9）
hv = '''{
  "modelVersion": "5.0.0",
  "dependencies": {
    "@ohos/hvigor-ohos-plugin": "5.8.9"
  },
  "execution": {
    "daemon": true,
    "incremental": true,
    "parallel": true,
    "typeCheck": false
  },
  "logging": {
    "level": "info"
  },
  "debugging": {
    "stacktrace": false
  },
  "nodeOptions": {
    "maxOldSpaceSize": 4096
  }
}
'''
open(hvc, 'w', encoding='utf-8').write(hv)
PY

rm -rf "$HOME/.hvigor/daemon"
DEVECO_SDK_HOME="$SDK" "$NODE_BIN" "$HVIGOR" \
  --mode module -p product=default -p buildMode=release assembleHap

OUT="entry/build/default/outputs/default/entry-default-unsigned.hap"
[ -f "$OUT" ] && ls -l "$OUT"
