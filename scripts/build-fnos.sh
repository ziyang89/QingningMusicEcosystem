#!/usr/bin/env bash
# 构建小橙音乐飞牛 fnOS 安装包（x86_64 .fpk）
# 依赖：orange-music/.toolchain 下的 zig（交叉编译用）、fnpack.exe（官方打包工具）；Windows Git Bash 下运行。
# 用法：bash orange-music/scripts/build-fnos.sh [--skip-build]
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
source "$ROOT/scripts/env.sh"
TOOL="$ROOT/.toolchain"
ZIG_DIR="$(ls -d "$TOOL"/zig-x86_64-windows-* 2>/dev/null | head -n 1 || true)"
[ -n "$ZIG_DIR" ] || { echo "缺少 zig：请解压到 $TOOL/zig-x86_64-windows-*"; exit 1; }
[ -f "$TOOL/fnpack.exe" ] || { echo "缺少 fnpack：请下载 fnpack-1.3.4-windows-amd64 到 $TOOL/fnpack.exe"; exit 1; }

PKG="$ROOT/fnos/xiaochengmusic"
VERSION="$(grep -E '^version' "$PKG/manifest" | head -n 1 | awk '{print $3}')"

if [ "${1:-}" != "--skip-build" ]; then
  echo "==> 交叉编译 x86_64-unknown-linux-musl（rust 1.89.0 + zig）"
  (
    export PATH="$ZIG_DIR:$HOME/.cargo/bin:$PATH"
    export ZIG_GLOBAL_CACHE_DIR="$TOOL/zig-cache-global" ZIG_LOCAL_CACHE_DIR="$TOOL/zig-cache-local"
    unset CC AR
    cd "$ROOT/server"
    cargo +1.89.0 zigbuild --release --target x86_64-unknown-linux-musl
  )
  cp "$ROOT/server/target/x86_64-unknown-linux-musl/release/xiaocheng-music" "$PKG/app/bin/xiaocheng-music"
fi

if command -v node >/dev/null 2>&1; then
  echo "==> 生成图标"
  node "$ROOT/scripts/make-fnos-icons.mjs"
fi

echo "==> 设置可执行权限 / 统一 LF 换行"
chmod +x "$PKG/cmd"/* "$PKG/app/bin/xiaocheng-music" 2>/dev/null || true
ls -la "$PKG/app/bin/"

echo "==> fnpack build --nosign"
mkdir -p "$ROOT/dist"
OUT="$("$TOOL/fnpack.exe" build --nosign -d "$PKG" 2>&1)" || { echo "$OUT"; exit 1; }
echo "$OUT"
FPK="$(find "$PKG" "$ROOT/fnos" "$PWD" -maxdepth 2 -name "*.fpk" -newer "$PKG/manifest" 2>/dev/null | head -n 1 || true)"
if [ -n "$FPK" ]; then
  DEST="$ROOT/dist/xiaochengmusic_${VERSION}_x86.fpk"
  mv -f "$FPK" "$DEST"
  echo "==> 产物：$DEST ($(du -h "$DEST" | cut -f1))"
else
  echo "未找到生成的 .fpk，请检查 fnpack 输出"; exit 1
fi
