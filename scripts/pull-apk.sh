#!/usr/bin/env bash
# 拉取手机端 APK：默认取最新 Release，也可指定 tag
# 用法: ./scripts/pull-apk.sh [latest|v0.5.0] [输出目录, 默认 dist/android]
set -euo pipefail

REPO="${GY_REPO:-1240882294/gy-music}"
TAG="${1:-latest}"
DEST="${2:-dist/android}"
mkdir -p "$DEST"

# releases/latest 会 302 到 /releases/tag/<tag>，优先用 gh，失败再解析重定向
resolve_tag() {
  if [ "$TAG" != "latest" ]; then printf '%s' "$TAG"; return; fi
  local t=""
  if command -v gh >/dev/null 2>&1; then
    t=$(gh release view --repo "$REPO" --json tagName -q .tagName 2>/dev/null || true)
  fi
  if ! printf '%s' "$t" | grep -Eq '^v?[0-9]+\.[0-9]+'; then
    local i u
    for i in 1 2 3; do
      u=$(curl -sIL --max-time 20 -o /dev/null -w '%{url_effective}' "https://github.com/${REPO}/releases/latest" || true)
      case "$u" in
        */releases/tag/*) t="${u##*/}"; break ;;
      esac
      sleep 1
    done
  fi
  printf '%s' "$t"
}

TAG_NAME=$(resolve_tag)
if ! printf '%s' "$TAG_NAME" | grep -Eq '^v?[0-9]+\.[0-9]+'; then
  echo "错误: 无法解析最新版本号 (得到 '${TAG_NAME}')" >&2
  exit 1
fi

echo "==> 版本 ${TAG_NAME}"

# 资产名固定为 gy-music-<版本号去 v>.apk
VER="${TAG_NAME#v}"
NAME="gy-music-${VER}.apk"
URL="https://github.com/${REPO}/releases/download/${TAG_NAME}/${NAME}"

curl -fL --retry 3 --retry-delay 2 --progress-bar -o "${DEST}/${NAME}" "$URL"

# 必须是合法 APK（zip 容器）
if ! unzip -l "${DEST}/${NAME}" >/dev/null 2>&1; then
  echo "错误: ${NAME} 不是有效的 APK" >&2
  rm -f "${DEST}/${NAME}"
  exit 1
fi

SIZE=$(stat -c%s "${DEST}/${NAME}")
echo "==> 大小 ${SIZE} 字节"
sha256sum "${DEST}/${NAME}"
echo "==> 已保存 ${DEST}/${NAME}"
