#!/usr/bin/env bash
# 多架构构建并推送到自有镜像仓库。
#
# 用法：
#   IMAGE_PREFIX=registry.cn-hangzhou.aliyuncs.com/yourns/music ./deploy/build.sh v0.1.0
#   IMAGE_PREFIX=... PLATFORMS=linux/amd64 ./deploy/build.sh        # 只出 x86
#   ./deploy/build.sh v0.1.0 --no-push                              # 只构建不推
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
TAG="${1:-$(git -C "$ROOT" describe --tags --always 2>/dev/null || echo dev)}"
PUSH="--push"
[[ "${2:-}" == "--no-push" ]] && PUSH=""

: "${IMAGE_PREFIX:?请先设置 IMAGE_PREFIX，例如 registry.cn-hangzhou.aliyuncs.com/yourns/music}"
PLATFORMS="${PLATFORMS:-linux/amd64,linux/arm64}"
BUILD_TIME="$(date -u +%Y-%m-%dT%H:%M:%SZ)"

echo "==> image  : ${IMAGE_PREFIX}"
echo "==> tag    : ${TAG}"
echo "==> arch   : ${PLATFORMS}"

# 多架构构建必须用 buildx 的容器驱动，且产物不能 load 到本地
if ! docker buildx inspect musicbuilder >/dev/null 2>&1; then
  docker buildx create --name musicbuilder --driver docker-container --use >/dev/null
else
  docker buildx use musicbuilder
fi

docker buildx build \
  --platform "$PLATFORMS" \
  --build-arg VERSION="$TAG" \
  --build-arg BUILD_TIME="$BUILD_TIME" \
  -t "${IMAGE_PREFIX}/gy-music-server:${TAG}" \
  -t "${IMAGE_PREFIX}/gy-music-server:latest" \
  ${PUSH} \
  "$ROOT/services/server"

docker buildx build \
  --platform "$PLATFORMS" \
  -t "${IMAGE_PREFIX}/gy-music-admin:${TAG}" \
  -t "${IMAGE_PREFIX}/gy-music-admin:latest" \
  ${PUSH} \
  "$ROOT/clients/admin"

echo "==> done: ${IMAGE_PREFIX}/gy-music-server:${TAG} , ${IMAGE_PREFIX}/gy-music-admin:${TAG}"
