# 青柠音乐（服务端 + Web 端）

> 独立音乐服务端：自建曲库 + Web 端 + 小爱音箱流转 + 网络自动发现，面向飞牛 fnOS 打包为 `.fpk`，后续接入青柠音乐 4 端客户端。
> **与车机/TV/平板客户端工程完全隔离**：不改动 `car-app / tv-app / tv-app-legacy / pad-app / github-publish` 任何文件，不共用版本号、数据库、端口与发布包。

- 当前版本：**0.3.4**（版本号在 `server/Cargo.toml` 与 `fnos/qingningmusic/manifest` 两处同步）
- 技术栈：**Rust**（Axum + Tokio + rusqlite/SQLite WAL + Lofty + ffmpeg 子进程 + rustls）+ 原生 JS Web 端（`web/` 编译时嵌入二进制，无构建步骤）
- 飞牛应用包：`com.qingning.music`，产物 `dist/com.qingning.music_<ver>_x86.fpk`（已 gitignore）
- 逐版本更新记录见 [`fnos/README.md`](fnos/README.md)；接口契约见 [`docs/API.md`](docs/API.md)；网络发现与客户端选路规范见 [`docs/NETWORK.md`](docs/NETWORK.md)

## 目录

```
orange-music/
├─ server/                 Rust 服务端（单二进制 qingning-music）
│  ├─ Cargo.toml
│  └─ src/                 main / config / db / models / auth / library / cover / online / tidy
│                          api / error / state / network / tls / xiaomi
├─ web/                    Web 端（index.html / style.css / app.js + fonts/ 自托管字体）
├─ scripts/
│  ├─ env.sh               开发环境（cargo + 便携 mingw gcc）
│  ├─ dev-run.sh           启动本地开发实例（devdata，admin/test1234，58300）
│  ├─ build-fnos.sh        交叉编译 Linux 静态服务端 + 图标 + fnpack 打包 .fpk
│  ├─ smoke_test.py        端到端冒烟（扫描/搜索/收藏/历史/封面/Range/转码/搬家/对账）
│  ├─ accounts_test.py     多账号与权限回归（最高权限管理员/管理员/普通用户）
│  ├─ network_test.py      网络发现、公网地址自动学习、换域名、CORS、UDP 发现
│  ├─ _testkit.py          测试脚本公共工具（Checker + http_json）
│  ├─ make-fixtures.sh     生成测试音频（FLAC/MP3/OGG/ALAC/AAC）
│  ├─ make-covers.mjs      渲染测试封面；make-fnos-icons.mjs 渲染飞牛图标
│  └─ shoot.mjs            多视口截图自检
├─ fnos/                   飞牛 fnOS 应用包工程（qingningmusic/ + README.md 部署与更新记录）
├─ docs/                   API.md / NETWORK.md
├─ dist/                   打包产物（gitignore）
├─ testdata/               测试曲库（gitignore）
└─ .toolchain/             便携 mingw-w64 gcc + zig + fnpack（Windows 编译/打包用，gitignore）
```

## 功能概览

- **曲库**：扫描入库（Lofty 标签 + ffprobe 兜底）、标签整理（`tidy.rs`）、内嵌/目录封面、按内容去重封面与懒生成缩略图、稳定 ID（改名/搬家保留收藏与历史）、缺失对账、运行中增删音乐目录并自动重扫。
- **播放与浏览**：Web 端三栏布局（导航 + 主舞台 + 右栏正在播放）、Bento 首页、全部歌曲/专辑/艺术家/收藏/最近播放/搜索、全屏播放页（黑胶 + 滚动歌词 + 队列/信息抽屉）、列表/单曲/随机模式、`Ctrl K` 搜索、媒体快捷键。
- **流媒体与转码**：`/api/v1/stream/{id}` 支持 Range；`/api/v1/transcode/{id}` ffmpeg 管道转码（mp3/flac/aac/opus）。
- **歌词 / 封面 / 头像在线补全**：QQ 音乐 + 网易云公开接口，按需 + 后台批量，带匹配打分与缓存（`online_meta` 记录已确认缺失，不重复请求）；可在设置里关闭。
- **多账号**：最高权限管理员（最早创建账号）> 管理员 > 普通用户；收藏与播放历史按账号隔离；昵称/头像自定义；登录失败限流；会话 180 天过期 + 每账号最多 20 个。
- **小爱音箱流转**（`xiaomi.rs`）：小米账号密码登录（图形验证码/二次验证）与米家扫码登录、passToken 续期、Mina UBus 推流/暂停/继续/停止/音量；流转时本机静音但状态同步，播完自动续播；多用户占用锁（管理员可强制结束）；不同型号静音下限与暂停/恢复容错；ALAC/APE/WAV 自动转 FLAC、其余转 MP3 缓存。
- **HTTPS**：58300 同端口自动识别 HTTP/HTTPS；管理员在设置页上传 PEM 证书与私钥热生效，重启自动加载；证书保存在数据目录。
- **网络发现**：`serverId`、`/api/v1/ping`、`/api/v1/network`（LAN + 公网端点）、UDP 58309 `QN_DISCOVER_V1` 发现、`/api/*` CORS；公网地址由已登录请求的 `Host` 自动学习（换域名即更新、旧地址留档）；设置页不展示网络卡片，全程自动。
- **飞牛应用包**：x86_64 musl 静态二进制；桌面入口 `type: url` 打开 58300 端口；数据目录 data-share `qingningmusic`；默认账号 `admin / qingning1234`；启动日志 `/vol1/@appdata/com.qingning.music/info.log`。

