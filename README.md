# 青柠音乐生态版 · QingNing Music Ecosystem

[![License: CC BY-SA 4.0](https://img.shields.io/badge/License-CC%20BY--SA%204.0-lightgrey.svg)](https://creativecommons.org/licenses/by-sa/4.0/)
[![Server](https://img.shields.io/badge/server-v1.0.13-2ea043)](../../releases/latest)
[![Windows](https://img.shields.io/badge/Windows-1.0.8-0078D6)](../../releases/latest)
[![Android](https://img.shields.io/badge/Android-2.1.0-3DDC84)](../../releases/latest)
[![fnOS](https://img.shields.io/badge/fnOS-fpk-00A6ED)](../../releases/latest)
[![Docker](https://img.shields.io/badge/ghcr.io-qingning--music-2496ED?logo=docker&logoColor=white)](https://github.com/ziyang89/QingningMusicEcosystem/pkgs/container/qingning-music)

> **青柠音乐生态版**是「青柠音乐」的独立演进分支：把自建音乐库做成**一个服务端 + 多端客户端**的完整生态。
> 服务端（Rust）负责曲库扫描与管理、歌词/封面/头像在线补全、转码、多账号权限、扫码登录与小爱音箱流转，支持**飞牛 fnOS 应用包**或 **Docker 镜像**一键部署；Web 端内置于服务端；
> 另有 **Windows 桌面端**（Rust + Tauri 2）、**Android 手机端 / 平板端 / TV 端 / 车机端 / 老电视兼容版**（Kotlin + Compose，共享 `qn-client` 与 `qn-qr-ui`）。
>
> 与原来的「青柠音乐」（连接飞牛 NAS 的本地播放器客户端，仓库 [`ziyang89/QingningMusic`](https://github.com/ziyang89/QingningMusic)，**已停止功能更新、仅修复重大 Bug**）区分：本仓库是**独立服务端 + 生态版客户端**，不共用版本号与发布包。

**最新下载：** [Releases 最新版本（全端合集）](../../releases/latest) · [Windows 安装包](../../releases/latest/download/QingNingMusic-Windows-1.0.8-x64.msi) · [飞牛服务端 fpk（x86）](../../releases/latest/download/QingNingMusic_1.0.13_x86.fpk) · [手机端 APK](../../releases/latest/download/QingNingMusic-Phone-2.1.0-release.apk) · [平板端 APK](../../releases/latest/download/QingNingMusic-HD-2.1.0-release.apk) · [Docker 镜像](https://github.com/ziyang89/QingningMusicEcosystem/pkgs/container/qingning-music)

---

## 界面截图（Windows 桌面端 1.0.8）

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

*手机端（截图 2.0.2）：三 tab 布局 + 每日推荐轮播卡与最近添加；黑胶唱片机播放页（歌词 / 格式 / 定时关闭 / 收藏 / 流转）；全屏滚动歌词页；我的页（账号、曲库、播放与缓存、应用更新、扫一扫）*

| 平板端 · 首页（双栏） | 平板端 · 播放页 | 平板端 · 设置 |
| --- | --- | --- |
| ![平板首页](docs/screenshots/pad-home.jpg) | ![平板播放页](docs/screenshots/pad-player.jpg) | ![平板设置](docs/screenshots/pad-settings.jpg) |

*平板端（截图 2.0.3）：横屏双栏，左侧常驻正在播放与歌词，右侧推荐 / 音乐库（含「歌单」分类）；全屏播放页（歌词 + 专辑封面 + 控制）；设置页（账号、播放与缓存、连接、更新）*

| 平板端 · 歌单（2.0.3） | 平板端 · 歌单详情 | 平板端 · 添加到歌单 |
| --- | --- | --- |
| ![平板歌单](docs/screenshots/pad-playlists.jpg) | ![歌单详情](docs/screenshots/pad-playlist-detail.jpg) | ![添加到歌单](docs/screenshots/pad-playlist-picker.jpg) |

*平板端歌单管理（截图 2.0.3）：音乐库左侧新增「歌单」分类——我的歌单网格 + 新建歌单；点卡片进入歌单详情（播放全部 / 移出曲目 / 删除歌单）；歌曲行（音乐库 / 搜索 / 首页歌曲卡）点「＋」打开「添加到歌单」弹窗，可新建歌单并添加。*

| 电视端 · 首页 | 电视端 · 播放页（歌词） |
| --- | --- |
| ![电视首页](docs/screenshots/tv-home.jpg) | ![电视播放页](docs/screenshots/tv-player.jpg) |

*电视端（截图 2.0.1）：遥控器焦点导航，左侧常驻封面与播放控制 + 正在播放卡；播放页即歌词页（大屏歌词 + 专辑封面 + 进度与播放控制）*

| 车机端 · 首页 | 车机端 · 播放页 | 车机端 · 驾驶模式 |
| --- | --- | --- |
| ![车机首页](docs/screenshots/car-home.jpg) | ![车机播放页](docs/screenshots/car-player.jpg) | ![驾驶模式](docs/screenshots/car-driving.jpg) |

*车机端（截图 2.0.1）：横屏双栏首页（左栏正在播放 + 歌词，右侧推荐 / 最近添加）；全屏播放页；驾驶模式（黑胶盘 + 大字歌词 + 音量滑杆 + 上一首 / 播放暂停 / 下一首）*

---

## 界面截图（定时关闭 · 手机 / 平板，截图 2.0.2）

| 手机端 · 弹窗（未开启） | 手机端 · 倒计时中 | 手机端 · 播完当前歌曲后退出 |
| --- | --- | --- |
| ![定时关闭弹窗](docs/screenshots/sleep-phone-default.jpg) | ![倒计时](docs/screenshots/sleep-phone-countdown.jpg) | ![播完当前歌曲](docs/screenshots/sleep-phone-aftertrack.jpg) |

*手机端：播放页胶囊行收藏图标左侧的定时图标打开居中玻璃弹窗——快捷时长 15 / 30 / 45 / 60 / 90 / 120 分钟点一下即生效，自定义 1–720 分钟（−/+ 每次 5 分钟，也可直接输入），或「播完当前歌曲后退出」；开启后图标变红并显示剩余时间（mm:ss / 本曲后）。到点停止播放并退出应用（正在流转小爱音箱时先停音箱再退出）。*

| 平板端 · 定时关闭（横屏居中 452dp） |
| --- |
| ![平板定时关闭](docs/screenshots/sleep-pad-countdown.jpg) |

*平板端：播放页顶栏收藏图标左侧的定时图标打开同一套弹窗与规则，开启后顶栏显示红色倒计时胶囊。*

---

## 界面截图（首次安装引导 · 服务端 1.0.2）

| 第 1 步 · 设置管理员账号 | 第 2 步 · 绑定小爱音箱（可跳过） |
| --- | --- |
| ![引导第1步](docs/screenshots/setup-step1.jpg) | ![引导第2步](docs/screenshots/setup-step2.jpg) |

*首次安装后打开网页（`http://<NAS地址>:58300`）进入两步引导：① 设置管理员账号与密码（不再内置默认密码，创建后自动登录）② 绑定小爱音箱（可选，可点「跳过，稍后设置」）。升级的老安装已有账号不会出现引导。*

---

## 功能特性

### Windows 桌面端（`clients/windows/`，Rust 核心 + Tauri 2 / WebView2）

- **连接与登录**：服务器地址手动输入 / 局域网自动发现；账号密码登录；手机扫码登录（一次性二维码，手机端「我的 → 扫一扫」确认授权）；会话持久化，下次启动自动登录。
- **布局**：无边框窗口（自绘最小化 / 最大化 / 关闭，顶栏、左栏 logo 与播放页顶栏可拖动、双击最大化/还原）；左侧全高导航；主内容区 + 底部播放条（左：封面 / 歌名歌手同行 / 收藏 / 流转小爱音箱；中：三态循环 / 上一首 / 播放暂停 / 下一首 / 音量 + 进度条与时间；右：音质徽标 / 桌面歌词 / 播放列表）；全屏黑胶播放页。
- **曲库与浏览**：首页六卡（为你推荐：多封面扇形 + 前 3 首预览 / 漫游播放 / 全部歌曲 / 继续聆听 / 我的歌单 / 艺术家）；全部歌曲 / 专辑 / 艺术家 / 歌单 / 收藏 / 最近播放；本地即时搜索（大库分页 200 / 120）；歌曲多选（播放所选、批量加入歌单）；队列抽屉拖动排序。
- **播放**：`rodio` + `symphonia`（FLAC / MP3 / AAC / M4A / OGG / WAV 直放，AAC / ALAC / APE 等由服务端转码，失败自动降级）；三态播放模式（列表循环 / 单曲循环 / 随机）；进度拖动（统一重开缓存 + 解码快进，兼容 FLAC 等格式）；高 DPI 适配；播放相关命令全部异步，切歌不卡界面。
- **歌词与封面**：统一由服务端提供——歌词走 `/api/v1/lyrics/{id}`（本地 `.lrc` → 服务端缓存 → 服务端在线补全，客户端不再直连 lrclib 等公共歌词库）；播放缺封面曲目时请服务端在线补全（`enrich_track`）并刷新封面；播放页滚动歌词；**桌面歌词**独立透明置顶浮窗（默认深色歌词条，单行放不下时自动两行居中；悬停控制条含配色切换、上一首/下一首、播放暂停、快退/快进 5 秒、锁定鼠标穿透、设置、关闭；4 套配色 + 三档字号，设置色块带文字色预览）。
- **小爱音箱流转**：底栏弹层管理设备（读取绑定状态、切换音箱、推送当前曲目、停止流转）；播放页一键流转开关；流转后本机静音、播放器 UI 跟随音箱（曲目 / 进度 / 歌词 / 播放状态 / 音量），播放暂停、音量与静音、上一首/下一首（超过 3 秒重放当前曲）、点歌/播放全部/漫游/队列点选全部发给音箱；自然播完自动续播；停止流转后本机按音箱进度接回；重启应用自动接管；流转中切换音箱先停旧再推新；账号未开启小爱流转时（服务端账号管理可关闭）隐藏流转入口，流转中被关闭会立即退出并接回本机；**1.0.5 起**流转播完判定改为可冻结歌曲时钟并与服务端音箱实测进度同步（暂停 / 语音打断 / 缓冲 / 时钟偏差不误切歌，播到曲尾才切下一首）；**1.0.6 起**流转连播支持服务端托管队列（需服务端 1.0.11+）：关闭窗口不影响自动连播；循环模式同步不重复推流；近尾卡顿防误切保护；连接旧服务端自动回退本地模式。
- **桌面集成**：关闭按钮 / Alt+F4 隐藏到右下角托盘继续播放；托盘菜单（显示主界面 / 播放暂停 / 上一首 / 下一首 / 桌面歌词 / 退出青柠音乐）；任务栏悬停缩略图显示当前歌曲封面（未播放时显示高清 logo）+ 上一首 / 播放暂停 / 下一首按钮；**精简模式**迷你播放条；**全局媒体键**（播放暂停 / 上一首 / 下一首 / 停止）与系统媒体面板信息（SMTC）；**单实例**（重复启动唤起已有窗口）；**开机自动启动**（启动后隐藏到托盘）；设置页**自动更新**（服务端优先 + GitHub Release `versions.json` 兜底 → 下载进度 → SHA-256 校验 → MSI 被动安装并自动拉起新版本）。

### Android 各端（`clients/android/`，Kotlin + Compose，共享 `qn-client` / `qn-qr-ui`）

- **手机端 `phone-app` 2.1.0**：竖屏三 tab + 右上搜索；首页横滑推荐卡；黑胶 + 唱臂播放页（收藏左侧「定时关闭」图标：居中玻璃弹窗——快捷时长 15 / 30 / 45 / 60 / 90 / 120 分钟、播完当前歌曲后退出、自定义 1–720 分钟；到点停止播放并退出应用，正在流转小爱音箱时先停音箱再退出；开启中图标变红并显示剩余时间 mm:ss / 本曲后）；歌单 / 收藏 / 流转弹层 / 修改密码 / 扫一扫授权大屏登录（「我的」右上角扫码图标，确认弹层带倒计时）；「我的 → 关于 → 应用更新」检查并下载安装新版本。**2.0.6 / 2.0.7**：按账号权限隐藏小爱流转入口；流转时状态栏 / 锁屏媒体控件显示播放中与实时进度（播放/暂停、上一首、下一首、停止 转发给小爱流转，拖动进度提示不支持）；流转中后台 / 息屏保持前台服务与唤醒锁，一首播完自动切下一首；播放时封面落盘，通知栏 / 锁屏稳定显示封面。**2.0.8**：息屏 / 后台流转不再停摆——流转期间整段持有 CPU 唤醒锁 + Wi-Fi 高性能锁，进入流转时若系统未允许后台运行会引导到省电策略页，设置页新增「息屏流转保护」状态与入口；流转播完判定改为可冻结歌曲时钟并与服务端音箱实测进度同步（暂停 / 语音打断 / 缓冲不误切歌，曲尾才切下一首）。**2.1.0**：接入服务端 1.0.11 托管流转队列——连播改由 NAS 服务端执行，**电池优化非「无限制」、息屏、杀后台均不影响自动切歌**，进入托管即释放手机唤醒锁（无需再开「息屏流转保护」），杀后台 / 冷启动后重开 App 自动接回服务端正在进行的流转显示与控制；连接旧服务端（404）自动回退 2.0.8 本地模式。
- **平板端 `pad-app` 2.1.0**：横屏双栏布局（左侧常驻正在播放与歌词区），**歌单管理**（音乐库「歌单」分类：我的歌单网格、新建歌单、歌单详情播放全部 / 改名 / 调整顺序（↑↓）/ 移出曲目 / 删除歌单；歌曲行点「＋」打开「添加到歌单」弹窗，可新建歌单并添加）、小爱流转、扫码登录、修改密码、应用内更新；播放页顶栏收藏图标左侧「定时关闭」（与手机端同一套居中弹窗与规则，卡片宽 452dp；开启中变红色倒计时胶囊）。**2.0.6 / 2.0.7** 与手机端同步：按账号权限隐藏流转入口、流转媒体控件真实状态与进度、后台息屏自动续播、通知栏封面落盘刷新；**2.0.8** 与手机端同步：息屏流转保护（唤醒锁 + Wi-Fi 锁、省电策略引导与设置页入口）与可冻结歌曲时钟 / 服务端进度同步；**2.1.0** 同手机端接入服务端托管流转队列（释放唤醒锁、息屏非白名单与杀后台连播、重开自动接回、旧服务端回退）。
- **TV 端 `tv-app` 2.0.5**：遥控器焦点导航、大屏播放页、服务端统一扫码登录（出码 → 手机确认 → 自动登录）、应用内更新。
- **车机端 `car-app` 2.0.5**：方向盘媒体键、驾驶模式、通知栏元数据、progressive 转码、扫码登录、应用内更新。
- **TV 兼容版 `tv-app-legacy` 2.0.6**：独立包名 `com.qingning.tvmusic.legacy`，面向 Android 5/6 老电视；已从旧飞牛音乐接口迁移到生态版服务端 API，与其余 Android 端共用 `qn-client`（登录、曲库、收藏、历史、歌词、媒体地址与 Bearer 鉴权，带旧会话迁移与端点持久化）；扫码登录与 TV 正式版一致走服务端统一扫码（`POST /api/v1/auth/qr` + `QrLoginFlow` 轮询，手机端「扫一扫」确认后签发会话 token 登录）。
- **歌词与封面（2.0.5 起）**：歌词长行（英文长句等）按可用宽度自动换行不再截断（全屏歌词页最多 4 行、播放页 2–3 行、车机 2 行，仍超出才省略；行高自适应、按像素滚动；车机驾驶模式单行槽位随换行增高）；歌词与封面统一由服务端提供——移除客户端直连 QQ 音乐 / 网易云的搜索、歌词与封面下载，歌词走 `/api/v1/lyrics/{id}`，缺封面曲目请求 `POST /api/v1/tracks/{id}/enrich` 由服务端匹配并缓存后下载封面（本地歌词 / 封面缓存与离线显示保留）。
- **音效功能已移除（2.0.1）**：手机 / 平板 / 车机三端不再提供 DSP 音效（删除音效胶囊、音效面板与相关代码）。
- **统一更新检查（2.0.0 起）**：五端均「先问已连接服务端 `/api/v1/client/version`（platform / channel 用规范名：`phone` / `pad` / `car` / `tv` + `legacy`，与服务端 `clients.json`、下载卡片一致；拿到版本、附件名、下载地址与 SHA-256）→ 失败再并发竞速 GitHub 直连与 gh-proxy 镜像读取 `versions.json`」，下载优先用返回的下载地址并校验 SHA-256（提供时），再由系统安装器校验签名。

### 服务端（`server/`，Rust 单二进制 + 内置 Web 端）

- **曲库**：扫描入库（Lofty 标签 + ffprobe 兜底）、标签整理、内嵌/目录封面与缩略图、稳定 ID（改名/搬家保留收藏与历史）、缺失对账、运行中增删音乐目录并自动重扫。**目录安全（1.0.8 起）**：音乐目录统一校验，只允许服务器允许范围内的路径——飞牛环境仅限应用中心「应用设置 → 可访问文件」已授权的存储目录（`/vol…`）及其子目录，各环境都拒绝 `/etc`、`/tmp`、`/proc`、`/var/log` 等系统目录与根目录、`../` 穿越与符号链接逃逸；播放 / 转码 / 流转 / 本地歌词读取同样校验实际文件位于当前音乐目录内。
- **浏览与播放**：全部歌曲 / 专辑 / 艺术家 / 歌单 / 收藏 / 最近播放 / 搜索（拼音与首字母）；`/api/v1/stream/{id}` 支持 Range；`/api/v1/transcode/{id}` ffmpeg 转码（mp3 / flac / aac / opus，并发上限 2）。
- **在线补全**：歌词 / 封面 / 头像由服务端通过公开接口按需 + 后台批量补全，带匹配打分与缓存（`online_meta` 记录已确认缺失，不重复请求），可在设置中关闭；各端客户端不再直连外部歌词 / 封面接口，缺封面曲目按需调用 `POST /api/v1/tracks/{id}/enrich`（1.0.6 起同一曲目并发补全串行处理，多端同时请求只向外部接口请求一次）；1.0.7 起本地同名 `.lrc` 无 `[mm:ss]` 时间轴或内容无效时不再当作本地歌词，自动改走在线匹配重试一次（仍无则记 `local-bad` 不重复请求）。
- **账号与安全**：最高权限管理员 > 管理员 > 普通用户；收藏 / 历史 / 歌单按账号隔离；自助改密；登录限流；会话 180 天过期；媒体短效令牌。
- **扫码登录**：未登录端（网页 / TV / 平板 / 车机 / Windows）出一次性登录二维码，已登录手机端扫码确认授权；确认交付宽限 30 秒、10 秒内幂等重试、过期自动清理、可主动作废。
- **小爱音箱流转（1.0.13 起自适应推流）**：按音箱设备自动识别并记忆健康推流方式（`audio_type=MUSIC` / 空值 / `player_play_url` 择优回退并持久化 `playApiMap`），修复部分机型（如 L17A）进入匿名循环态导致暂停/恢复位置锁死与假暂停；小米账号密码 / 米家扫码登录、passToken 续期、推流 / 暂停 / 继续 / 停止 / 音量、多用户占用锁（管理员可强制结束）、不同型号音量下限与暂停容错；**账号级流转开关（1.0.7 起）**：账号管理可按账号开启 / 关闭「流转到小爱」（最高权限管理员恒允许不可关、管理员不能改自己；关闭时自动停止该账号流转并释放音箱占用；未开启账号调用流转接口返回 403，`/cast/status` 返回 `castAllowed`）；**播完判定与进度同步（1.0.9 起）**：`/cast/live` 新增 `serverNow` 与 `lastCast.fetchedAt`，把音箱实测进度回写 `lastCast`（播放中同步 `startedAt`、暂停 / 停流保留 `pausedMs`，点播放按真实位置续播不跳回）；音箱还没取到新流时 15 秒宽限期内按「未起播」处理，不把上一首的播放状态 / 旧曲尾位置当成新曲进度；`isOurs` 按机型区分（URL 推流型号不再按 `audio_id` 误判）；四端（Web / Windows / 手机 / 平板）改用同一套可冻结歌曲时钟，以音箱实测位置为权威进度、曲尾才切歌；**服务端托管流转队列（1.0.11 起）**：流转队列上传 NAS 后由服务端后台监督循环（1.2s 一轮、持久化 `cast-queue.json` 重启恢复、占用者心跳自动续期）接管自动切歌，手机息屏（无需电池优化「无限制」）/ 杀后台 / 关闭网页均不影响连播；音箱被其它音频占用时只停自动连播绝不抢音箱；非流转的本机队列与循环模式仍归客户端本地；四端新版客户端接入并兼容旧服务端（404 回退本地切歌），同时加入近尾位置卡顿墙上时钟最多领先实测位置 1.5s 的防误切保护。
- **网络与 HTTPS**：58300 同端口自动识别 HTTP/HTTPS（设置页上传证书热生效）；UDP 58309 局域网发现；`/api/v1/network` 返回 LAN + 公网端点；公网地址由已登录请求自动学习；`/api/*` CORS。
- **内置 Web 端**：三栏布局、首页、全部歌曲 / 专辑 / 艺术家 / 歌单 / 收藏 / 最近播放 / 搜索、全屏播放页（歌词 / 队列 / 信息）、流转弹层、设置页（账号 / 播放 / 曲库 / 补全 / 小爱 / HTTPS / **客户端下载**：6 个客户端磁贴 + 飞牛服务端 fpk + 备用下载（百度网盘）+ 全部版本链接，数据来自 `GET /api/v1/client/downloads`，始终指向最新 Release；账号管理每账号带「流转到小爱」开关（1.0.7）；**关于** 含项目介绍链接 `ziyang89.github.io/QingningMusicEcosystem`）。
- **Web 端支持 PWA（1.0.3 起）**：提供 `manifest.webmanifest`、Service Worker 与图标，浏览器可「安装应用 / 添加到主屏幕」，以独立窗口全屏运行（纯血鸿蒙、iOS、安卓浏览器通用；已接 Media Session 锁屏 / 通知栏媒体控制）。需要 HTTPS 或 localhost（安全上下文）才能安装与离线打开外壳；纯 HTTP 局域网访问时按普通网页使用。
- **部署方式**：飞牛 fnOS 应用包（`QingNingMusic_<版本>_x86.fpk`）或 Docker 镜像（`ghcr.io/ziyang89/qingning-music`，amd64 / arm64，内置 ffmpeg，见「Docker 部署」）。

---

## 下载与安装

所有安装包统一发布在 [Releases](../../releases/latest)（Latest 为全端合集，附件名以 `QingNingMusic-` 开头）：

| 端 | 当前版本 | 附件 | 说明 |
| --- | --- | --- | --- |
| Windows 桌面端 | **1.0.8** | `QingNingMusic-Windows-1.0.8-x64.msi` | Windows 10/11 x64，需 WebView2 运行时（Win11 自带）；4.93 MiB |
| 飞牛 NAS 服务端 | **1.0.13** | `QingNingMusic_1.0.13_x86.fpk` | fnOS 应用包（应用中心显示名「青柠音乐」，卸载可选保留 / 删除数据），**仅 x86 架构**，安装后浏览器访问 `http://NAS地址:58300`；7.3 MiB |
| Docker 镜像（服务端） | **1.0.13** | `ghcr.io/ziyang89/qingning-music:latest`（`docker pull`） | 任意支持 Docker 的 NAS / Linux（linux/amd64 / linux/arm64），内置 ffmpeg；**ARM 架构 NAS 请用此镜像**；见「Docker 部署」 |
| Android 手机端 | **2.1.0** | `QingNingMusic-Phone-2.1.0-release.apk` | Android 8+；16.8 MiB |
| Android 平板端 | **2.1.0** | `QingNingMusic-HD-2.1.0-release.apk` | 横屏平板 / 模拟器；15.4 MiB |
| Android TV 端 | **2.0.5** | `QingNingMusic-TV-2.0.5-release.apk` | Android TV / 电视盒子；15.7 MiB |
| Android TV 兼容版 | **2.0.6** | `QingNingMusic-TV-2.0.6-legacy-release.apk` | Android 5/6 老电视；15.7 MiB |
| Android 车机端 | **2.0.5** | `QingNingMusic-Car-2.0.5-release.apk` | 车载 Android；15.3 MiB |
| 版本清单 | — | `versions.json` | 客户端应用内更新检查数据源（各通道 `versionCode / versionName / asset / sha256 / size`，windows 另含 `versionCode` = major×10000+minor×100+patch；含 `server` 条目 `versionName / asset / size`） |

> **飞牛 fpk 仅提供 x86 版本**；ARM 架构的 NAS（如 RK3588 等 arm64 机型）请使用 Docker 镜像 `ghcr.io/ziyang89/qingning-music`（含 linux/arm64；arm64 fpk 暂不提供，也未在 ARM 真机上验证）。

### Windows 安装步骤

1. 从 [Releases](../../releases/latest) 下载 `QingNingMusic-Windows-1.0.8-x64.msi`（4.93 MiB，SHA-256 见 Release 说明）。
2. 双击运行 MSI，按**中文安装向导**选择安装目录并完成安装（应用名称、开始菜单与桌面快捷方式均为「青柠音乐」；安装目录默认为 `C:\Program Files\青柠音乐`，可执行文件为 `QingNingMusic.exe`）。
3. 首次启动：输入服务端地址（如 `http://192.168.5.6:58300`，同一局域网可点「扫描局域网」自动发现），使用账号密码登录，或点「手机扫码」用已登录的手机端扫码确认。
4. 安装完成后，可在「设置 → 应用更新」检查新版本并一键下载安装；在「设置 → 启动与桌面」开启开机自动启动。
5. 点击右上角关闭或按 Alt+F4 会隐藏到右下角托盘继续播放；真正退出请右键托盘图标 →「退出青柠音乐」。

> 安装包仅提供中文界面（不另做英文版 MSI，只服务中文社区）；源码构建方式见 [`docs/DEVELOPMENT.md`](docs/DEVELOPMENT.md)。

### 飞牛 NAS 服务端安装步骤

1. 在飞牛 fnOS 应用中心选择「手动安装」，上传 `QingNingMusic_1.0.13_x86.fpk`（x86 机型）并安装（应用中心显示名「青柠音乐」）。ARM 机型请改用 Docker 镜像，见下方「Docker 部署」。
2. 安装完成后打开应用入口（或直接访问 `http://<NAS地址>:58300`）。
3. 首次打开会进入**首次使用引导**：① 设置管理员账号与密码（首次安装不再内置默认密码，这个账号用于登录网页与各端客户端）；② 绑定小爱音箱（可选，可点「跳过，稍后设置」，之后在「设置 → 小爱音箱」里随时配置）。升级的老安装已有账号，不会出现引导。
4. 在 Web 端「设置 → 曲库」添加音乐目录并扫描；如需外网访问可上传 HTTPS 证书；小爱音箱在「设置 → 小爱音箱」绑定小米账号并选择设备。
5. 启动日志：`/vol1/@appdata/com.qingning.music/info.log`；数据目录：`qingningmusic`。
6. 卸载时会出现提醒向导：可选择「保留数据（推荐）」（重装后账号 / 收藏 / 歌单 / 曲库索引继续用）或「删除全部数据」（清空数据共享目录与运行文件；授权音乐目录里的原始歌曲始终不受影响）。

### Docker 部署（群晖 / 飞牛 / Unraid / 任意 Linux）

不想用飞牛应用包、或 NAS 是 ARM 架构（fpk 仅 x86）时，用官方 Docker 镜像 `ghcr.io/ziyang89/qingning-music:latest`（linux/amd64 + linux/arm64，内置 ffmpeg）：

```bash
# 方式一：docker compose（仓库根目录有 docker-compose.yml，先改里面的音乐目录）
docker compose up -d

# 方式二：docker run
docker run -d --name qingning-music --restart unless-stopped \
  -p 58300:58300 -p 58309:58309/udp \
  -v ./data:/data \
  -v /vol1/1000/音乐:/music:ro \
  -e TZ=Asia/Shanghai -e QN_MUSIC_DIRS=/music -e QN_SCAN_ON_START=true \
  ghcr.io/ziyang89/qingning-music:latest
```

- 打开 `http://<NAS地址>:58300`，首次访问同样进入两步引导（设置管理员账号密码 → 可选绑定小爱音箱）。
- 数据保存在 `/data`（曲库索引、账号、封面 / 歌词 / 转码缓存），升级镜像保留；音乐目录只读挂载，不会被改动。
- 端口：`58300` 用于 Web / API / 音乐流；`58309/udp` 用于局域网自动发现。Docker bridge 网络下客户端「扫描局域网」可能收不到 UDP 广播应答，Linux NAS 可改用 `network_mode: host`（见 `docker-compose.yml` 注释）。
- 没有现成镜像或想本地构建：在仓库根目录 `docker build -t qingning-music .`（多阶段构建，需要联网拉取 crates）。
- 常用环境变量：`QN_MUSIC_DIRS`（容器内音乐目录，逗号分隔多个）、`QN_SCAN_ON_START`、`QN_SERVER_NAME`、`QN_ADMIN_USER`、`QN_ADMIN_PASSWORD`（不填则走首次引导）、`QN_PUBLIC_URL`、`QN_TRANSCODE`；完整列表见下方「配置项」。

### Android 各端安装步骤

1. 下载对应 APK（手机 / 平板 / TV / TV 兼容版 / 车机），在系统设置中允许「安装未知来源应用」后安装。
2. 打开应用：可手动输入服务端地址（如 `http://192.168.5.6:58300`）或使用「扫描局域网服务器」自动发现；输入账号密码登录。
3. 已登录的手机端可在「我的」右上角「扫一扫」扫描网页 / TV / 平板 / 车机 / Windows 端登录页的二维码，确认后完成授权登录。
4. 应用内「我的 → 关于 → 应用更新」可检查并下载安装新版本（先询问已连接服务端的 `/api/v1/client/version`，失败再读取 Release 的 `versions.json`）。

---

## 版本与更新机制

- 服务端：`GET /api/v1/client/version?platform=windows|phone|pad|car|tv&channel=release`（`tv` + `channel=legacy` 为 TV 兼容版，响应会回显规范化后的 platform / channel；优先读服务端数据目录 `clients.json`，改完即时生效，兼容旧键 `hd` / `tvLegacy`；文件缺失或没有对应平台时自动从 GitHub Release `versions.json` 推导条目 —— 见 [`docs/API.md`](docs/API.md)，可用 `QN_VERSIONS_FALLBACK=off` 关闭兜底）。响应含 `version / versionCode / url / asset / notes / mandatory / sha256 / source`。
- 客户端更新（服务端优先，GitHub 兜底）：Windows 端先问服务端（拿到版本、下载地址与 SHA-256 校验），服务端不可用再读 GitHub `versions.json`；Android 五端（手机 / 平板 / TV / TV 兼容版 / 车机）先问当前已连接服务端的 `/api/v1/client/version`，失败再并发竞速 GitHub 直连与 gh-proxy 镜像读取 [`versions.json`](../../releases/latest/download/versions.json)（`versionCode` / `versionName` / `asset` / `sha256`）；下载优先用服务端 / `versions.json` 返回的地址，提供 `sha256` 时校验安装包，再由系统安装器校验签名。
- Release 附件命名：`QingNingMusic-Windows-<ver>-x64.msi`、`QingNingMusic-Phone-<ver>-release.apk`、`QingNingMusic-TV-<ver>-release.apk`、`QingNingMusic-TV-<ver>-legacy-release.apk`、`QingNingMusic-HD-<ver>-release.apk`、`QingNingMusic-Car-<ver>-release.apk`、`QingNingMusic_<ver>_x86.fpk`、`versions.json`。
- Windows 端自动更新流程：检查版本（服务端 → GitHub）→ 流式下载并显示进度 → SHA-256 校验 → `msiexec /passive` 安装 → 当前进程退出，安装完成后自动启动新版本。

---

## 配置项（服务端命令行参数 / 环境变量）

| 参数 | 环境变量 | 默认 | 说明 |
| --- | --- | --- | --- |
| `--bind` | `QN_BIND` | `[::]:58300` | 监听地址（双栈；Windows 下分别监听 IPv4/IPv6） |
| `--data-dir` | `QN_DATA_DIR` | `./data` | 数据目录：`qingning.db`、`covers/`、`lyrics/`、`cast_cache/`、`server_id`、`net.json`、`setup.json`（首次引导进度）、`xiaomi*.json`、`cert.pem` / `key.pem`（HTTPS） |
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
│                          api / social / qrlogin / setup / update / error / state / network / netbind / tls / xiaomi / pinyin
├─ Dockerfile             服务端 Docker 镜像（多阶段构建，内置 ffmpeg）；docker-compose.yml 为编排示例
├─ .github/workflows/     ci.yml（测试）/ fnos.yml（飞牛 fpk 打包）/ docker.yml（镜像构建推送）/ pages.yml（介绍页部署）
├─ clients/windows/        Windows 桌面端（Rust 核心 + Tauri 2 / WebView2）
│  ├─ src-tauri/           Rust 核心：api / core / player / audio / lyrics / models / session / taskbar / media / syswin
│  ├─ web/                 前端：index.html / style.css / app.js / lyrics.html / lyrics.css / lyrics.js
│  └─ src-tauri/wix/       WiX 本地化文件（zh-CN / en-US）
├─ clients/android/        共享客户端：qn-client（Kotlin/JVM 后端与选路）、qn-qr-ui（共享扫码 UI）
│                          + 手机端 phone-app + TV / 平板 / 车机（tv-app / pad-app / car-app）+ 老电视兼容版 tv-app-legacy
├─ web/                    Web 端（index.html / style.css / app.js / qrcode.js（登录二维码，MIT）/ manifest.webmanifest + sw.js + icons/（PWA） + fonts/ 自托管字体）
├─ scripts/                开发与回归脚本（dev-run / build-fnos / smoke_test / accounts_test / network_test 等）
├─ fnos/                   飞牛 fnOS 应用包工程（qingningmusic/ + README.md 部署与更新记录）
├─ docs/                   API.md / NETWORK.md / USER_GUIDE.md / DEVELOPMENT.md / CHANGELOG.md / RELEASE_CHECKLIST.md / ROADMAP.md / screenshots/
├─ promo/                  产品介绍页（GitHub Pages：https://ziyang89.github.io/QingningMusicEcosystem/）
└─ LICENSE                 CC BY-SA 4.0（官方全文）
```

---

## 测试

```bash
# 服务端（Rust 单测 + Python 回归，CI 自动执行；以下均在仓库根目录执行）
(cd server && cargo test --locked)
python scripts/network_test.py --bin server/target/release/qingning-music
python scripts/accounts_test.py
python scripts/social_test.py --bin server/target/release/qingning-music
python scripts/qrlogin_test.py --bin server/target/release/qingning-music
python scripts/external_access_test.py --bin server/target/release/qingning-music

# Windows 客户端（CI 自动执行）
(cd clients/windows/src-tauri && cargo test --locked)
```

GitHub Actions：
- `ci.yml`：`main` 推送 / PR / 手动触发 —— 服务端测试与回归、`qn-client` JVM 单测、Windows 客户端测试（不再由 tag 触发；`main` 与 tag 同时推送时只有 main 的 CI 跑一次，tag 的飞牛打包在 `fnos.yml`）。
- `fnos.yml`：`server-v*` tag / 手动触发时打包飞牛 fpk（x86_64 musl，未签名）。
- `docker.yml`：`main` 改动 `server/`、`web/`、`Dockerfile`、`docker-compose.yml` 等时，构建并推送双架构镜像 `ghcr.io/ziyang89/qingning-music`（`latest` + 服务端版本号），并在 runner 上跑容器冒烟测试（不再由 release tag 重复触发）。
- `pages.yml`：推送 `promo/` 时自动部署产品介绍页（GitHub Pages）。

---

## 文档

- [`docs/USER_GUIDE.md`](docs/USER_GUIDE.md)：用户手册（安装、连接、更新、功能对照、常见问题）
- [`docs/API.md`](docs/API.md)：接口契约（含错误码与 `client/version` 兜底说明）
- [`docs/NETWORK.md`](docs/NETWORK.md)：网络发现与客户端选路规范
- [`docs/DEVELOPMENT.md`](docs/DEVELOPMENT.md)：开发与发布文档（构建、测试、发布流程）
- [`docs/CHANGELOG.md`](docs/CHANGELOG.md)：API 与版本变更记录
- [`docs/RELEASE_CHECKLIST.md`](docs/RELEASE_CHECKLIST.md)：发布检查单、历次发布记录（1.0.0 起）与回滚预案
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

---

## 支持开发者

<p align="center">
  好用，就请开发者喝杯青柠茶 🍋<br><br>
  <img src="docs/support-developer.png" width="240" alt="微信扫码赞赏支持开发者"><br><br>
  <sub>自愿赞赏 · 用于服务器与后续开发 · Star ⭐ 同样欢迎</sub>
</p>
