#!/usr/bin/env bash
# 把最新一版的三端安装包同步到本地固定位置，并生成清单。
#
# 用法：
#   ./sync-latest.sh              # 自动取 GitHub 上最新的正式 tag
#   ./sync-latest.sh 0.9.0        # 指定版本
#
# 产物落点：
#   /workspace/gy-music-<版本>.apk          根目录，带版本号，用户最容易找到
#   /workspace/gy-music-latest.apk          根目录，固定名，脚本/文档引用
#   /workspace/安装包/最新版/                三端汇总 + MANIFEST.txt（覆盖上一版，只留最新）
#   /workspace/安装包/{android,windows,harmony}/  分类归档，历史版本保留
set -euo pipefail

REPO="${GY_REPO:-1240882294/gy-music}"
DEST_ROOT="/workspace"
DEST_PKG="$DEST_ROOT/安装包"
OUT="$DEST_PKG/最新版"

VER="${1:-}"
if [ -z "$VER" ]; then
  VER=$(curl -fsSL -m 25 "https://api.github.com/repos/$REPO/releases/latest" \
        | python3 -c "import sys,json;print(json.load(sys.stdin)['tag_name'].lstrip('v'))")
fi
echo "==> 目标版本 $VER"

mkdir -p "$DEST_PKG/android" "$DEST_PKG/windows" "$DEST_PKG/harmony" "$OUT"

fetch() { # fetch <资产名> <落地路径>
  local name="$1" out="$2" code
  if [ -s "$out" ]; then
    echo "    已存在，跳过 $name"
    return 0
  fi
  for i in 1 2 3; do
    code=$(curl -L -m 300 --retry 2 -s -o "$out" -w '%{http_code}' \
      "https://github.com/$REPO/releases/download/v$VER/$name" || echo 000)
    if [ "$code" = "200" ] && [ -s "$out" ]; then
      echo "    下载成功 $name ($(stat -c %s "$out") 字节)"
      return 0
    fi
    rm -f "$out"; sleep 3
  done
  echo "    !! 下载失败 $name (HTTP $code)" >&2
  return 1
}

fetch "gy-music-$VER.apk"                       "$DEST_PKG/android/gy-music-$VER.apk"                      || true
fetch "GY-Music_${VER}_x64-setup.exe"           "$DEST_PKG/windows/GY-Music_${VER}_x64-setup.exe"          || true
fetch "gy-music-$VER-harmony-unsigned.hap"      "$DEST_PKG/harmony/gy-music-$VER-harmony-unsigned.hap"     || true

APK="$DEST_PKG/android/gy-music-$VER.apk"
[ -s "$APK" ] || { echo "没有拿到 APK，终止"; exit 1; }

# APK 合法性粗检：ZIP 魔数 + 体积下限
head -c 2 "$APK" | grep -q 'PK' || { echo "APK 不是合法 ZIP"; exit 1; }
[ "$(stat -c %s "$APK")" -gt 5000000 ] || { echo "APK 体积异常"; exit 1; }

cp -f "$APK" "$DEST_ROOT/gy-music-$VER.apk"
cp -f "$APK" "$DEST_ROOT/gy-music-latest.apk"

# APK 不能直接上传资料库（平台不支持该类型），打成 zip 才能进产物区
ZIP="$DEST_ROOT/gy-music-$VER-android.zip"
if [ ! -f "$ZIP" ] || [ "$APK" -nt "$ZIP" ]; then
  TMPD=$(mktemp -d)
  cp -f "$APK" "$TMPD/"
  cat > "$TMPD/安装说明.txt" <<EOT
GY Music 安卓客户端 $VER
文件：gy-music-$VER.apk
SHA256：$(sha256sum "$APK" | cut -d' ' -f1)
包名：com.gymusic.app
安装：解压后传到手机点击安装；旧版可直接覆盖。
EOT
  ( cd "$TMPD" && zip -q -9 "$ZIP" "gy-music-$VER.apk" "安装说明.txt" )
  rm -rf "$TMPD"
  echo "==> 已生成 $ZIP（资料库只能收 zip）"
fi
echo "==> 根目录副本已更新"

rm -f "$OUT"/*.apk "$OUT"/*.exe "$OUT"/*.hap 2>/dev/null || true
cp -f "$APK" "$OUT/"
for f in "$DEST_PKG/windows/GY-Music_${VER}_x64-setup.exe" \
         "$DEST_PKG/harmony/gy-music-$VER-harmony-unsigned.hap"; do
  [ -s "$f" ] && cp -f "$f" "$OUT/"
done

VER="$VER" OUT="$OUT" python3 - <<'PY'
import hashlib, os, datetime
ver = os.environ["VER"]; out = os.environ["OUT"]
items = [
    (f"gy-music-{ver}.apk", "Android APK（调试证书签名，可直接覆盖安装）"),
    (f"GY-Music_{ver}_x64-setup.exe", "Windows x64 安装包（Tauri，双击安装）"),
    (f"gy-music-{ver}-harmony-unsigned.hap", "HarmonyOS HAP（未签名，需自签后侧载）"),
]
L = [f"GY Music 最新版产物清单", "=" * 60,
     f"版本        : {ver}",
     f"生成时间    : {datetime.datetime.now():%Y-%m-%d %H:%M:%S}",
     f"发布页      : https://github.com/1240882294/gy-music/releases/tag/v{ver}",
     f"服务端镜像  : ghcr.io/1240882294/gy-music-server:{ver}", "",
     f"{'文件':<42}{'大小(B)':>12}  SHA256", "-" * 100]
for name, note in items:
    p = os.path.join(out, name)
    if not os.path.exists(p):
        L.append(f"{name:<42}{'缺失':>12}"); continue
    h = hashlib.sha256(open(p, "rb").read()).hexdigest()
    L.append(f"{name:<42}{os.path.getsize(p):>12}  {h}")
    L.append(f"  └ {note}")

# 离线镜像包不是每次都有，有就列进清单，没有不占位
import glob
for p in sorted(glob.glob(os.path.join(out, "gy-images-*.tar.gz"))):
    h = hashlib.sha256(open(p, "rb").read()).hexdigest()
    L.append(f"{os.path.basename(p):<42}{os.path.getsize(p):>12}  {h}")
    L.append("  └ 服务端 + 前端离线镜像（docker load 导入，amd64）")
L += ["", "升级顺序：先升级服务端（docker compose pull && docker compose up -d），再装客户端。"]
open(os.path.join(out, "MANIFEST.txt"), "w").write("\n".join(L) + "\n")
print("\n".join(L))
PY

echo
echo "==> 完成。根目录：$DEST_ROOT/gy-music-$VER.apk"
echo "==> 三端汇总：$OUT"
