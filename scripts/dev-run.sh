#!/usr/bin/env bash
# 启动小橙音乐开发实例（测试曲库 + devdata 数据目录）
set -e
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
source "$ROOT/scripts/env.sh"
[ -d "$ROOT/testdata/music" ] || bash "$ROOT/scripts/make-fixtures.sh"
cd "$ROOT/server"
if [ ! -x target/debug/xiaocheng-music.exe ] && [ ! -f target/debug/xiaocheng-music.exe ]; then
  cargo build
fi
BIN=target/debug/xiaocheng-music.exe
[ -f target/release/xiaocheng-music.exe ] && BIN=target/release/xiaocheng-music.exe
exec "$BIN" --bind "${XC_BIND:-127.0.0.1:58300}" --data-dir "$ROOT/devdata" \
  --music-dirs "$ROOT/testdata/music" --admin-user admin --admin-password "${XC_ADMIN_PASSWORD:-test1234}" \
  --scan-on-start "$@"
