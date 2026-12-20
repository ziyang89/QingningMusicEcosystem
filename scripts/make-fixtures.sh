#!/usr/bin/env bash
# 生成一批极小的测试音频（不同格式/标签/封面/无标签），用于验证小橙音乐扫描与播放
# 封面优先用 scripts/make-covers.mjs 渲染的渐变图（与网页/客户端占位封面同款）；缺失时用 ffmpeg 渐变兜底
set -e
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
M="$ROOT/testdata/music"
C="$ROOT/testdata/covers"
if [ -d "$M" ]; then find "$M" -mindepth 1 -delete 2>/dev/null || true; fi
mkdir -p "$M" "$C"

mk_cover() { # 名称 c0 c1 c2 c3 x1 y1
  if [ ! -f "$C/$1.png" ]; then
    ffmpeg -y -loglevel error -f lavfi -i "gradients=s=640x640:c0=$2:c1=$3:c2=$4:c3=$5:nb_colors=4:type=linear:x0=0:y0=0:x1=$6:y1=$7" -frames:v 1 "$C/$1.png"
  fi
}
mk_cover plum   0x7C2233 0x3B2230 0xFF9AAA 0x241A22 640 640
mk_cover amber  0x5E3F22 0x2B2118 0xF0C6A8 0x3A2A1C 640 640
mk_cover olive  0x3F4A2A 0x1E2118 0xD7E39A 0x262B1C 640 640
mk_cover teal   0x2F5E4A 0x1E2A22 0xA9D8C7 0x1C2A26 640 640
mk_cover violet 0x3C3556 0x23202E 0xB9A7FF 0x1E1B28 640 640

# A: FLAC + 中文标签 + 内嵌封面 + 同名 .lrc
D="$M/林忆莲 - 这些那些"; mkdir -p "$D"
ffmpeg -y -loglevel error -f lavfi -i "sine=frequency=440:duration=6" -i "$C/plum.png" \
  -map 0:a -map 1:v -c:a flac -disposition:v attached_pic \
  -metadata title="这些那些" -metadata artist="林忆莲" -metadata album="Love, Sandy" -metadata track="1" -metadata date="1995" -metadata genre="国语流行" \
  "$D/01 这些那些.flac"
cat > "$D/01 这些那些.lrc" <<'LRC'
[00:00.00]这些那些 - 林忆莲
[00:01.00]相爱可以再快一些
[00:03.00]只要感觉对
LRC

# B: MP3 + 中文标签 + 目录 cover.jpg（不内嵌）
D="$M/周杰伦 - 叶惠美"; mkdir -p "$D"
cp "$C/amber.png" "$D/cover.jpg"
ffmpeg -y -loglevel error -f lavfi -i "sine=frequency=523:duration=5" -c:a libmp3lame -b:a 128k \
  -metadata title="晴天" -metadata artist="周杰伦" -metadata album="叶惠美" -metadata track="3" -metadata date="2003" -metadata genre="华语流行" \
  "$D/01 晴天.mp3"

# C: MP3 英文标签 + 内嵌封面
D="$M/Fools Garden - Dish of the Day"; mkdir -p "$D"
ffmpeg -y -loglevel error -f lavfi -i "sine=frequency=330:duration=5" -i "$C/olive.png" \
  -map 0:a -map 1:v -c:a libmp3lame -b:a 128k -c:v png -id3v2_version 3 -disposition:v attached_pic \
  -metadata title="Lemon Tree" -metadata artist="Fools Garden" -metadata album="Dish of the Day" -metadata track="1" -metadata date="1995" \
  "$D/01 Lemon Tree.mp3"

# D: 无标签 OGG（测试文件名兜底与程序化占位封面）
D="$M/未命名"; mkdir -p "$D"
ffmpeg -y -loglevel error -f lavfi -i "sine=frequency=660:duration=4" -c:a libvorbis -q:a 3 "$D/untagged track.ogg"

# E: ALAC M4A（转码接口测试）
D="$M/ALAC测试"; mkdir -p "$D"
ffmpeg -y -loglevel error -f lavfi -i "sine=frequency=392:duration=5" -i "$C/violet.png" \
  -map 0:a -map 1:v -c:a alac -c:v png -disposition:v attached_pic \
  -metadata title="ALAC Sample" -metadata artist="小橙测试" -metadata album="Codec Tests" -metadata track="1" "$D/alac sample.m4a"

# F: AAC M4A
D="$M/田馥甄 - 要去什么地方"; mkdir -p "$D"
ffmpeg -y -loglevel error -f lavfi -i "sine=frequency=587:duration=5" -i "$C/teal.png" \
  -map 0:a -map 1:v -c:a aac -b:a 128k -c:v png -disposition:v attached_pic \
  -metadata title="要去什么地方" -metadata artist="田馥甄" -metadata album="要去什么地方" -metadata track="1" "$D/01 要去什么地方.m4a"

echo "fixtures ready: $M"
find "$M" -type f | sort
