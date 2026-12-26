# syntax=docker/dockerfile:1
# 青柠音乐 · 服务端 Docker 镜像（含内置 Web 端）
#
# 构建（在仓库根目录，即本文件所在目录执行）：
#   docker build -t qingning-music .
# 运行：
#   docker run -d --name qingning-music -p 58300:58300 -p 58309:58309/udp \
#     -v qingning-data:/data -v /path/to/music:/music:ro -e QN_MUSIC_DIRS=/music qingning-music
# 或直接用仓库根目录的 docker-compose.yml（docker compose up -d）。
#
# 多阶段构建：rust 编译 → debian-slim 运行；运行镜像内置 ffmpeg（转码 / 小爱流转推流）。
# 不锁定平台，linux/amd64 与 linux/arm64 均可构建（CI 同时推送两个架构）。

FROM rust:1.89-slim-bookworm AS builder
WORKDIR /src

# rusqlite（bundled SQLite）/ ring 需要 C 编译器
RUN apt-get update \
    && apt-get install -y --no-install-recommends gcc libc6-dev \
    && rm -rf /var/lib/apt/lists/*

# 先只拷依赖清单 + 占位 main.rs，把依赖编译结果留在镜像层里（之后改源码不必重编依赖）
COPY server/Cargo.toml server/Cargo.lock ./server/
RUN mkdir -p server/src \
    && echo 'fn main() {}' > server/src/main.rs \
    && cd server && cargo build --release --locked \
    && rm -rf target/release/deps/qingning_music* target/release/qingning-music*

# 再拷真实源码与内嵌进二进制的 Web 前端
COPY server/src ./server/src
COPY web ./web
RUN cd server && cargo build --release --locked

FROM debian:bookworm-slim

LABEL org.opencontainers.image.title="青柠音乐 服务端" \
      org.opencontainers.image.description="青柠音乐生态版 · 自建 NAS 音乐服务端（内置 Web 端，含 ffmpeg 转码）" \
      org.opencontainers.image.source="https://github.com/ziyang89/QingningMusicEcosystem" \
      org.opencontainers.image.licenses="CC-BY-SA-4.0"

# ffmpeg：转码与小爱流转推流；curl：容器健康检查；tzdata：支持 TZ 环境变量
RUN apt-get update \
    && apt-get install -y --no-install-recommends ca-certificates curl ffmpeg tzdata \
    && rm -rf /var/lib/apt/lists/*

COPY --from=builder /src/server/target/release/qingning-music /usr/local/bin/qingning-music

# 数据目录（SQLite、封面 / 歌词 / 转码缓存）挂到 /data；音乐目录建议只读挂到 /music，并用 QN_MUSIC_DIRS 指定
ENV QN_DATA_DIR=/data \
    QN_SCAN_ON_START=true

VOLUME ["/data"]
EXPOSE 58300
EXPOSE 58309/udp

HEALTHCHECK --interval=30s --timeout=5s --start-period=15s --retries=3 \
    CMD curl -fsS http://127.0.0.1:58300/api/v1/ping >/dev/null || exit 1

ENTRYPOINT ["/usr/local/bin/qingning-music"]
