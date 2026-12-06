#!/usr/bin/env bash
# ============================================================================
#  GY Music · 一键发布到 GitHub
#
#  用法：  bash publish.sh
#          bash publish.sh gy-music            # 指定仓库名
#          GY_PRIVATE=1 bash publish.sh        # 建私有仓库
#
#  这个脚本全程走浏览器授权，任何时候都不需要把 token 粘贴到聊天窗口，
#  也不需要把 token 写进任何文件。凭据只存在你自己电脑的系统钥匙串里。
# ============================================================================
set -euo pipefail

REPO="${1:-${GY_REPO:-gy-music}}"
VERSION="${GY_VERSION:-0.2.0}"
PRIVATE_FLAG=""
[ "${GY_PRIVATE:-0}" = "1" ] && PRIVATE_FLAG="--private" || PRIVATE_FLAG="--public"

C_G=$'\033[36m'; C_Y=$'\033[33m'; C_R=$'\033[31m'; C_B=$'\033[1m'; C_0=$'\033[0m'
info() { printf '%s▸ %s%s\n' "$C_G" "$*" "$C_0"; }
warn() { printf '%s! %s%s\n' "$C_Y" "$*" "$C_0"; }
die()  { printf '%s✗ %s%s\n' "$C_R" "$*" "$C_0" >&2; exit 1; }

cd "$(dirname "$0")"

# ---------------------------------------------------------------- 前置检查
command -v git >/dev/null 2>&1 || die "没找到 git，请先安装：https://git-scm.com/downloads"
[ -d .git ] || die "当前目录不是 git 仓库，请确认你解压的是完整包（含 .git 目录）"

OWNER=""

# ---------------------------------------------------------------- 方案 A：gh
if command -v gh >/dev/null 2>&1; then
  info "检测到 GitHub CLI"

  if ! gh auth status >/dev/null 2>&1; then
    printf '\n'
    info "即将打开浏览器授权。页面里会显示一个 8 位设备码，粘贴进去点授权即可。"
    printf '\n'
    gh auth login --hostname github.com --git-protocol https --web
  fi

  OWNER="$(gh api user --jq .login)"
  info "已登录：${C_B}${OWNER}${C_0}"

  # gh 默认分支习惯是 main
  git branch -M main

  if gh repo view "${OWNER}/${REPO}" >/dev/null 2>&1; then
    warn "仓库 ${OWNER}/${REPO} 已存在，改为增量推送"
    if git remote get-url origin >/dev/null 2>&1; then
      git remote set-url origin "https://github.com/${OWNER}/${REPO}.git"
    else
      git remote add origin "https://github.com/${OWNER}/${REPO}.git"
    fi
    git push -u origin main
  else
    info "创建仓库 ${OWNER}/${REPO} 并推送"
    gh repo create "${OWNER}/${REPO}" "$PRIVATE_FLAG" \
      --source=. --remote=origin --push \
      --description "GY Music · 自托管音乐服务器（服务端 + Android / 鸿蒙 / Windows 四端）"
  fi

# ---------------------------------------------------------------- 方案 B：纯 git
else
  warn "没装 GitHub CLI，走纯 git 流程"
  printf '\n  先在浏览器里建一个空仓库（不要勾选 README / .gitignore）：\n'
  printf '  %shttps://github.com/new?name=%s%s\n\n' "$C_B" "$REPO" "$C_0"
  [ -n "${GY_OWNER:-}" ] || read -r -p "  你的 GitHub 用户名: " GY_OWNER
  [ -n "${GY_OWNER:-}" ] || die "用户名不能为空"
  OWNER="$GY_OWNER"

  git branch -M main
  if git remote get-url origin >/dev/null 2>&1; then
    git remote set-url origin "https://github.com/${OWNER}/${REPO}.git"
  else
    git remote add origin "https://github.com/${OWNER}/${REPO}.git"
  fi

  info "推送中。如果弹窗要求登录，选浏览器登录；要求密码时填 Personal Access Token。"
  git push -u origin main
fi

# ---------------------------------------------------------------- 打 tag 触发构建
# 有些机器从没配过 git user，会导致 git tag -a 失败，这里补一个仓库级默认值
if [ -z "$(git config user.email 2>/dev/null || true)" ]; then
  warn "本机未配置 git 身份，使用仓库级默认值（不影响提交者显示）"
  git config user.name "${OWNER}"
  git config user.email "${OWNER}@users.noreply.github.com"
fi

REMOTE_TAG="$(git ls-remote --tags origin "v${VERSION}" 2>/dev/null || true)"
if [ -n "$REMOTE_TAG" ]; then
  warn "远端已存在 tag v${VERSION}，跳过"
else
  if git rev-parse "v${VERSION}" >/dev/null 2>&1; then
    info "本地已有 tag v${VERSION}，直接推送"
  else
    git tag -a "v${VERSION}" -m "GY Music ${VERSION}"
  fi
  info "推送 tag v${VERSION} → 触发镜像构建"
  git push origin "v${VERSION}"
fi

# ---------------------------------------------------------------- 生成本地部署包
OUT="deploy-out"
mkdir -p "$OUT"

rnd() {
  if command -v openssl >/dev/null 2>&1; then
    openssl rand -hex "$1"
  else
    head -c "$(( $1 * 2 ))" /dev/urandom | od -An -tx1 | tr -d ' \n'
  fi
}

if [ -f "$OUT/.env" ]; then
  warn "$OUT/.env 已存在，保留原密码"
else
  cat > "$OUT/.env" <<EOF
# GY Music 生产环境配置（由 publish.sh 生成）
IMAGE_PREFIX=ghcr.io/${OWNER}
TAG=${VERSION}
GITHUB_REPO=${OWNER}/${REPO}

PG_PASSWORD=$(rnd 16)
ADMIN_USER=admin
ADMIN_PASSWORD=$(rnd 8)
JWT_SECRET=$(rnd 32)

TZ=Asia/Shanghai
API_PORT=8080
ADMIN_PORT=8081

# 改成你 NAS / 服务器上真实存在的音乐目录（绝对路径最稳）
MUSIC_DIR=/volume1/music

UPDATE_MIRRORS=
EOF
  chmod 600 "$OUT/.env"
fi

cp compose/docker-compose.yml "$OUT/docker-compose.yml"

printf '\n%s══════════════════════════════════════════════════════%s\n' "$C_B" "$C_0"
printf '%s 完成%s\n' "$C_B" "$C_0"
printf '%s══════════════════════════════════════════════════════%s\n' "$C_B" "$C_0"
printf '  仓库      %shttps://github.com/%s/%s%s\n' "$C_G" "$OWNER" "$REPO" "$C_0"
printf '  构建进度  %shttps://github.com/%s/%s/actions%s\n' "$C_G" "$OWNER" "$REPO" "$C_0"
printf '  安装包    %shttps://github.com/%s/%s/releases/tag/v%s%s\n' "$C_G" "$OWNER" "$REPO" "$VERSION" "$C_0"
printf '\n  部署（把 %s 整个目录拷到服务器后执行）：\n' "$OUT"
printf '    cd %s && docker compose up -d\n' "$OUT"
printf '\n  首次启动后看日志拿管理员密码：\n'
printf '    cat %s/.env | grep ADMIN_PASSWORD\n\n' "$OUT"
