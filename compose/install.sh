#!/usr/bin/env bash
# GY Music 服务器一键安装
#
#   1. 把 docker-compose.yml / .env.example / install.sh 拷到服务器任意目录
#   2. ./install.sh
#
# 第一次运行会生成随机密码并停下来，让你改 ADMIN_PASSWORD 与 MUSIC_DIR；
# 第二次运行才真正拉镜像启动。这个"两步"是故意的——
# 没人愿意登录到一个密码是自己乱码的管理后台。
set -euo pipefail

cd "$(dirname "${BASH_SOURCE[0]}")"

COMPOSE_FILE="docker-compose.yml"
ENV_FILE=".env"

command -v docker >/dev/null || { echo "未安装 docker"; exit 1; }
docker compose version >/dev/null 2>&1 || { echo "未安装 docker compose 插件"; exit 1; }

rand() { head -c 48 /dev/urandom | base64 | tr -d '/+=' | head -c "${1:-24}"; }

if [[ ! -f "$ENV_FILE" ]]; then
  echo "==> 未找到 .env，从模板生成"
  cp .env.example "$ENV_FILE"

  sed -i "s|^PG_PASSWORD=.*|PG_PASSWORD=$(rand 24)|" "$ENV_FILE"
  sed -i "s|^JWT_SECRET=.*|JWT_SECRET=$(rand 40)|" "$ENV_FILE"
  sed -i "s|^WATCHTOWER_TOKEN=.*|WATCHTOWER_TOKEN=$(rand 24)|" "$ENV_FILE"

  IP="$(hostname -I 2>/dev/null | awk '{print $1}')"
  echo
  echo "已生成随机数据库密码、JWT 密钥、Watchtower token。"
  echo
  echo "还需要你改三处（$PWD/$ENV_FILE）："
  echo "  1. ADMIN_PASSWORD  管理后台密码"
  echo "  2. MUSIC_DIR       音乐目录，NAS 上写绝对路径，如 /volume1/music"
  echo "  3. IMAGE_PREFIX    你的镜像前缀，如 ghcr.io/yourname"
  if [[ -n "${IP:-}" ]]; then
    echo
    echo "内网地址大概是 http://${IP}:8081"
  fi
  echo
  echo "改完再跑一次 ./install.sh"
  exit 0
fi

MUSIC_DIR="$(grep -E '^MUSIC_DIR=' "$ENV_FILE" | cut -d= -f2- || echo ./music)"
mkdir -p "$MUSIC_DIR"

echo "==> 拉取镜像"
docker compose -f "$COMPOSE_FILE" --env-file "$ENV_FILE" pull

echo "==> 启动"
docker compose -f "$COMPOSE_FILE" --env-file "$ENV_FILE" up -d

echo
echo "==> 完成"
docker compose -f "$COMPOSE_FILE" --env-file "$ENV_FILE" ps

ADMIN_PORT="$(grep -E '^ADMIN_PORT=' "$ENV_FILE" | cut -d= -f2- || echo 8081)"
IP="$(hostname -I 2>/dev/null | awk '{print $1}')"
echo
echo "管理后台： http://${IP:-localhost}:${ADMIN_PORT}"
echo "开启自动更新： docker compose --profile auto-update up -d"
