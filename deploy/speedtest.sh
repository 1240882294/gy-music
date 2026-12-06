#!/usr/bin/env bash
# 对比 GitHub Release 直连与常见加速源的下载速度
# 每个源采样 4MB，超时 30s
set -u

ASSET="https://github.com/cli/cli/releases/download/v2.62.0/gh_2.62.0_linux_amd64.tar.gz"
RANGE="0-$((4*1024*1024-1))"

run() {
  local name="$1" url="$2"
  local f=/tmp/spd_"$name".bin
  rm -f "$f"
  local out rc
  out=$(curl -L -s --max-time 30 --retry 1 --retry-delay 1 -r "$RANGE" -o "$f" \
        -w "%{http_code}|%{time_total}|%{speed_download}|%{size_download}" "$url" 2>/dev/null)
  rc=$?
  local code t spd size
  IFS='|' read -r code t spd size <<<"$out"
  [ -z "${code:-}" ] && code=000
  local mbps mb
  mbps=$(awk -v s="${spd:-0}" 'BEGIN{printf "%.2f", s/1048576}')
  mb=$(awk -v s="${size:-0}" 'BEGIN{printf "%.1f", s/1048576}')
  printf "%-14s %-9s %-8s %-6s %-8s rc=%s\n" "$name" "$mbps" "$t" "$code" "${mb}MB" "$rc"
}

printf "%-14s %-9s %-8s %-6s %-8s %s\n" "源" "MB/s" "耗时s" "状态" "下载量" "退出码"
echo "--------------------------------------------------------------------"
run direct      "$ASSET"
run ghfast.top  "https://ghfast.top/$ASSET"
run gh-proxy    "https://gh-proxy.com/$ASSET"
run ghproxy.net "https://ghproxy.net/$ASSET"
run moeyy       "https://github.moeyy.xyz/$ASSET"
run gh.llkk.cc  "https://gh.llkk.cc/$ASSET"
run gitmirror   "https://hub.gitmirror.com/$ASSET"
