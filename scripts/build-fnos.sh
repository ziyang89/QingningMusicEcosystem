#!/usr/bin/env bash
# 构建青柠音乐飞牛 fnOS 安装包（x86_64 .fpk）
# 依赖：orange-music/.toolchain 下的 zig（交叉编译用）、fnpack.exe（官方打包工具）；Windows Git Bash 下运行。
# 用法：bash orange-music/scripts/build-fnos.sh [--skip-build] [--nosign]
# 签名：默认使用 .toolchain/certs/developer.crt + developer.key（飞牛开发者证书，不入库），存在即签名；
#       也可用环境变量 QN_CERT / QN_KEY 指定证书路径；--nosign 强制不签名（仅本地调试）。
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
source "$ROOT/scripts/env.sh"
TOOL="$ROOT/.toolchain"
ZIG_DIR="$(ls -d "$TOOL"/zig-x86_64-windows-* 2>/dev/null | head -n 1 || true)"
[ -n "$ZIG_DIR" ] || { echo "缺少 zig：请解压到 $TOOL/zig-x86_64-windows-*"; exit 1; }
[ -f "$TOOL/fnpack.exe" ] || { echo "缺少 fnpack：请下载 fnpack-1.3.4-windows-amd64 到 $TOOL/fnpack.exe"; exit 1; }

PKG="$ROOT/fnos/qingningmusic"
VERSION="$(grep -E '^version' "$PKG/manifest" | head -n 1 | awk '{print $3}')"
APPNAME="$(grep -E '^appname' "$PKG/manifest" | head -n 1 | awk '{print $3}')"

SKIP_BUILD=0
NO_SIGN=0
for a in "$@"; do
  case "$a" in
    --skip-build) SKIP_BUILD=1 ;;
    --nosign) NO_SIGN=1 ;;
  esac
done

if [ "$SKIP_BUILD" != "1" ]; then
  echo "==> 交叉编译 x86_64-unknown-linux-musl（rust 1.89.0 + zig）"
  (
    export PATH="$ZIG_DIR:$HOME/.cargo/bin:$PATH"
    export ZIG_GLOBAL_CACHE_DIR="$TOOL/zig-cache-global" ZIG_LOCAL_CACHE_DIR="$TOOL/zig-cache-local"
    unset CC AR
    cd "$ROOT/server"
    cargo +1.89.0 zigbuild --release --target x86_64-unknown-linux-musl
  )
  cp "$ROOT/server/target/x86_64-unknown-linux-musl/release/qingning-music" "$PKG/app/bin/qingning-music"
fi

if command -v node >/dev/null 2>&1; then
  echo "==> 生成图标"
  node "$ROOT/scripts/make-fnos-icons.mjs"
fi

echo "==> 设置可执行权限 / 统一 LF 换行"
chmod +x "$PKG/cmd"/* "$PKG/app/bin/qingning-music" 2>/dev/null || true
ls -la "$PKG/app/bin/"

SIGN_ARGS=(--nosign)
SIGN_DESC="不签名（--nosign）"
if [ "$NO_SIGN" != "1" ]; then
  CERT="${QN_CERT:-$TOOL/certs/developer.crt}"
  KEY="${QN_KEY:-$TOOL/certs/developer.key}"
  if [ -f "$CERT" ] && [ -f "$KEY" ]; then
    SIGN_ARGS=(--cert "$CERT" --key "$KEY")
    SIGN_DESC="开发者证书签名（$CERT）"
  else
    echo "!! 未找到证书 $CERT / $KEY，退回不签名打包"
  fi
fi
echo "==> fnpack build ${SIGN_DESC}"
mkdir -p "$ROOT/dist"
rm -f "$ROOT/fnos/${APPNAME}.fpk" "$ROOT/fnos/qingningmusic.fpk"
( cd "$ROOT/fnos" && "$TOOL/fnpack.exe" build "${SIGN_ARGS[@]}" -d "$PKG" )
FPK="$ROOT/fnos/${APPNAME}.fpk"
[ -f "$FPK" ] || { echo "未找到生成的 $FPK，请检查 fnpack 输出"; exit 1; }
DEST="$ROOT/dist/QingNingMusic_${VERSION}_x86.fpk"
mv -f "$FPK" "$DEST"
echo "==> 产物：$DEST ($(du -h "$DEST" | cut -f1))"
