#!/usr/bin/env bash
# 生成一批极小的测试音频（不同格式/标签/封面/无标签），用于验证小橙音乐扫描与播放
set -e
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
M="$ROOT/testdata/music"
if [ -d "$M" ]; then find "$M" -mindepth 1 -delete 2>/dev/null || true; fi
mkdir -p "$M"

# 封面图（纯色）
ffmpeg -y -loglevel error -f lavfi -i "color=c=0xff7a1a:s=320x320" -frames:v 1 "$ROOT/testdata/cover_orange.png"
ffmpeg -y -loglevel error -f lavfi -i "color=c=0x2a9d8f:s=320x320" -frames:v 1 "$ROOT/testdata/cover_green.png"

# A: FLAC + 中文标签 + 内嵌封面 + 同名 .lrc
D="$M/林忆莲 - 这些那些"; mkdir -p "$D"
ffmpeg -y -loglevel error -f lavfi -i "sine=frequency=440:duration=6" -i "$ROOT/testdata/cover_orange.png" \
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
cp "$ROOT/testdata/cover_green.png" "$D/cover.jpg"
ffmpeg -y -loglevel error -f lavfi -i "sine=frequency=523:duration=5" -c:a libmp3lame -b:a 128k \
  -metadata title="晴天" -metadata artist="周杰伦" -metadata album="叶惠美" -metadata track="3" -metadata date="2003" -metadata genre="华语流行" \
  "$D/01 晴天.mp3"

# C: MP3 英文标签 + 内嵌封面
D="$M/Fools Garden - Dish of the Day"; mkdir -p "$D"
ffmpeg -y -loglevel error -f lavfi -i "sine=frequency=330:duration=5" -i "$ROOT/testdata/cover_green.png" \
  -map 0:a -map 1:v -c:a libmp3lame -b:a 128k -c:v png -id3v2_version 3 -disposition:v attached_pic \
  -metadata title="Lemon Tree" -metadata artist="Fools Garden" -metadata album="Dish of the Day" -metadata track="1" -metadata date="1995" \
  "$D/01 Lemon Tree.mp3"

# D: 无标签 OGG（测试文件名兜底）
D="$M/未命名"; mkdir -p "$D"
ffmpeg -y -loglevel error -f lavfi -i "sine=frequency=660:duration=4" -c:a libvorbis -q:a 3 "$D/untagged track.ogg"

# E: ALAC M4A（转码接口测试）
D="$M/ALAC测试"; mkdir -p "$D"
ffmpeg -y -loglevel error -f lavfi -i "sine=frequency=392:duration=5" -c:a alac \
  -metadata title="ALAC Sample" -metadata artist="小橙测试" -metadata album="Codec Tests" -metadata track="1" "$D/alac sample.m4a"

# F: AAC M4A
D="$M/田馥甄 - 要去什么地方"; mkdir -p "$D"
ffmpeg -y -loglevel error -f lavfi -i "sine=frequency=587:duration=5" -c:a aac -b:a 128k \
  -metadata title="要去什么地方" -metadata artist="田馥甄" -metadata album="要去什么地方" -metadata track="1" "$D/01 要去什么地方.m4a"

echo "fixtures ready: $M"
find "$M" -type f | sort
