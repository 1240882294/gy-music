#!/usr/bin/env bash
# ============================================================================
#  GY Music · HAP 签名
#
#  前提：
#   1. 已用 DevEco 构建出未签名包（entry/build/default/outputs/default/entry-default-unsigned.hap）
#   2. 你的华为开发者证书三件套放进 ./signing/：
#        release.p12   私钥库
#        release.p7b   调试 profile（里面绑定了允许安装的设备 UDID）
#        release.cer   开发者证书
#
#  用法：
#   P12_PASS=你的密码 ./sign-hap.sh entry-default-unsigned.hap gy-music-signed.hap
# ============================================================================
set -euo pipefail

IN="${1:-}"
OUT="${2:-gy-music-signed.hap}"
[ -n "$IN" ] && [ -f "$IN" ] || {
  echo "用法: P12_PASS=xxx $0 <unsigned.hap> [out.hap]"; exit 1; }

SIGN_DIR="${SIGN_DIR:-./signing}"
P12="${SIGN_DIR}/release.p12"
P7B="${SIGN_DIR}/release.p7b"
CER="${SIGN_DIR}/release.cer"
ALIAS="${KEY_ALIAS:-releaseKey}"
P12_PASS="${P12_PASS:?请用 P12_PASS 环境变量传入私钥库密码}"
KEY_PASS="${KEY_PASS:-$P12_PASS}"

for f in "$P12" "$P7B" "$CER"; do
  [ -f "$f" ] || { echo "缺少文件: $f"; exit 1; }
done

# 找 hap-sign-tool.jar：优先用环境变量，其次在 DevEco 里翻
JAR="${HAP_SIGN_TOOL:-}"
if [ -z "$JAR" ]; then
  for root in \
    "/Applications/DevEco-Studio.app/Contents/sdk" \
    "$HOME/Library/Huawei/Sdk" \
    "$HOME/AppData/Local/Huawei/Sdk" \
    "/opt/deveco/sdk" ; do
    [ -d "$root" ] || continue
    JAR="$(find "$root" -name 'hap-sign-tool.jar' 2>/dev/null | head -1)"
    [ -n "$JAR" ] && break
  done
fi
[ -n "$JAR" ] && [ -f "$JAR" ] || {
  echo "没找到 hap-sign-tool.jar，请用 HAP_SIGN_TOOL=/path/to/hap-sign-tool.jar 指定"; exit 1; }

echo "签名工具: $JAR"
echo "输入: $IN"
echo "输出: $OUT"

java -jar "$JAR" sign-app \
  -mode localSign \
  -keyAlias "$ALIAS" \
  -signAlg SHA256withECDSA \
  -keystoreFile "$P12" \
  -keystorePwd "$P12_PASS" \
  -keyPwd "$KEY_PASS" \
  -appCertFile "$CER" \
  -profileFile "$P7B" \
  -inFile "$IN" \
  -outFile "$OUT"

echo "完成: $OUT"
echo "安装: hdc install $OUT"
