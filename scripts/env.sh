#!/usr/bin/env bash
# 小橙音乐开发环境（Windows Git Bash + Rust GNU 工具链 + 便携 mingw gcc）
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
export PATH="$HOME/.cargo/bin:$ROOT/.toolchain/mingw64/bin:$PATH"
export CC="$ROOT/.toolchain/mingw64/bin/gcc.exe"
export AR="$ROOT/.toolchain/mingw64/bin/ar.exe"