## 运行（开发）

环境：Windows + Git Bash；Rust（GNU 工具链）+ `orange-music/.toolchain/mingw64`；`ffmpeg`/`ffprobe` 在 PATH；Python 3（测试用）。

```bash
source orange-music/scripts/env.sh
bash orange-music/scripts/make-fixtures.sh          # 生成测试曲库 testdata/music
bash orange-music/scripts/dev-run.sh                # 开发实例：127.0.0.1:58300，admin / test1234，数据在 devdata/
```

手动启动：

```bash
cd orange-music/server && cargo build --release
./target/release/qingning-music.exe \
  --bind "[::]:58300" --data-dir ../devdata --music-dirs ../testdata/music \
  --admin-user admin --admin-password test1234 --scan-on-start
```

## 配置项（命令行参数 / 环境变量）

| 参数 | 环境变量 | 默认 | 说明 |
| --- | --- | --- | --- |
| `--bind` | `QN_BIND` | `[::]:58300` | 监听地址（双栈；Windows 下分别监听 IPv4/IPv6） |
| `--data-dir` | `QN_DATA_DIR` | `./data` | 数据目录：`qingning.db`、`covers/`、`lyrics/`、`cast_cache/`、`server_id`、`net.json`、`xiaomi*.json` |
| `--music-dirs` | `QN_MUSIC_DIRS` | 空 | 音乐目录，逗号分隔（只读访问，不改文件） |
| `--admin-user` | `QN_ADMIN_USER` | `admin` | 首次启动创建的管理员用户名 |
| `--admin-password` | `QN_ADMIN_PASSWORD` | 随机生成 | 首次启动管理员密码（已有用户时不覆盖；飞牛包默认 `qingning1234`） |
| `--scan-on-start` | `QN_SCAN_ON_START` | `false` | 启动后立即扫描一次 |
| `--ffmpeg` / `--ffprobe` | `QN_FFMPEG` / `QN_FFPROBE` | `ffmpeg` / `ffprobe` | 外部工具路径 |
| `--transcode` | `QN_TRANSCODE` | `true` | 是否启用 `/api/v1/transcode` |
| `--public-url` | `QN_PUBLIC_URL` | 空 | 高级覆盖：固定公布的公网地址（优先于自动学习，一般不需要） |
| `--server-name` | `QN_SERVER_NAME` | 主机名 | 默认显示名 |
| `--discover-port` | `QN_DISCOVER_PORT` | `58309` | UDP 局域网发现端口，0 关闭 |
| `--tls-cert` / `--tls-key` | `QN_TLS_CERT` / `QN_TLS_KEY` | 空 | 启动时加载的证书/私钥路径（默认读数据目录 `cert.pem`/`key.pem`） |

## 测试

```bash
# 需要先构建 release：cd server && cargo build --release
python scripts/accounts_test.py        # 自带服务端进程（58312），账号与权限回归
python scripts/network_test.py         # 自带服务端进程，网络发现/自动学习/换域名
python scripts/smoke_test.py --base http://127.0.0.1:58300 --music testdata/music --user admin --password test1234
# 小爱流转（模拟小米云端，位于 .hallmark/castmock/）：mock_xiaomi.mjs + cast_test.py / ui_test.mjs / ui_lock_test.mjs
```

## 许可 / 隔离

- 本项目为独立工程，未决定开源方式；`xiaomi.rs` 协议实现参考 `ziyang89/xiaoai-jukebox`（CC BY-SA 4.0），复用需保留署名并以同协议共享。
- 严禁在本项目完成前修改青柠音乐车机/TV/平板客户端工程与发布物。
