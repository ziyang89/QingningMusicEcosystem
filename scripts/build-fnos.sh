#!/usr/bin/env bash
# 构建青柠音乐飞牛 fnOS 安装包（.fpk）
# 默认 x86_64 → dist/QingNingMusic_<版本>_x86.fpk；--arch arm 构建 ARM64（aarch64）→ dist/QingNingMusic_<版本>_arm.fpk
# 依赖：orange-music/.toolchain 下的 zig（交叉编译用）、fnpack.exe（官方打包工具）；Windows Git Bash 下运行。
# 用法：bash orange-music/scripts/build-fnos.sh [--arch x86|arm|all] [--skip-build] [--nosign]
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

ARCH_ARG="x86"
SKIP_BUILD=0
NO_SIGN=0
while [ $# -gt 0 ]; do
  case "$1" in
    --arch) ARCH_ARG="${2:-}"; shift 2 ;;
    --arch=*) ARCH_ARG="${1#--arch=}"; shift ;;
    --skip-build) SKIP_BUILD=1; shift ;;
    --nosign) NO_SIGN=1; shift ;;
    *) echo "未知参数：$1（用法：--arch x86|arm|all [--skip-build] [--nosign]）"; exit 1 ;;
  esac
done

# 参数别名 → manifest 的 platform（x86 / arm）；all = 依次打两个包
case "$ARCH_ARG" in
  all|both) ARCHS=(x86 arm) ;;
  x86|x86_64|amd64) ARCHS=(x86) ;;
  arm|arm64|aarch64) ARCHS=(arm) ;;
  *) echo "不支持的 --arch：$ARCH_ARG（可选 x86 / arm / all）"; exit 1 ;;
esac

target_of() {
  case "$1" in
    x86) echo "x86_64-unknown-linux-musl" ;;
    arm) echo "aarch64-unknown-linux-musl" ;;
  esac
}

if command -v node >/dev/null 2>&1; then
  echo "==> 生成图标"
  node "$ROOT/scripts/make-fnos-icons.mjs"
fi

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

for A in "${ARCHS[@]}"; do
  TARGET="$(target_of "$A")"
  BUILD_DIR="$ROOT/fnos/.build/$A"
  BIN_CACHE="$BUILD_DIR/qingning-music"

  if [ "$SKIP_BUILD" != "1" ]; then
    echo "==> [$A] 交叉编译 $TARGET（rust 1.89.0 + zig）"
    (
      export PATH="$ZIG_DIR:$HOME/.cargo/bin:$PATH"
      export ZIG_GLOBAL_CACHE_DIR="$TOOL/zig-cache-global" ZIG_LOCAL_CACHE_DIR="$TOOL/zig-cache-local"
      unset CC AR
      cd "$ROOT/server"
      cargo +1.89.0 zigbuild --release --target "$TARGET"
    )
    mkdir -p "$BUILD_DIR"
    cp "$ROOT/server/target/$TARGET/release/qingning-music" "$BIN_CACHE"
    # x86 沿用原约定：同步一份到包目录（--skip-build 时可直接复用）
    if [ "$A" = "x86" ]; then
      cp "$BIN_CACHE" "$PKG/app/bin/qingning-music"
    fi
  fi

  # 找编译产物：优先 .build/<arch> 缓存，其次 x86 包目录里的旧产物
  BIN="$BIN_CACHE"
  if [ ! -f "$BIN" ] && [ "$A" = "x86" ] && [ -f "$PKG/app/bin/qingning-music" ]; then
    BIN="$PKG/app/bin/qingning-music"
  fi
  [ -f "$BIN" ] || { echo "缺少 $TARGET 的编译产物（$BIN_CACHE），请去掉 --skip-build 先交叉编译"; exit 1; }

  # 打包目录按架构单独 staging：manifest 的 platform 必须与二进制架构一致（x86 / arm），
  # 写错应用中心会拒装；其余文件（cmd / config / ui / wizard / 图标）两种架构完全一致。
  STAGE="$BUILD_DIR/pkg/qingningmusic"
  rm -rf "$STAGE"
  mkdir -p "$(dirname "$STAGE")"
  cp -r "$PKG" "$STAGE"
  rm -f "$STAGE/app/bin/qingning-music"
  cp "$BIN" "$STAGE/app/bin/qingning-music"
  sed -i -E "s/^platform[[:space:]]*=.*/platform              = ${A}/" "$STAGE/manifest"
  grep -qE "^platform[[:space:]]*=[[:space:]]*${A}[[:space:]]*$" "$STAGE/manifest" \
    || { echo "manifest 的 platform 改写失败（应为 ${A}）"; exit 1; }

  echo "==> [$A] 设置可执行权限 / 统一 LF 换行"
  chmod +x "$STAGE/cmd"/* "$STAGE/app/bin/qingning-music" 2>/dev/null || true
  ls -la "$STAGE/app/bin/"

  echo "==> [$A] fnpack build ${SIGN_DESC}"
  mkdir -p "$ROOT/dist"
  rm -f "$ROOT/fnos/${APPNAME}.fpk" "$ROOT/fnos/qingningmusic.fpk"
  ( cd "$ROOT/fnos" && "$TOOL/fnpack.exe" build "${SIGN_ARGS[@]}" -d "$STAGE" )
  FPK="$ROOT/fnos/${APPNAME}.fpk"
  [ -f "$FPK" ] || { echo "未找到生成的 $FPK，请检查 fnpack 输出"; exit 1; }
  DEST="$ROOT/dist/QingNingMusic_${VERSION}_${A}.fpk"
  mv -f "$FPK" "$DEST"
  echo "==> [$A] 产物：$DEST ($(du -h "$DEST" | cut -f1))"
done
