# 青柠音乐生态版 · QingNing Music Ecosystem

[![License: CC BY-SA 4.0](https://img.shields.io/badge/License-CC%20BY--SA%204.0-lightgrey.svg)](https://creativecommons.org/licenses/by-sa/4.0/)
[![Server](https://img.shields.io/badge/server-v1.0.2-2ea043)](../../releases/latest)
[![Windows](https://img.shields.io/badge/Windows-1.0.0-0078D6)](../../releases/latest)
[![Android](https://img.shields.io/badge/Android-2.0.1-3DDC84)](../../releases/latest)
[![fnOS](https://img.shields.io/badge/fnOS-fpk-00A6ED)](../../releases/latest)

> **青柠音乐生态版**是「青柠音乐」的独立演进分支：把自建音乐库做成**一个服务端 + 多端客户端**的完整生态。
> 服务端（Rust）负责曲库扫描与管理、歌词/封面/头像在线补全、转码、多账号权限、扫码登录与小爱音箱流转；Web 端内置于服务端；
> 另有 **Windows 桌面端**（Rust + Tauri 2）、**Android 手机端 / 平板端 / TV 端 / 车机端 / 老电视兼容版**（Kotlin + Compose，共享 `qn-client` 与 `qn-qr-ui`）。
>
> 与原来的「青柠音乐」（连接飞牛 NAS 的本地播放器客户端，仓库 [`ziyang89/QingningMusic`](https://github.com/ziyang89/QingningMusic)）区分：本仓库是**独立服务端 + 生态版客户端**，不共用版本号与发布包。

**最新下载：** [Releases 最新版本（全端合集）](../../releases/latest) · [Windows 安装包](../../releases/latest/download/QingNingMusic-Windows-1.0.0-x64.msi) · [飞牛服务端 fpk](../../releases/latest/download/QingNingMusic_1.0.2_x86.fpk) · [手机端 APK](../../releases/latest/download/QingNingMusic-Phone-2.0.1-release.apk)

---

## 界面截图（Windows 桌面端 1.0.0）

![首页](docs/screenshots/home.jpg)

*首页：左侧导航 + 为你推荐 / 漫游播放 / 全部歌曲 / 继续聆听 / 我的歌单 / 艺术家 六卡布局，底部常驻播放条*

| 全屏播放页 | 桌面歌词 |
| --- | --- |
| ![播放页](docs/screenshots/player.jpg) | ![桌面歌词](docs/screenshots/lyrics.jpg) |
| 黑胶 + 唱臂 + 滚动歌词，收藏 / 一键流转小爱音箱 / 歌曲信息 | 透明置顶歌词条，鼠标移入显示控制条（配色、上下首、播放暂停、快退快进、锁定穿透、设置、关闭） |

| 歌曲多选 | 设置（应用更新 / 开机自启） |
| --- | --- |
| ![多选](docs/screenshots/multisel.jpg) | ![设置](docs/screenshots/settings.jpg) |
| 行勾选 + 表头全选，支持播放所选 / 批量添加到歌单 / 取消选择；队列支持拖动排序 | 检查更新并自动下载安装、开机自动启动开关、账号与关于 |

![精简模式](docs/screenshots/mini.jpg)

*精简模式：窗口缩为 320×64 迷你播放条，置顶显示在屏幕右下角（封面 / 歌名歌手 / 上一首 / 播放暂停 / 下一首 / 还原）*

---

## 界面截图（Android 各端）

| 手机端 · 首页 | 手机端 · 播放页 | 手机端 · 歌词页 | 手机端 · 我的 |
| --- | --- | --- | --- |
| ![手机首页](docs/screenshots/phone-home.jpg) | ![手机播放页](docs/screenshots/phone-player.jpg) | ![手机歌词](docs/screenshots/phone-lyrics.jpg) | ![手机我的](docs/screenshots/phone-mine.jpg) |

*手机端（2.0.1）：三 tab 布局 + 每日推荐轮播卡与最近添加；黑胶唱片机播放页（歌词 / 音质 / 定时关闭）；全屏滚动歌词页；我的页（账号、曲库、播放与缓存、应用更新、扫一扫）*

| 平板端 · 首页（双栏） | 平板端 · 播放页 | 平板端 · 设置 |
| --- | --- | --- |
| ![平板首页](docs/screenshots/pad-home.jpg) | ![平板播放页](docs/screenshots/pad-player.jpg) | ![平板设置](docs/screenshots/pad-settings.jpg) |

*平板端（2.0.1）：横屏双栏，左侧常驻正在播放与歌词，右侧推荐 / 音乐库；全屏播放页（歌词 + 专辑封面 + 控制）；设置页（账号、播放与缓存、连接、更新）*

| 电视端 · 首页 | 电视端 · 播放页（歌词） |
| --- | --- |
| ![电视首页](docs/screenshots/tv-home.jpg) | ![电视播放页](docs/screenshots/tv-player.jpg) |

*电视端（2.0.1）：遥控器焦点导航，左侧常驻封面与播放控制 + 正在播放卡；播放页即歌词页（大屏歌词 + 专辑封面 + 进度与播放控制）*

| 车机端 · 首页 | 车机端 · 播放页 | 车机端 · 驾驶模式 |
| --- | --- | --- |
| ![车机首页](docs/screenshots/car-home.jpg) | ![车机播放页](docs/screenshots/car-player.jpg) | ![驾驶模式](docs/screenshots/car-driving.jpg) |

*车机端（2.0.1）：横屏双栏首页（左栏正在播放 + 歌词，右侧推荐 / 最近添加）；全屏播放页；驾驶模式（黑胶盘 + 大字歌词 + 音量滑杆 + 上一首 / 播放暂停 / 下一首）*

---

## 界面截图（首次安装引导 · 服务端 1.0.2）

| 第 1 步 · 设置管理员账号 | 第 2 步 · 绑定小爱音箱（可跳过） |
| --- | --- |
| ![引导第1步](docs/screenshots/setup-step1.jpg) | ![引导第2步](docs/screenshots/setup-step2.jpg) |

*首次安装后打开网页（`http://<NAS地址>:58300`）进入两步引导：① 设置管理员账号与密码（不再内置默认密码，创建后自动登录）② 绑定小爱音箱（可选，可点「跳过，稍后设置」）。升级的老安装已有账号不会出现引导。*

---

## 宣传图（飞牛应用中心「应用介绍」，8 张 1920×1080）

| 01 · 装进自己的 NAS | 02 · 无损直放，弱网也流畅 |
| --- | --- |
| ![promo-01](docs/store/promo-01.jpg) | ![promo-02](docs/store/promo-02.jpg) |

| 03 · 每首歌都有歌词和封面 | 04 · 一块曲库，六端同听 |
| --- | --- |
| ![promo-03](docs/store/promo-03.jpg) | ![promo-04](docs/store/promo-04.jpg) |

| 05 · 扫码即登，不用记密码 | 06 · 一键流转小爱音箱 |
| --- | --- |
| ![promo-05](docs/store/promo-05.jpg) | ![promo-06](docs/store/promo-06.jpg) |

| 07 · Windows 桌面端，体验一样完整 | 08 · 数据都在自己 NAS |
| --- | --- |
| ![promo-07](docs/store/promo-07.jpg) | ![promo-08](docs/store/promo-08.jpg) |

*飞牛应用中心「青柠音乐」详情页「应用介绍」用图：深色主题 + 大标题卖点 + 真实界面截图；完整文案与说明见 [`docs/store/README.md`](docs/store/README.md)，打包下载 `QingNingMusic-promo-1920x1080.zip`。*

---

## 功能特性

### Windows 桌面端（`clients/windows/`，Rust 核心 + Tauri 2 / WebView2）

- **连接与登录**：服务器地址手动输入 / 局域网自动发现；账号密码登录；手机扫码登录（一次性二维码，手机端「我的 → 扫一扫」确认授权）；会话持久化，下次启动自动登录。
- **布局**：无边框窗口（自绘最小化 / 最大化 / 关闭，顶栏、左栏 logo 与播放页顶栏可拖动、双击最大化/还原）；左侧全高导航；主内容区 + 底部播放条（左：封面 / 歌名歌手同行 / 收藏 / 流转小爱音箱；中：三态循环 / 上一首 / 播放暂停 / 下一首 / 音量 + 进度条与时间；右：音质徽标 / 桌面歌词 / 播放列表）；全屏黑胶播放页。
- **曲库与浏览**：首页六卡（为你推荐：多封面扇形 + 前 3 首预览 / 漫游播放 / 全部歌曲 / 继续聆听 / 我的歌单 / 艺术家）；全部歌曲 / 专辑 / 艺术家 / 歌单 / 收藏 / 最近播放；本地即时搜索（大库分页 200 / 120）；歌曲多选（播放所选、批量加入歌单）；队列抽屉拖动排序。
- **播放**：`rodio` + `symphonia`（FLAC / MP3 / AAC / M4A / OGG / WAV 直放，AAC / ALAC / APE 等由服务端转码，失败自动降级）；三态播放模式（列表循环 / 单曲循环 / 随机）；进度拖动（统一重开缓存 + 解码快进，兼容 FLAC 等格式）；高 DPI 适配；播放相关命令全部异步，切歌不卡界面。
- **歌词**：服务端歌词优先，无歌词时回退公共接口（lrclib.net）并缓存；播放页滚动歌词；**桌面歌词**独立透明置顶浮窗（默认深色歌词条，悬停控制条含配色切换、上一首/下一首、播放暂停、快退/快进 5 秒、锁定鼠标穿透、设置、关闭；4 套配色 + 三档字号，设置色块带文字色预览）。
- **小爱音箱流转**：底栏弹层管理设备（读取绑定状态、切换音箱、推送当前曲目、停止流转）；播放页一键流转开关；流转后本机静音、播放器 UI 跟随音箱（曲目 / 进度 / 歌词 / 播放状态 / 音量），播放暂停、音量与静音、上一首/下一首（超过 3 秒重放当前曲）、点歌/播放全部/漫游/队列点选全部发给音箱；自然播完自动续播；停止流转后本机按音箱进度接回；重启应用自动接管；流转中切换音箱先停旧再推新。
- **桌面集成**：关闭按钮 / Alt+F4 隐藏到右下角托盘继续播放；托盘菜单（显示主界面 / 播放暂停 / 上一首 / 下一首 / 桌面歌词 / 退出青柠音乐）；任务栏悬停缩略图显示当前歌曲封面（未播放时显示高清 logo）+ 上一首 / 播放暂停 / 下一首按钮；**精简模式**迷你播放条；**全局媒体键**（播放暂停 / 上一首 / 下一首 / 停止）与系统媒体面板信息（SMTC）；**单实例**（重复启动唤起已有窗口）；**开机自动启动**（启动后隐藏到托盘）；设置页**自动更新**（服务端优先 + GitHub Release `versions.json` 兜底 → 下载进度 → SHA-256 校验 → MSI 被动安装并自动拉起新版本）。

### Android 各端（`clients/android/`，Kotlin + Compose，共享 `qn-client` / `qn-qr-ui`）

- **手机端 `phone-app` 2.0.1**：竖屏三 tab + 右上搜索；首页横滑推荐卡；黑胶 + 唱臂播放页（收藏左侧「定时关闭」图标：播完当前歌曲 / 15 / 30 / 60 分钟，到点自动暂停）；歌单 / 收藏 / 流转弹层 / 修改密码 / 扫一扫授权大屏登录（「我的」右上角扫码图标，确认弹层带倒计时）；「我的 → 关于 → 应用更新」检查并下载安装新版本。
- **平板端 `pad-app` 2.0.1**：横屏双栏布局（左侧常驻正在播放与歌词区），歌单、小爱流转、扫码登录、修改密码、应用内更新；播放页顶栏收藏图标左侧「定时关闭」（播完当前歌曲 / 15 / 30 / 60 分钟）。
- **TV 端 `tv-app` 2.0.1**：遥控器焦点导航、大屏播放页、小爱流转、服务端统一扫码登录（出码 → 手机确认 → 自动登录）、应用内更新。
- **车机端 `car-app` 2.0.1**：方向盘媒体键、驾驶模式、通知栏元数据、progressive 转码、小爱流转、扫码登录、应用内更新。
- **TV 兼容版 `tv-app-legacy` 2.0.1**：独立包名 `com.qingning.tvmusic.legacy`，面向 Android 5/6 老电视。
- **音效功能已移除（2.0.1）**：手机 / 平板 / 车机三端不再提供 DSP 音效（删除音效胶囊、音效面板与相关代码）。
- **统一更新检查（2.0.0 起）**：五端均「先问已连接服务端 `/api/v1/client/version`（拿到版本与附件名）→ 失败再并发竞速 GitHub 直连与 gh-proxy 镜像读取 `versions.json`」，下载走 GitHub / 镜像并用系统安装器校验签名。

### 服务端（`server/`，Rust 单二进制 + 内置 Web 端）

- **曲库**：扫描入库（Lofty 标签 + ffprobe 兜底）、标签整理、内嵌/目录封面与缩略图、稳定 ID（改名/搬家保留收藏与历史）、缺失对账、运行中增删音乐目录并自动重扫。
- **浏览与播放**：全部歌曲 / 专辑 / 艺术家 / 歌单 / 收藏 / 最近播放 / 搜索（拼音与首字母）；`/api/v1/stream/{id}` 支持 Range；`/api/v1/transcode/{id}` ffmpeg 转码（mp3 / flac / aac / opus，并发上限 2）。
- **在线补全**：歌词 / 封面 / 头像通过公开接口按需 + 后台批量补全，带匹配打分与缓存（`online_meta` 记录已确认缺失，不重复请求），可在设置中关闭。
- **账号与安全**：最高权限管理员 > 管理员 > 普通用户；收藏 / 历史 / 歌单按账号隔离；自助改密；登录限流；会话 180 天过期；媒体短效令牌。
- **扫码登录**：未登录端（网页 / TV / 平板 / 车机 / Windows）出一次性登录二维码，已登录手机端扫码确认授权；确认交付宽限 30 秒、10 秒内幂等重试、过期自动清理、可主动作废。
- **小爱音箱流转**：小米账号密码 / 米家扫码登录、passToken 续期、推流 / 暂停 / 继续 / 停止 / 音量、多用户占用锁（管理员可强制结束）、不同型号音量下限与暂停容错。
- **网络与 HTTPS**：58300 同端口自动识别 HTTP/HTTPS（设置页上传证书热生效）；UDP 58309 局域网发现；`/api/v1/network` 返回 LAN + 公网端点；公网地址由已登录请求自动学习；`/api/*` CORS。
- **内置 Web 端**：三栏布局、首页、全部歌曲 / 专辑 / 艺术家 / 歌单 / 收藏 / 最近播放 / 搜索、全屏播放页（歌词 / 队列 / 信息）、流转弹层、设置页（账号 / 播放 / 曲库 / 补全 / 小爱 / HTTPS / **客户端下载**：6 个客户端磁贴 + 飞牛服务端 fpk + 备用下载（百度网盘）+ 全部版本链接，数据来自 `GET /api/v1/client/downloads`，始终指向最新 Release；**关于** 含项目介绍链接 `ziyang89.github.io/QingningMusicEcosystem`）。

---

## 下载与安装

所有安装包统一发布在 [Releases](../../releases/latest)（Latest 为全端合集，附件名以 `QingNingMusic-` 开头）：

| 端 | 当前版本 | 附件 | 说明 |
| --- | --- | --- | --- |
| Windows 桌面端 | **1.0.0** | `QingNingMusic-Windows-1.0.0-x64.msi` | Windows 10/11 x64，需 WebView2 运行时（Win11 自带）；4.92 MiB |
| 飞牛 NAS 服务端 | **1.0.2** | `QingNingMusic_1.0.2_x86.fpk` | fnOS 应用包（应用中心显示名「青柠音乐」，卸载可选保留 / 删除数据），安装后浏览器访问 `http://NAS地址:58300`；6.9 MiB |
| Android 手机端 | **2.0.1** | `QingNingMusic-Phone-2.0.1-release.apk` | Android 8+；16.8 MiB |
| Android 平板端 | **2.0.1** | `QingNingMusic-HD-2.0.1-release.apk` | 横屏平板 / 模拟器；15.3 MiB |
| Android TV 端 | **2.0.1** | `QingNingMusic-TV-2.0.1-release.apk` | Android TV / 电视盒子；15.7 MiB |
| Android TV 兼容版 | **2.0.1** | `QingNingMusic-TV-2.0.1-legacy-release.apk` | Android 5/6 老电视；15.5 MiB |
| Android 车机端 | **2.0.1** | `QingNingMusic-Car-2.0.1-release.apk` | 车载 Android；15.3 MiB |
| 版本清单 | — | `versions.json` | 客户端应用内更新检查数据源（各通道 `versionCode / versionName / asset / size`，windows 另有 `sha256`，含 `server` 条目） |
| 宣传图 | — | `QingNingMusic-promo-1920x1080.zip` | 飞牛应用中心「应用介绍」用 8 张 1920×1080 宣传图（同 [`docs/store/`](docs/store/README.md)） |

### Windows 安装步骤

1. 从 [Releases](../../releases/latest) 下载 `QingNingMusic-Windows-1.0.0-x64.msi`（4.92 MiB，SHA-256 见 Release 说明）。
2. 双击运行 MSI，按**中文安装向导**选择安装目录并完成安装（应用名称、开始菜单与桌面快捷方式均为「青柠音乐」；安装目录默认为 `C:/Program Files\青柠音乐`，可执行文件为 `QingNingMusic.exe`）。
3. 首次启动：输入服务端地址（如 `http://192.168.5.6:58300`，同一局域网可点「扫描局域网」自动发现），使用账号密码登录，或点「手机扫码」用已登录的手机端扫码确认。
4. 安装完成后，可在「设置 → 应用更新」检查新版本并一键下载安装；在「设置 → 启动与桌面」开启开机自动启动。
5. 点击右上角关闭或按 Alt+F4 会隐藏到右下角托盘继续播放；真正退出请右键托盘图标 →「退出青柠音乐」。

> 安装包为中文界面；非中文系统如需英文界面安装包可自行从源码构建（见「快速开始」）。

### 飞牛 NAS 服务端安装步骤

1. 在飞牛 fnOS 应用中心选择「手动安装」，上传 `QingNingMusic_1.0.2_x86.fpk` 并安装（应用中心显示名「青柠音乐」）。
2. 安装完成后打开应用入口（或直接访问 `http://<NAS地址>:58300`）。
3. 首次打开会进入**首次使用引导**：① 设置管理员账号与密码（首次安装不再内置默认密码，这个账号用于登录网页与各端客户端）；② 绑定小爱音箱（可选，可点「跳过，稍后设置」，之后在「设置 → 小爱音箱」里随时配置）。升级的老安装已有账号，不会出现引导。
4. 在 Web 端「设置 → 曲库」添加音乐目录并扫描；如需外网访问可上传 HTTPS 证书；小爱音箱在「设置 → 小爱音箱」绑定小米账号并选择设备。
5. 启动日志：`/vol1/@appdata/com.qingning.music/info.log`；数据目录：`qingningmusic`。
6. 卸载时会出现提醒向导：可选择「保留数据（推荐）」（重装后账号 / 收藏 / 歌单 / 曲库索引继续用）或「删除全部数据」（清空数据共享目录与运行文件；授权音乐目录里的原始歌曲始终不受影响）。

### Android 各端安装步骤

1. 下载对应 APK（手机 / 平板 / TV / TV 兼容版 / 车机），在系统设置中允许「安装未知来源应用」后安装。
2. 打开应用：可手动输入服务端地址（如 `http://192.168.5.6:58300`）或使用「扫描局域网服务器」自动发现；输入账号密码登录。
3. 已登录的手机端可在「我的」右上角「扫一扫」扫描网页 / TV / 平板 / 车机 / Windows 端登录页的二维码，确认后完成授权登录。
4. 应用内「我的 → 关于 → 应用更新」可检查并下载安装新版本（读取 Release 的 `versions.json`）。

---

## 快速开始（开发运行）

环境：Windows / Linux + Rust（stable）+ Node.js（仅 Windows 打包需要）+ `ffmpeg` / `ffprobe` + Python 3（测试）。

```bash
# 1) 服务端（Rust）
cd server
cargo build --release
./target/release/qingning-music.exe \
  --bind "[::]:58300" --data-dir ../devdata --music-dirs ../testdata/music \
  --admin-user admin --admin-password test1234 --scan-on-start

# 或使用脚本（Windows + Git Bash）
source scripts/env.sh
bash scripts/make-fixtures.sh
bash scripts/dev-run.sh
```

```bash
# 2) Windows 桌面端（Rust + Tauri 2）
cd clients/windows
cargo build --manifest-path src-tauri/Cargo.toml        # 调试运行
./target/debug/QingNingMusic.exe

# 打包 MSI（需要 Node.js 与 @tauri-apps/cli）
npx @tauri-apps/cli build --bundles msi
# 产物：target/release/QingNingMusic.exe
#       target/release/bundle/msi/青柠音乐_<version>_x64_zh-CN.msi
```

```bash
# 3) Android（Kotlin + Compose）
export JAVA_HOME=$PWD/.toolchain/jdk-17.0.21.1+2 ANDROID_HOME=/c/Users/ziyan/AppData/Local/Android/Sdk
.toolchain/gradle-8.11.1/bin/gradle.bat -p orange-music/clients/android/phone-app assembleRelease --offline --console=plain
```

---

## 开发进度

| 阶段 | 目标 | 主要交付 | 验收标准 | 预估 | 当前状态 |
| --- | --- | --- | --- | --- | --- |
| **M0 发布基线** | 新仓库上线、可复现构建 | GitHub 仓库、LICENSE/NOTICE、CI、Release | 克隆后按 README 可编译/测试通过；Release 附件可下载安装 | 0.5 天 | ✅ 已完成 |
| **M1 服务端补齐** | 补齐客户端需要的接口 | 拼音/首字母搜索、客户端版本检查、歌单、推荐、自助改密、媒体令牌、限流加固 | 新接口有测试与文档；旧测试全过 | 3–5 天 | ✅ 已完成（1.0.2） |
| **M2 现成三端改造** | 现有 TV/平板/车机连上服务端，功能对齐 | 共享 Kotlin 模块 `qn-client`、共享扫码 UI `qn-qr-ui`、单后端、统一扫码登录 | 三端验收清单全过 | 8–12 天 | ✅ 已完成（TV / 平板 / 车机 / 兼容版均 2.0.1） |
| **M3 Android 共享层收口** | 原「Rust 核心 + Kotlin 界面重做」已取消（2026-12-25 决定） | 五端保留 Kotlin + Compose：`qn-client` 继续作为逻辑共享层、`qn-qr-ui` 共享扫码 UI；按需抽 Kotlin `ui-core` 组件与跨语言一致性测试（不设排期） | 五端现网可用即达标 | 按需 | ⏹ 已取消重做（改为按需轻量共享） |
| **M4 手机端** | 新增 Android 手机客户端 | `phone-app`（竖屏 Compose，复用 `qn-client` + `qn-qr-ui`） | 连接/播放/歌词/收藏/流转/扫码/后台播放验收通过 | 5–8 天 | ✅ 已完成（2.0.1） |
| **M5 Windows 端** | 新增 Windows 桌面客户端 | MSI 正式安装包（Rust 核心 + Tauri 2 / WebView2） | 连接、播放、歌词、歌单、扫码登录、托盘/媒体键、流转、自动更新 | 8–12 天 | ✅ 已完成（1.0.0 已发布） |
| **M6 收尾 1.0** | 跨端一致性与发布 | 统一更新检查（服务端 `client/version` GitHub 兜底 + 各端服务端优先）、Web 设置页「客户端下载」卡片、跨端一致性审计、用户手册与开发文档、1.0.0 发布矩阵与回滚预案 | 各端版本矩阵发布完成，回滚预案可用 | 3–5 天 | ✅ 已完成（1.0.0 已发布） |
| **M7 持续迭代** | 1.0 之后按需迭代 | 1.0.1：飞牛卸载提醒 + 备用下载/项目介绍链接、手机/平板定时关闭、移除音效、代码冗余清理、宣传站修订；1.0.2：首次安装引导（设置管理员账号密码 + 可选绑定小爱音箱/可跳过，不再内置默认密码）；后续 bug 修复与体验优化、可选 Windows 英文版 MSI、Kotlin `ui-core` 渐进抽取等 | 按需 | 无固定排期 | ⏳ 进行中（1.0.1 已发布） |

> 合计约 **28–43 人日**（M3 取消后；单人节奏约 1.5–2 个月；M1 与 M2 可并行）。**M0–M6 全部完成，1.0.0 已发布**；后续为 M7 持续迭代。
> 更细的任务拆解、验收标准与风险见 [`docs/ROADMAP.md`](docs/ROADMAP.md)。

**后续安排**：**1.0.2 已发布**（服务端 1.0.2 / Windows 1.0.0 / Android 五端 2.0.1），M0–M6 全部完成；当前处于 **M7 持续迭代**（按反馈修 bug 与体验优化、可选的 Windows 英文版 MSI、Kotlin `ui-core` 渐进抽取、多服务端切换界面等）。原 M3「Rust `qn-core` 核心重做」已取消：五端保留 Kotlin + Compose，仅当新增非 Android 平台或跨端逻辑漂移明显时再评估。

---

## 版本与更新机制

- 服务端：`GET /api/v1/client/version?platform=windows|phone|pad|car|tv&channel=release`（优先读服务端数据目录 `clients.json`，改完即时生效；文件缺失或没有对应平台时自动从 GitHub Release `versions.json` 推导条目 —— 见 [`docs/API.md`](docs/API.md)，可用 `QN_VERSIONS_FALLBACK=off` 关闭兜底）。响应含 `version / versionCode / url / asset / notes / mandatory / sha256 / source`。
- 客户端更新（服务端优先，GitHub 兜底）：Windows 端先问服务端（拿到版本、下载地址与 SHA-256 校验），服务端不可用再读 GitHub `versions.json`；Android 五端（手机 / 平板 / TV / TV 兼容版 / 车机）先问当前已连接服务端的 `/api/v1/client/version`，失败再并发竞速 GitHub 直连与 gh-proxy 镜像读取 [`versions.json`](../../releases/latest/download/versions.json)（`versionCode` / `versionName` / `asset` / `sha256`），下载仍走 GitHub / 镜像并用系统安装器校验签名。
- Release 附件命名：`QingNingMusic-Windows-<ver>-x64.msi`、`QingNingMusic-Phone-<ver>-release.apk`、`QingNingMusic-TV-<ver>-release.apk`、`QingNingMusic-TV-<ver>-legacy-release.apk`、`QingNingMusic-HD-<ver>-release.apk`、`QingNingMusic-Car-<ver>-release.apk`、`QingNingMusic_<ver>_x86.fpk`、`versions.json`。
- Windows 端自动更新流程：检查版本（服务端 → GitHub）→ 流式下载并显示进度 → SHA-256 校验 → `msiexec /passive` 安装 → 当前进程退出，安装完成后自动启动新版本。

---

## 配置项（服务端命令行参数 / 环境变量）

| 参数 | 环境变量 | 默认 | 说明 |
| --- | --- | --- | --- |
| `--bind` | `QN_BIND` | `[::]:58300` | 监听地址（双栈；Windows 下分别监听 IPv4/IPv6） |
| `--data-dir` | `QN_DATA_DIR` | `./data` | 数据目录：`qingning.db`、`covers/`、`lyrics/`、`cast_cache/`、`server_id`、`net.json`、`xiaomi*.json` |
| `--music-dirs` | `QN_MUSIC_DIRS` | 空 | 音乐目录，逗号分隔（只读访问，不改文件） |
| `--admin-user` | `QN_ADMIN_USER` | `admin` | 首次启动创建的管理员用户名 |
| `--admin-password` | `QN_ADMIN_PASSWORD` | 不设置 | 首次启动管理员密码（已有用户时不覆盖）。不设置时**不自动建号**，首次打开 Web 端按引导设置管理员账号密码（飞牛包 1.0.2 起不再内置默认密码）；显式提供则直接建号并跳过引导 |
| `--scan-on-start` | `QN_SCAN_ON_START` | `false` | 启动后立即扫描一次 |
| `--ffmpeg` / `--ffprobe` | `QN_FFMPEG` / `QN_FFPROBE` | `ffmpeg` / `ffprobe` | 外部工具路径 |
| `--transcode` | `QN_TRANSCODE` | `true` | 是否启用 `/api/v1/transcode` |
| `--public-url` | `QN_PUBLIC_URL` | 空 | 固定公布的公网地址（优先于自动学习，一般不需要） |
| `--server-name` | `QN_SERVER_NAME` | 主机名 | 默认显示名 |
| `--discover-port` | `QN_DISCOVER_PORT` | `58309` | UDP 局域网发现端口，0 关闭 |
| `--tls-cert` / `--tls-key` | `QN_TLS_CERT` / `QN_TLS_KEY` | 空 | 启动时加载的证书/私钥路径（默认读数据目录 `cert.pem`/`key.pem`） |
| — | `QN_BACKUP_URL` | 百度网盘分享链接 | Web 端「客户端下载」卡片的「备用下载」链接（空串则不显示） |
| — | `QN_VERSIONS_FALLBACK` / `QN_VERSIONS_URLS` | 开 / 内置源 | 版本检查 GitHub `versions.json` 兜底开关与源地址（逗号分隔） |

---

## 目录结构

```
├─ server/                 Rust 服务端（单二进制 qingning-music）
│  └─ src/                 main / config / db / models / auth / library / cover / online / tidy
│                          api / social / qrlogin / error / state / network / netbind / tls / xiaomi / pinyin
├─ clients/windows/        Windows 桌面端（Rust 核心 + Tauri 2 / WebView2）
│  ├─ src-tauri/           Rust 核心：api / core / player / audio / lyrics / models / session / taskbar / media / syswin
│  ├─ web/                 前端：index.html / style.css / app.js / lyrics.html / lyrics.css / lyrics.js
│  └─ src-tauri/wix/       WiX 本地化文件（zh-CN / en-US）
├─ clients/android/        共享客户端：qn-client（Kotlin/JVM 后端与选路）、qn-qr-ui（共享扫码 UI）
│                          + 手机端 phone-app + TV / 平板 / 车机（tv-app / pad-app / car-app）+ 老电视兼容版 tv-app-legacy
├─ web/                    Web 端（index.html / style.css / app.js / qrcode.js（登录二维码，MIT） + fonts/ 自托管字体）
├─ scripts/                开发与回归脚本（dev-run / build-fnos / smoke_test / accounts_test / network_test 等）
├─ fnos/                   飞牛 fnOS 应用包工程（qingningmusic/ + README.md 部署与更新记录）
├─ docs/                   API.md / NETWORK.md / USER_GUIDE.md / DEVELOPMENT.md / CHANGELOG.md / RELEASE_CHECKLIST.md / ROADMAP.md / screenshots/ / store/（应用中心文案与 8 张宣传图）
├─ promo/                  产品介绍页（GitHub Pages：https://ziyang89.github.io/QingningMusicEcosystem/）
└─ LICENSE                 CC BY-SA 4.0（官方全文）
```

---

## 测试

```bash
# 服务端（Rust 单测 + Python 回归，CI 自动执行）
cd server && cargo test --locked
python scripts/network_test.py --bin server/target/release/qingning-music
python scripts/accounts_test.py --bin server/target/release/qingning-music
python scripts/social_test.py --bin server/target/release/qingning-music
python scripts/qrlogin_test.py --bin server/target/release/qingning-music

# Windows 客户端（CI 自动执行）
cd clients/windows/src-tauri && cargo test --locked
```

GitHub Actions（`.github/workflows/ci.yml`）：服务端测试与回归、`qn-client` JVM 单测、Windows 客户端测试、飞牛 fpk 构建（tag / 手动触发）。

---

## 文档

- [`docs/USER_GUIDE.md`](docs/USER_GUIDE.md)：用户手册（安装、连接、更新、功能对照、常见问题）
- [`docs/API.md`](docs/API.md)：接口契约（含错误码与 `client/version` 兜底说明）
- [`docs/NETWORK.md`](docs/NETWORK.md)：网络发现与客户端选路规范
- [`docs/DEVELOPMENT.md`](docs/DEVELOPMENT.md)：开发与发布文档（构建、测试、发布流程）
- [`docs/CHANGELOG.md`](docs/CHANGELOG.md)：API 与版本变更记录
- [`docs/RELEASE_CHECKLIST.md`](docs/RELEASE_CHECKLIST.md)：1.0.0 发布矩阵与回滚预案
- [`docs/store/README.md`](docs/store/README.md)：飞牛应用中心上架素材（应用介绍文案 + 8 张 1920×1080 宣传图）
- [`promo/`](promo/)：产品介绍页源码（GitHub Pages：<https://ziyang89.github.io/QingningMusicEcosystem/>）
- [`docs/ROADMAP.md`](docs/ROADMAP.md)：多端路线图与实施计划
- [`clients/windows/README.md`](clients/windows/README.md)：Windows 客户端构建与功能说明
- [`fnos/README.md`](fnos/README.md)：飞牛应用包部署与逐版本更新记录

---

## 许可与致谢

- 源代码以 **CC BY-SA 4.0**（知识共享 署名-相同方式共享 4.0 国际，允许商用）发布，详见 [LICENSE](LICENSE)。
- 使用、修改、分发本项目代码须保留原作者署名「青柠音乐生态版 / ziyang89」，并注明「基于青柠音乐生态版（作者 ziyang89）修改」，衍生作品须以相同协议发布。
- `server/src/xiaomi.rs` 的小爱音箱协议实现参考 [`ziyang89/xiaoai-jukebox`](https://github.com/ziyang89/xiaoai-jukebox)（CC BY-SA 4.0），保留其署名并以同协议共享。
- 本项目为个人开源项目，与 QQ 音乐、网易云音乐、小米、飞牛等任何公司或产品无关联；相关商标归各自权利人所有。
