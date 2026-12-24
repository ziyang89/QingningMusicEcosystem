# 青柠音乐生态版 · QingNing Music Ecosystem

[![License: CC BY-SA 4.0](https://img.shields.io/badge/License-CC%20BY--SA%204.0-lightgrey.svg)](https://creativecommons.org/licenses/by-sa/4.0/)
[![Server](https://img.shields.io/badge/server-v0.3.13-2ea043)](../../releases)
[![Platform](https://img.shields.io/badge/platform-fnOS%20%7C%20Web%20%7C%20Android%20%7C%20Windows-3DDC84)](docs/ROADMAP.md)

> **青柠音乐生态版**是「青柠音乐」的独立演进分支：把自建音乐库做成**一个服务端 + 多端客户端**的完整生态。
> 服务端（Rust）负责曲库、歌词/封面补全、转码、账号与小爱音箱流转；Web 端已内置；TV / 平板 / 车机 / 手机 / Windows 客户端按路线图逐步接入。
>
> 与原来的「青柠音乐」（连接飞牛 NAS 的本地播放器客户端，仓库 [`ziyang89/QingningMusic`](https://github.com/ziyang89/QingningMusic)）区分：本仓库是**独立服务端 + 生态版客户端**，不共用版本号与发布包。

- 当前版本：**0.3.13**（版本号在 `server/Cargo.toml` 与 `fnos/qingningmusic/manifest` 两处同步）
- 技术栈：**Rust**（Axum + Tokio + rusqlite/SQLite WAL + Lofty + ffmpeg 子进程 + rustls）+ 原生 JS Web 端（`web/` 编译时嵌入二进制，无构建步骤）
- 飞牛应用包：`com.qingning.music`，产物 `dist/QingNingMusic_<ver>_x86.fpk`
- 文档：[`docs/API.md`](docs/API.md) 接口契约 · [`docs/NETWORK.md`](docs/NETWORK.md) 网络发现与客户端选路规范 · [`docs/ROADMAP.md`](docs/ROADMAP.md) 多端路线图与实施计划 · [`fnos/README.md`](fnos/README.md) 逐版本更新记录

## 路线图一览

| 阶段 | 内容 | 状态 |
| --- | --- | --- |
| M0 | 新仓库上线、Release、CI | 进行中 |
| M1 | 服务端补齐（拼音搜索、客户端版本检查、歌单 / 进度同步 / 推荐 / 自助改密 / 媒体短效令牌均已完成） | 已完成 |
| M2 | 现成 TV / 平板 / 车机三端接入青柠服务端（共享 Kotlin 模块 `qn-client` + 扫码 UI 模块 `qn-qr-ui`，单后端） | 已完成（`qn-client` + `qn-qr-ui` + TV 1.8.4 + 平板 1.0.12 + 车机 0.9.33 + TV 兼容版 1.7.4；均含小爱流转 + 服务端统一扫码登录；平板含修改密码） |
| M3 | **Rust 核心 `qn-core` + Kotlin Compose 界面**重做三端 | 待开始 |
| M4 | Android 手机端 | 1.1.8（`clients/android/phone-app`：歌单 / 自助改密 / 扫一扫授权大屏登录（「我的」右上角扫码图标，确认弹层倒计时；手机端本身直接手输地址 + 账号密码登录）；「我的 → 关于 → 应用更新」检查/下载/安装；「继续聆听」与跨端进度同步已整体下线） |
| M5 | Windows 桌面端（Rust 核心 + Tauri 2 / Web 端同款 UI） | 0.1.1（`clients/windows/`；Rust 核心 + Tauri 2，无边框窗口 + 左侧导航 + 底部播放条 + 全屏播放页/桌面歌词/托盘/任务栏控制/精简模式/小爱流转/自动更新/开机自启/全局媒体键/多选与队列拖拽；MSI 中文安装界面与中文应用名） |
| M6 | 跨端同步与 1.0 发布 | 待开始 |

详细任务拆解、验收标准与风险见 [`docs/ROADMAP.md`](docs/ROADMAP.md)。

## 目录

```
├─ server/                 Rust 服务端（单二进制 qingning-music）
│  └─ src/                 main / config / db / models / auth / library / cover / online / tidy
│                          api / social / qrlogin / error / state / network / netbind / tls / xiaomi / pinyin
├─ clients/windows/        Windows 桌面端（Rust 核心 + Tauri 2 / WebView2，界面沿用 web/ 设计）
├─ clients/android/        共享客户端：qn-client（Kotlin/JVM 后端与选路）、qn-qr-ui（共享扫码 UI）
│                          + 手机端 phone-app + TV / 平板 / 车机（tv-app / pad-app / car-app）+ 老电视兼容版 tv-app-legacy
├─ web/                    Web 端（index.html / style.css / app.js / qrcode.js（登录二维码，MIT） + fonts/ 自托管字体）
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
├─ docs/                   API.md / NETWORK.md / ROADMAP.md
└─ LICENSE                 CC BY-SA 4.0（官方全文）
```

## 功能概览

- **曲库**：扫描入库（Lofty 标签 + ffprobe 兜底）、标签整理（`tidy.rs`）、内嵌/目录封面、按内容去重封面与懒生成缩略图、稳定 ID（改名/搬家保留收藏与历史）、缺失对账、运行中增删音乐目录并自动重扫。
- **播放与浏览**：Web 端三栏布局（导航 + 主舞台 + 右栏正在播放）、Bento 首页、全部歌曲/专辑/艺术家/收藏/最近播放/搜索、全屏播放页（黑胶 + 滚动歌词 + 队列/信息抽屉）、列表/单曲/随机模式、`Ctrl K` 搜索、媒体快捷键。
- **流媒体与转码**：`/api/v1/stream/{id}` 支持 Range；`/api/v1/transcode/{id}` ffmpeg 管道转码（mp3/flac/aac/opus），全局并发上限 2 个 ffmpeg。
- **歌词 / 封面 / 头像在线补全**：QQ 音乐 + 网易云公开接口，按需 + 后台批量，带匹配打分与缓存（`online_meta` 记录已确认缺失，不重复请求）；可在设置里关闭。
- **多账号**：最高权限管理员（最早创建账号）> 管理员 > 普通用户；收藏与播放历史按账号隔离；昵称/头像自定义；登录失败限流；会话 180 天过期 + 每账号最多 20 个。
- **扫码登录**（`qrlogin.rs`，0.3.12 / 0.3.13）：未登录端（网页 / TV / 平板 / 车机 / Windows）出一次性登录二维码，已登录的手机端「我的 → 扫一扫」确认授权；确认后交付宽限 30 秒、10 秒内幂等重试、未取走会话过期或撤销时自动清理；`DELETE /api/v1/auth/qr/{code}` 可主动作废旧码。
- **小爱音箱流转**（`xiaomi.rs`）：小米账号密码登录（图形验证码/二次验证）与米家扫码登录、passToken 续期、Mina UBus 推流/暂停/继续/停止/音量；流转时本机静音但状态同步，播完自动续播；多用户占用锁（管理员可强制结束）；不同型号静音下限与暂停/恢复容错；ALAC/APE/WAV 自动转 FLAC、其余转 MP3 缓存。
- **HTTPS**：58300 同端口自动识别 HTTP/HTTPS；管理员在设置页上传 PEM 证书与私钥热生效，重启自动加载；证书保存在数据目录。
- **网络发现**：`serverId`、`/api/v1/ping`、`/api/v1/network`（LAN + 公网端点）、UDP 58309 `QN_DISCOVER_V1` 发现、`/api/*` CORS；公网地址由已登录请求的 `Host` 自动学习（换域名即更新、旧地址留档）；设置页不展示网络卡片，全程自动。
- **飞牛应用包**：x86_64 musl 静态二进制；桌面入口 `type: url` 打开 58300 端口；数据目录 data-share `qingningmusic`；默认账号 `admin / qingning1234`；启动日志 `/vol1/@appdata/com.qingning.music/info.log`。

## 运行（开发）

环境：Windows + Git Bash；Rust（GNU 工具链）+ 便携 mingw gcc；`ffmpeg`/`ffprobe` 在 PATH；Python 3（测试用）。

```bash
source scripts/env.sh
bash scripts/make-fixtures.sh          # 生成测试曲库 testdata/music
bash scripts/dev-run.sh                # 开发实例：127.0.0.1:58300，admin / test1234，数据在 devdata/
```

手动启动：

```bash
cd server && cargo build --release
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
```

## 许可

- 源代码以 **CC BY-SA 4.0**（知识共享 署名-相同方式共享 4.0 国际，允许商用）发布，详见 [LICENSE](LICENSE)。
- 使用、修改、分发本项目代码须保留原作者署名「青柠音乐生态版 / ziyang89」，并注明「基于青柠音乐生态版（作者 ziyang89）修改」，衍生作品须以相同协议发布。
- `server/src/xiaomi.rs` 的小爱音箱协议实现参考 [`ziyang89/xiaoai-jukebox`](https://github.com/ziyang89/xiaoai-jukebox)（CC BY-SA 4.0），保留其署名并以同协议共享。
- 本项目为个人开源项目，与 QQ 音乐、网易云音乐、小米、飞牛等任何公司或产品无关联；相关商标归各自权利人所有。
