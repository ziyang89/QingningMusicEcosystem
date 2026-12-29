# 青柠音乐 1.0.0 · 发布矩阵与回滚预案

> 本文件是 **1.0.0 发布执行单**（M6.4）。状态：**✅ 已于 2026-12-25 执行完毕**（Release `v2026.12.25-2`；执行结果见文末「发布记录」）。
> 发版通用流程见 [`DEVELOPMENT.md §6`](DEVELOPMENT.md)；用户说明见 [`USER_GUIDE.md`](USER_GUIDE.md)。
> 1.0.0 之后的各次发布记录见文末 §10–§13 及后续小节（最新已发布 **§24 回退版**：服务端 1.0.14 / Windows 1.0.9 / 手机·平板 2.1.1，代码整体回退至 `v2026.12.29-3`，Release `v2026.12.30-2`）；当前版本号以 README 下载表与 `docs/CHANGELOG.md` 为准。

## 1. 版本矩阵

| 端 | 版本 | versionCode | 附件名 |
| --- | --- | --- | --- |
| 飞牛 NAS 服务端 | **1.0.0** | — | `QingNingMusic_1.0.0_x86.fpk` |
| Windows 桌面端 | **1.0.0** | 10000 | `QingNingMusic-Windows-1.0.0-x64.msi` |
| Android 手机端 | **2.0.0** | 19 | `QingNingMusic-Phone-2.0.0-release.apk` |
| Android 平板端 | **2.0.0** | 14 | `QingNingMusic-HD-2.0.0-release.apk` |
| Android TV 端 | **2.0.0** | 45 | `QingNingMusic-TV-2.0.0-release.apk` |
| Android TV 兼容版 | **2.0.0** | 42 | `QingNingMusic-TV-2.0.0-legacy-release.apk` |
| Android 车机端 | **2.0.0** | 50 | `QingNingMusic-Car-2.0.0-release.apk` |
| 版本清单 | — | — | `versions.json` |

规则：Android `versionCode` 只增不减（1.0.0 发布前基线 phone 18 / pad 13 / tv 44 / tvLegacy 41 / car 49）；Windows `versionCode = major*10000 + minor*100 + patch`（由 `tools/make_versions_json.py` 计算）；服务端 `server/Cargo.toml` 与 `fnos/qingningmusic/manifest` 同步到 1.0.0。

本次 1.0.0 相对当前已发布版本的实质变化：
- 服务端 1.0.0：`/api/v1/client/version` 增加 GitHub `versions.json` 兜底 + `asset / sha256 / source` 字段 + `QN_VERSIONS_FALLBACK` / `QN_VERSIONS_URLS`（其余与 0.3.13 兼容，无破坏性变更）。
- Windows 1.0.0：更新检查改为真正的「服务端优先（带 SHA-256）→ 失败才回退 GitHub」，与 0.1.2 功能一致。
- Android 各端 2.0.0：`AppUpdater` 增加「先问已连接服务端 `/api/v1/client/version` → 失败再竞速 GitHub / gh-proxy」，其余功能与当前版本一致。
- 文档：用户手册、开发文档、CHANGELOG、本检查单；Android 各端实拍截图已入库。

## 2. 发布前检查单

- [x] 各端版本号 / versionCode 已按矩阵修改；`server/Cargo.toml` + `fnos/qingningmusic/manifest` 一致
- [x] `docs/ROADMAP.md`、`docs/CHANGELOG.md`、`README.md`（下载表 / 徽章 / 进度表）更新到 1.0.0
- [x] 服务端：`cargo test --offline`（33+1）、`cargo build --release --offline`
- [x] 回归：`network_test.py`（131）、`social_test.py`（66）、`accounts_test.py`（53）、`qrlogin_test.py`（70）、`external_access_test.py`（24）、`smoke_test.py`（71，需起服务端 + testdata/music）
- [x] Windows：`cargo test --offline`（3）、Tauri 打包 + WiX 重链（`DEVELOPMENT.md §2.2`）、`msiexec /a` 解包校验内置 exe 哈希与版本 1.0.0
- [x] Android：`qn-client` 单测（64）；五端 `assembleRelease`；归档 `dist/QingNingMusic-*` 附件名
- [x] 真机抽验：更新检查在服务端优先路径下返回正确（Windows 设置 → 应用更新；手机「我的 → 关于 → 应用更新」；TV / 平板 / 车机设置），失败时回退 GitHub
- [x] 服务端 fpk：`bash scripts/build-fnos.sh`，产物改名 `QingNingMusic_1.0.0_x86.fpk`
- [x] `python tools/make_versions_json.py` 生成 `versions.json`（核对各通道 versionCode / asset / sha256 / size 与 `server` 条目；APK 与 MSI 均带 `sha256`）
- [x] 提交并推送 `main`，CI 全绿

## 3. 发布步骤

1. `gh release create vYYYY.MM.DD --target main --title "青柠音乐生态版 · 全端合集（YYYY-MM-DD · 1.0.0）" --notes-file <body> --latest`，上传 7 个安装包 + `versions.json`。
2. Release 说明只写本次版本更新内容（简洁列出更新项；截图 / 下载 / 安装步骤以 README 与 Release 附件为准，不再大篇幅重复）。
3. 同步 NAS `//192.168.5.6/软件/青柠音乐/`：全部新附件 + `versions.json`，删除旧版安装包，逐个校验 sha256 一致。
4. 公网校验：`releases/latest/download/versions.json` 200 且各通道为 1.0.0 / 2.0.0；各附件 200 且下载后 sha256 一致。
5. 提示用户在 NAS 应用中心升级 fpk 到 1.0.0（数据保留）；升级后 `GET /api/v1/client/version?platform=windows` 应返回 `source: github`（或 `clients.json`）与正确版本。
6. 更新 `docs/ROADMAP.md`（M6 完成、1.0.0 已发布）、`.workbuddy/memory/YYYY-MM-DD.md`、`MEMORY.md`；同步更新 `README.md`（顶部徽章、最新下载链接、下载与安装表格、安装步骤附件名、各端功能说明版本号）。

## 4. 回滚预案

**原则**：先止血再定位；`versions.json` 是各端更新检查的唯一数据源（服务端 `clients.json` 可覆盖），回滚优先改数据而不是删版本。

### 4.1 版本清单 / 更新指向回滚（最快，分钟级）

- 场景：新版本有严重问题，不希望更多用户升级。
- 做法：把上一版（1.0.0 时为 `v2026.12.25`：Windows 0.1.2 / 服务端 0.3.13 / Android 1.1.8 等）的 `versions.json` 重新上传到**最新 Release**（`gh release upload <latest-tag> dist/versions.json --clobber`），或新建一个 hotfix Release 附带恢复后的 `versions.json` 并设为 Latest。
- 效果：各端下次检查更新时看到「已是最新」或旧版本号（`versionCode` 更小不会提示升级）；已升级的用户不受影响，继续用新版本。
- 若服务端已升 1.0.0 且希望立刻屏蔽某端更新：在 NAS 数据目录写 `clients.json`，给该平台 `release` 写回旧版本号（`clients.json` 优先于 GitHub 兜底）。

### 4.2 各端回退到上一版

| 端 | 回退方式 |
| --- | --- |
| 服务端 fpk | 在 fnOS 应用中心手动安装上一版 `QingNingMusic_0.3.13_x86.fpk`（覆盖安装保留数据目录；Release `v2026.12.25` 仍保留该附件） |
| Windows | MSI 默认禁止降级：先「设置 → 应用 → 已安装的应用」卸载「青柠音乐」（保留 `%APPDATA%\QingNingMusic` 会话与 `%LOCALAPPDATA%\QingNingMusic\cache`），再安装旧版 MSI；或直接发布更高版本号（如 1.0.1）的修复包（推荐） |
| Android 各端 | `versionCode` 只增不减，系统安装器不允许降级：先卸载再从 Release 下载旧版 APK 安装（会丢失该端本地缓存与登录态，需重新登录；曲库 / 收藏 / 歌单在服务端不受影响） |

### 4.3 已知兼容性

- 服务端 1.0.0 与旧客户端（Android 1.x / Windows 0.1.x）完全兼容：`client/version` 仅新增字段，无破坏性变更。
- 新客户端（1.0.0 / 2.0.0）连旧服务端（0.3.13）：服务端优先检查返回 `available=false`，自动回退 GitHub `versions.json`，功能不受影响。
- 跨端进度同步已下线（0.3.13 起），无需回滚相关表结构。

### 4.4 回滚后的验证

- `versions.json` 公网 200 且内容为预期版本；`/api/v1/client/version` 各平台返回正确（`source` 与版本号）。
- 至少一台真机 / 客户端确认更新检查显示「已是最新」；NAS 同步文件 sha256 一致；CI 全绿。
- 在 `docs/ROADMAP.md` 与 `.workbuddy/memory/` 记录回滚原因、范围与后续修复计划。

## 5. 发布记录（2026-12-25）

| 项 | 结果 |
| --- | --- |
| 服务端 1.0.0 fpk | `QingNingMusic_1.0.0_x86.fpk`，7,256,414 字节（6.9 MiB），manifest `display_name = 青柠音乐`、`version = 1.0.0`，含新 Web（客户端下载卡片）与 `/api/v1/client/downloads` |
| Windows 1.0.0 MSI | `QingNingMusic-Windows-1.0.0-x64.msi`，5,156,864 字节（4.92 MiB），SHA-256 `f9a2cac7fd39d163248ea249e0b9286bce03d964e5415e3d5aceb19646f736d5`；`msiexec /a` 解包校验内置 exe 哈希一致（`f8ae1f75…`）、ProductVersion / FileVersion 均为 1.0.0 |
| Android 2.0.0 | `QingNingMusic-Phone-2.0.0-release.apk`（17,588,356）/ `QingNingMusic-HD-2.0.0-release.apk`（16,074,922）/ `QingNingMusic-TV-2.0.0-release.apk`（16,482,890）/ `QingNingMusic-TV-2.0.0-legacy-release.apk`（16,220,837）/ `QingNingMusic-Car-2.0.0-release.apk`（16,025,880）；aapt 校验 versionCode 19 / 14 / 45 / 42 / 50，versionName 均 2.0.0 |
| versions.json | 各通道 `versionName 2.0.0`（windows 1.0.0 / versionCode 10000 + sha256）、各通道 `size`、`server` 条目（1.0.0 / 7,256,414） |
| 测试 | 服务端 Rust 34 + 1；`network_test` 142、`social_test` 66、`accounts_test` 53、`qrlogin_test` 70、`external_access_test` 24；`qn-client` 单测通过 |
| Release | `v2026.12.25-2`（Latest）：「青柠音乐 · 全端合集（2026-12-25 · 1.0.0）」，附件 7 个安装包 + `versions.json` + `QingNingMusic-promo-1920x1080.zip` |
| NAS | `//192.168.5.6/软件/青柠音乐/` 已同步新附件与 `versions.json`，清理旧包，sha256 逐一校验一致 |
| 应用中心素材 | 显示名「青柠音乐」；`manifest.desc` 5 条卖点；8 张 1920×1080 宣传图 `docs/store/promo-01..08.jpg`（zip 1,549,219 字节） |

## 6. 1.0.1 发布记录（2026-12-26）

| 项 | 结果 |
| --- | --- |
| 飞牛服务端 1.0.1 fpk | `QingNingMusic_1.0.1_x86.fpk`，7,262,307 字节（6.9 MiB），sha256 `a136985616cd3d49fed4d829c771ec5174aeb40129551937b0b52b21bdc4f4e8`；含卸载向导（保留数据 / 删除全部数据）、Web 备用下载与项目介绍链接 |
| Windows 桌面端 | 仍为 1.0.0（源码仅删死代码，无功能变化，MSI 沿用 `f9a2cac7…`） |
| Android 2.0.1 | `QingNingMusic-Phone-2.0.1-release.apk`（17,588,359）/ `QingNingMusic-HD-2.0.1-release.apk`（16,074,927）/ `QingNingMusic-TV-2.0.1-release.apk`（16,482,899）/ `QingNingMusic-TV-2.0.1-legacy-release.apk`（16,221,622）/ `QingNingMusic-Car-2.0.1-release.apk`（16,025,886）；aapt 校验 versionCode 20 / 15 / 46 / 43 / 51，versionName 均 2.0.1 |
| versions.json | server 1.0.1 / size 7,262,307；Android 各通道 2.0.1；windows 1.0.0 / 10000 |
| 测试 | 服务端 Rust 34 + 1；`network_test` 144；Android 五端 `compileReleaseKotlin` 通过、`qn-client` 单测通过；Windows `cargo test` 3 通过 |
| Release | `v2026.12.26`（Latest）：「青柠音乐 · 全端合集（2026-12-26 · 1.0.1）」，附件 7 个安装包 + `versions.json` |
| NAS | `//192.168.5.6/软件/青柠音乐/` 已同步新附件与 `versions.json`，清理旧包，sha256 校验一致 |
| 宣传站 | `promo/` 修订随同提交推送，GitHub Pages 自动部署 |

## 7. 1.0.2 发布记录（2026-12-26）

| 项 | 结果 |
| --- | --- |
| 飞牛服务端 1.0.2 fpk | `QingNingMusic_1.0.2_x86.fpk`，7,256,543 字节（6.9 MiB），sha256 `8db972b4bb986d5077854f847214beaa546055f6cb2fdda4fba0e521b706503b`；含首次安装引导（`/api/v1/setup/{status,account,complete}`、Web 两步引导、不再内置默认密码）与安装向导使用提示 |
| Windows 桌面端 | 仍为 1.0.0（无改动，MSI 沿用 `f9a2cac7…`） |
| Android 五端 | 仍为 2.0.1（无改动） |
| versions.json | server 1.0.2 / size 7,256,543；其余通道不变（Android 2.0.1 / windows 1.0.0） |
| 测试 | 服务端 Rust 35 + 1；`network_test` 168（新增 24 项 setup）；`accounts_test` 53、`qrlogin_test` 70、`social_test` 66、`external_access_test` 24；无头 Edge 实测两步引导（1440×900 与 390×844，刷新续停步骤 2、跳过进入主界面、新账号登录成功） |
| Release | `v2026.12.26-2`（Latest）：「青柠音乐 · 全端合集（2026-12-26 · 1.0.2）」，附件 5 APK 2.0.1 + fpk 1.0.2 + MSI 1.0.0 + `versions.json` |
| NAS | `//192.168.5.6/软件/青柠音乐/` 已同步 fpk 1.0.2 与 `versions.json`，删除旧 fpk 1.0.1，sha256 校验一致 |
| 截图 | `docs/screenshots/setup-step1.jpg`、`setup-step2.jpg`、`setup-step2-mobile.jpg`，README 新增「首次安装引导」章节 |

## 8. Android 2.0.2 发布记录（2026-12-26 · 定时关闭重做）

| 项 | 结果 |
| --- | --- |
| Android 手机端 2.0.2 | `QingNingMusic-Phone-2.0.2-release.apk`，17,604,746 字节（16.8 MiB），sha256 `d80ac6a8c7046609371f7ab7ff01ac0237240a2899f5aef6958cba37c52e433a`；versionCode 21 |
| Android 平板端 2.0.2 | `QingNingMusic-HD-2.0.2-release.apk`，16,091,321 字节（15.3 MiB），sha256 `4fee8f53a72840d0661235686df2b9f2a3439e7541f5acc283bafd45c867e0a5`；versionCode 16 |
| 其他端 | 服务端 1.0.2 / Windows 1.0.0 / TV 2.0.1 / TV 兼容版 2.0.1 / 车机 2.0.1 均不变 |
| versions.json | phone 21 / 2.0.2 / 17,604,746；hd 16 / 2.0.2 / 16,091,321；其余通道不变 |
| 真机验证 | 手机 fe1de91a：冷启动首点开弹窗、快捷 30 分钟、步进 55 / 124 / 129、直接输入 1 / 12、取消定时、播完当前歌曲（切歌触发退出）、1 分钟倒计时到点退出、流转小爱（mock 小米云）到点先停音箱再退出；退出后任务移除 / 无播放服务 / 无媒体通知，重开断点暂停续播（`playing=false`）。平板 fa705e3e：弹窗 452dp 居中、快捷 30 分钟、步进 30（使用中）、播完当前歌曲状态、1 分钟到点退出并重开暂停续播（真实 NAS 3630 首） |
| 截图 | `docs/screenshots/sleep-phone-{default,countdown,aftertrack}.jpg`、`sleep-pad-countdown.jpg`，README 新增「界面截图（定时关闭 · 手机 / 平板 2.0.2）」章节 |
| Release | `v2026.12.26-3`（Latest）：「青柠音乐 · 全端合集（2026-12-26 · 2.0.2）」，附件 5 APK（Phone / HD 2.0.2 + TV / TV 兼容版 / 车机 2.0.1）+ MSI 1.0.0 + fpk 1.0.2 + `versions.json` |
| NAS | `//192.168.5.6/软件/青柠音乐/` 已同步 Phone / HD 2.0.2 与 `versions.json`，删除旧 Phone / HD 2.0.1，sha256 校验一致 |

## 9. Docker 镜像（服务端）

- 工作流 `.github/workflows/docker.yml`：`main` 上改动 `server/`、`web/`、`Dockerfile`、`docker-compose.yml`（或手动触发）时自动构建并推送 `ghcr.io/ziyang89/qingning-music:latest` 与 `:<server/Cargo.toml version>`（`linux/amd64` + `linux/arm64`），并在 runner 上跑容器冒烟测试（ping / health / setup/status / Web 首页 200 / ffmpeg）；release tag 不再重复触发（版本号变更随 `main` 推送已构建，`latest` 始终跟随 `main`）。
- 工作流拆分：`ci.yml` 只在 `main` 推送 / PR / 手动触发时跑测试；飞牛 fpk 打包在 `fnos.yml`（`server-v*` tag 或手动触发）；release tag `vYYYY.MM.DD` 不触发 CI / Docker，避免 `main` 与 tag 同时推送重复构建。
- 发版时无需手工构建镜像：推送后自动出对应版本号 tag；`latest` 始终跟随 `main` 最新一次构建。
- 首次推送后确认 GHCR 包可见性为 **Public**（Packages → qingning-music → Package settings → Change visibility → Public），否则匿名 `docker pull` 会 401。
- 本地构建验证：仓库根目录 `docker build -t qingning-music .`，`docker compose up -d`（`docker-compose.yml` 里把音乐目录改成自己的）。

**已构建验证（2026-12-26，run `51950533412`）**：`ghcr.io/ziyang89/qingning-music` 标签 `latest` / `1.0.2`；索引 digest `sha256:f309ed756bc5e5f75b64260a95a21d50d848347af8808a259df50c1113fea856`（linux/amd64 `sha256:eb201673…` + linux/arm64），amd64 压缩后约 202 MB；匿名拉取 HTTP 200（公开包，无需登录）；容器冒烟：ping ok、health version 1.0.2 transcode=true、setup/status needsAccount=true、Web 首页 200、ffmpeg 5.1.9。

## 10. 服务端 1.0.3 / 平板 2.0.3 发布记录（2026-12-27 · Web PWA + 平板歌单管理）

| 项 | 结果 |
| --- | --- |
| 服务端 1.0.3 | `QingNingMusic_1.0.3_x86.fpk`，7,447,152 字节（7.1 MiB），sha256 `2de62f8116dfd719b880a2d69c17259c7ffa9f1bb4e34a9a3e072502d8f0e4bc`；Web 端 PWA（`/manifest.webmanifest`、`/sw.js`、`/icons/*`） |
| Docker 镜像 | `ghcr.io/ziyang89/qingning-music` 标签 `latest` / `1.0.3`（linux/amd64 + linux/arm64，工作流 success） |
| Android 平板端 2.0.3 | `QingNingMusic-HD-2.0.3-release.apk`，16,140,464 字节（15.4 MiB），sha256 `806c8a2b141548387274141667149c8a900ecb898ebae5256c26592c0e18e58a`；versionCode 17；歌单管理 |
| 其他端 | Windows 1.0.0 / 手机 2.0.2 / TV·TV 兼容版 2.0.1 / 车机 2.0.1 不变 |
| versions.json | hd 17 / 2.0.3 / 16,140,464；server 1.0.3 / 7,447,152；其余通道不变 |
| 验证 | Edge CDP：`getAppManifest` 无错、`getInstallabilityErrors` 为空、SW 缓存 16 项、断网可开登录页；`web_qr_ui.mjs` 37/37；`cargo test` 35+1；平板真机 fa705e3e（真实 NAS 3621 首）：歌单分类 / 新建 / 添加到歌单（含新建并添加）/ 详情 / 播放全部 / 移出 / 删除确认 / 返回键，全通过（测试歌单已清） |
| 截图 | `docs/screenshots/pad-{playlists,playlist-detail,playlist-picker}.jpg`（真机 1600×1000），README 平板端歌单截图行 |
| Release | `v2026.12.27`（Latest）「青柠音乐 · 全端合集（2026-12-27 · 1.0.3）」，8 附件（HD 2.0.3 / fpk 1.0.3 + Phone 2.0.2 / TV / TV 兼容版 / Car 2.0.1 + MSI 1.0.0 + versions.json） |
| NAS | `//192.168.5.6/软件/青柠音乐/` 同步 HD 2.0.3、fpk 1.0.3、versions.json，删除旧 HD 2.0.2 / fpk 1.0.2，sha256 一致 |

## 11. 全代码审查修复发布记录（2026-12-27 · 服务端 1.0.4 / Android 统一 2.0.4 / Windows 1.0.1）

| 项 | 结果 |
| --- | --- |
| 飞牛服务端 1.0.4 fpk | `QingNingMusic_1.0.4_x86.fpk`，7,467,264 字节（7.1 MiB），sha256 `958ab75d3ba2563740f1417356f3a50b9406a102d40948cda2fa90b2c354d986`；含 13 项审查修复（扫描不完整跳过缺失对账、更新渠道规范化与 SHA-256、Web 歌单改名/排序、流转媒体键语义、PWA 缓存隔离） |
| Windows 桌面端 1.0.1 | `QingNingMusic-Windows-1.0.1-x64.msi`，5,160,960 字节（4.92 MiB），sha256 `62f4069e42dbb2f6b349f9094314918845a90d7e39e12bc743705144790d74de`；内置 exe FileVersion / ProductVersion 均为 1.0.1；更新检查回退 `versions.json` 时优先条目 `url`，`load_library` 失败保留旧状态，分页移除 60 页上限 |
| Android 2.0.4 | Phone `QingNingMusic-Phone-2.0.4-release.apk`（17,621,129，code 22，sha256 `da46c86c…bd1f49`）/ HD `QingNingMusic-HD-2.0.4-release.apk`（16,140,470，code 18，sha256 `c4b271f3…3e9f8`）/ TV `QingNingMusic-TV-2.0.4-release.apk`（16,482,895，code 47，sha256 `455fc490…66715`）/ TV 兼容版 `QingNingMusic-TV-2.0.4-legacy-release.apk`（16,504,290，code 44，sha256 `62ffac00…9189c0`）/ Car `QingNingMusic-Car-2.0.4-release.apk`（16,025,889，code 52，sha256 `e5750781…e5ad8a`）；aapt 校验 versionName 均 2.0.4 |
| versions.json | 各 Android 通道 2.0.4 + 对应 versionCode / sha256 / size；windows 1.0.1 / 10001 / sha256；server 1.0.4 / 7,467,264 |
| 验证 | 服端 `cargo test` 39+1、`network_test.py` 172、Windows `cargo test` 6、`qn-client` 73 项此前已通过；本次 fpk 内置二进制确认含 `qn-shell-` / `castSetPlaying` / `i-up`；MSI 解包前 exe 版本 1.0.1；真机反馈见 ROADMAP 2026-12-27 审查修复计划 |
| Release | `v2026.12.27-2`（Latest）「青柠音乐 · 全端合集（2026-12-27 · 1.0.4）」；附件 5 APK 2.0.4 + MSI 1.0.1 + fpk 1.0.4 + `versions.json` |
| NAS | `//192.168.5.6/软件/青柠音乐/` 已同步全部新附件与 `versions.json`，旧版安装包移入 NAS「旧版归档」目录，sha256 逐一校验一致 |

## 12. Web 歌单修复补丁发布记录（2026-12-27 · 服务端 1.0.5）

浏览器验证 P2-3 时发现 1.0.4 的 Web 端非空歌单无法打开（`trackRowHtml` 误用未定义变量 `i`）及曲目 ↑↓ 按钮不可见，修复后发布服务端补丁，客户端版本不变。

| 项 | 结果 |
| --- | --- |
| 代码修复 | `web/app.js` 歌单行索引改为 `idx`；`web/style.css` 排序按钮默认半透明显示、悬停高亮、禁用置灰 |
| 飞牛服务端 1.0.5 fpk | `QingNingMusic_1.0.5_x86.fpk`，7,464,809 字节（7.1 MiB），sha256 `af7976e389cb037143689c2de593e6ab919f08bb1f2e7ccd713bbe2bdb337637`；解包确认内置二进制含修复后脚本与样式 |
| versions.json | `server` 条目更新为 1.0.5 / 7,464,809；其余 Android 2.0.4、Windows 1.0.1 条目不变，sha256 保留 |
| 提交 | `f98d8be`（fix: Web 歌单曲目行变量错误与排序按钮不可见） |
| Release | `v2026.12.27-3`（Latest）「青柠音乐 · 服务端 1.0.5（2026-12-27 · Web 歌单修复）」；附件沿用 5 APK 2.0.4 + MSI 1.0.1 + fpk 1.0.5 + `versions.json`；公网 latest 链接与远程清单校验通过 |
| NAS | `//192.168.5.6/软件/青柠音乐/` 已同步 1.0.5 fpk 与 versions.json，sha256 一致；1.0.4 fpk 移入「旧版归档」 |
| Docker / CI | 提交 `f98d8be` 已触发 Docker（latest / 1.0.5）与 CI |

## 13. 歌词长行与服务端化发布记录（2026-12-27 · 服务端 1.0.6 / Android 2.0.5 / Windows 1.0.2）

| 项 | 结果 |
| --- | --- |
| 变更 | Android 五端歌词长行换行（`ScrollingLyric` 预量换行 + 自适应行高 + 像素滚动，车机驾驶态槽位随换行增高）；五端 `OnlineAssets` 移除 QQ / 网易云直连，歌词走 `/api/v1/lyrics/{id}`、缺封面走 `POST /api/v1/tracks/{id}/enrich`；Windows 移除 lrclib 直连、新增 `enrich_track`、桌面歌词条超宽两行；服务端同曲目补全加异步锁 |
| 提交 | `ae9c6f2`（release: 服务端 1.0.6 / Android 2.0.5 / Windows 1.0.2） |
| 飞牛服务端 1.0.6 fpk | `QingNingMusic_1.0.6_x86.fpk`，7,466,191 字节（7.1 MiB），sha256 `b8371fdf1d6ee1e9c596609f2d16c9513970639f67458f41bee227e65deac709`；manifest version 1.0.6，内置二进制 16,227,864 字节 |
| Windows 桌面端 1.0.2 | `QingNingMusic-Windows-1.0.2-x64.msi`，5,156,864 字节（4.92 MiB），sha256 `7d7c210a0533f0ebf4d2327b074b46a7c4b4f9af29232831d29945fa55cc8dc0`；exe FileVersion / ProductVersion 均为 1.0.2；WiX 重链桌面快捷方式条件 |
| Android 2.0.5 | Phone `QingNingMusic-Phone-2.0.5-release.apk`（17,604,724，code 23，sha256 `fcd8d78a5cd21ae486626b1176c9882d1514b0fe1954d458d862c6af133c4f62`）/ HD `QingNingMusic-HD-2.0.5-release.apk`（16,140,467，code 19，sha256 `8a368871f5251ccff5b34e095062503792a75aa3470bc6fdbce8326807d10771`）/ TV `QingNingMusic-TV-2.0.5-release.apk`（16,482,875，code 48，sha256 `b8b34d3ffaa400ee6c99450311f0a66f43bdd6eb54ddaa63c362634ad7daf1ab`）/ TV 兼容版 `QingNingMusic-TV-2.0.5-legacy-release.apk`（16,500,809，code 45，sha256 `7272f8c55fb588ab656ddba41ccde7ff79dbe2927b7f9f1b5d04bc1ac4b2fe7b`）/ Car `QingNingMusic-Car-2.0.5-release.apk`（16,025,897，code 53，sha256 `cf954df53c00ce0f3e3705f35aef9462661853cc5c2320f3eb9ae5f25978eb2e`）；aapt 校验 versionName 均 2.0.5 |
| versions.json | 各 Android 通道 2.0.5 + 对应 versionCode / sha256 / size；windows 1.0.2 / 10002 / sha256；server 1.0.6 / 7,466,191 |
| 真机验证 | 手机 fe1de91a（2.0.4 同源码构建）：长英文句换行、缺封面走服务端补全；平板 fa705e3e：平板端 + 车机端（同平板）长句换行与驾驶模式槽位增高、缺封面曲目触发服务端 enrich；HK1 TV（TV 兼容版 2.0.4 同源码构建）：《See You Again》长句 2 行显示、封面歌词来自服务端；平板系统参数前后一致未改动 |
| Release | `v2026.12.27-4`（Latest）「青柠音乐 · 全端合集（2026-12-27 · 2.0.5 / 1.0.2 / 1.0.6）」；附件 5 APK 2.0.5 + MSI 1.0.2 + fpk 1.0.6 + `versions.json`；公网 latest 链接 200，远程清单版本正确 |
| NAS | `//192.168.5.6/软件/青柠音乐/` 已同步全部新附件与 `versions.json`，sha256 逐一一致；旧版 7 个安装包（2.0.4 APK / MSI 1.0.1 / fpk 1.0.5）移入「旧版归档」 |

## 14. Windows 1.0.3 修复发布记录（2026-12-27）

| 项 | 结果 |
| --- | --- |
| 变更 | Windows 任务栏悬停预览播放控件时有时无（改为收到 `TaskbarButtonCreated` 后再 `ThumbBarAddButtons`，`TaskbarCreated` 仅重置状态）；精简模式迷你条封面显示不全（封面绘制在 `.cv` 容器内） |
| 提交 | `f4976c2`（Windows 1.0.3：修复任务栏缩略图播放控件时有时无与精简模式封面显示不全） |
| Windows 桌面端 1.0.3 | `QingNingMusic-Windows-1.0.3-x64.msi`，5,156,864 字节（4.92 MiB），sha256 `34c7751411bf525a2cfc2a4ab61ef2a323f2899faa6cb3e06e59925f257f7661`；exe FileVersion / ProductVersion 均为 1.0.3；WiX 重链桌面快捷方式条件；`msiexec /a` 解包内置 exe 哈希 `fb8fdfaebbaa9b7fb7b83615ffad7a1c2de7a515556f5b0bb4942bf4c935511a` 与构建产物一致 |
| 真机验证 | 新构建 exe：精简模式真实封面按 40×40 圆角完整显示、迷你条切歌封面正常更新；悬停任务栏图标预览显示封面 + 上一首 / 暂停 / 下一首按钮；`cargo test` 6 项通过 |
| 其余组件 | 与服务端 1.0.6 / Android 2.0.5（v2026.12.27-4）相同，附件沿用 5 APK 2.0.5 + fpk 1.0.6 |
| versions.json | `windows` 更新为 1.0.3 / 10003 / sha256 `34c77514…7661` / 5,156,864；其余条目不变 |
| Release | `v2026.12.27-5`（Latest）「青柠音乐 · Windows 1.0.3（2026-12-27 · 任务栏控件与精简模式封面修复）」；附件 8 个（5 APK 2.0.5 + MSI 1.0.3 + fpk 1.0.6 + `versions.json`）；公网 latest 链接 200，远程清单 windows 1.0.3 / 10003 / sha256 正确 |
| NAS | `//192.168.5.6/软件/青柠音乐/` 已同步 MSI 1.0.3 与 `versions.json`，sha256 一致；旧版 MSI 1.0.2 移入「旧版归档」 |

## 15. TV 兼容版 2.0.6 修复发布记录（2026-12-28）

| 项 | 结果 |
| --- | --- |
| 变更 | 用户反馈 TV 兼容版扫码提示「不是青柠音乐的二维码」：连接页仍用旧的局域网扫码 `QrLoginServer`（二维码为 `http://<电视IP>:<端口>/<token>` 网页），手机端只认服务端统一扫码 `qingning://login?code=<32 位代码>`。修复为 TV 正式版一致的服务端统一扫码（`POST /api/v1/auth/qr` kind=tv + `QrLoginFlow` 轮询 + token 接管会话），删除 `QrLoginServer.kt`；版本 2.0.6（versionCode tvLegacy 46） |
| 提交 | `4916800`（TV 兼容版 2.0.6：扫码登录改为服务端统一扫码，移除旧局域网扫码） |
| APK | `QingNingMusic-TV-2.0.6-legacy-release.apk`，16,493,837 字节，versionCode 46 / versionName 2.0.6，sha256 `e63334f7bdbcbae575a9368a24a288675d1c12c9f43d62c92c49402a3f6f5595` |
| 验证 | Android 6.0 TV 模拟器（tv6，1920×1080）装 2.0.6 连真实 NAS `192.168.5.6:58300`：连接页显示新文案与二维码，logcat `qr login code=4c69bd9e… base=http://192.168.5.6:58300 kind=tv`；服务端 `POST /api/v1/auth/qr` 返回 `qr=qingning://login?code=<32hex>` 与手机端解析一致 |
| 其余组件 | 服务端 1.0.6 / Android 其余四端 2.0.5 / Windows 1.0.3 与 `v2026.12.27-5` 相同，附件沿用 |
| versions.json | `tvLegacy` 更新为 2.0.6 / 46 / sha256 `e63334f7…f5595` / 16,493,837，asset `QingNingMusic-TV-2.0.6-legacy-release.apk`；其余条目不变 |
| Release | `v2026.12.28`（Latest）「青柠音乐 · TV 兼容版 2.0.6（2026-12-28 · 扫码登录修复）」；附件 8 个（5 APK 含 TV 兼容版 2.0.6 + MSI 1.0.3 + fpk 1.0.6 + `versions.json`）；公网 latest 链接 200，远程清单 tvLegacy 2.0.6 / 46 / `e63334f7…` |
| NAS | `//192.168.5.6/软件/青柠音乐/` 已同步 `QingNingMusic-TV-2.0.6-legacy-release.apk` 与 `versions.json`，sha256 一致；旧版 `QingNingMusic-TV-2.0.5-legacy-release.apk` 移入「旧版归档」 |

## 16. 服务端 1.0.7 / 手机·平板 2.0.6 / Windows 1.0.4 发布记录（2026-12-28）

| 项 | 结果 |
| --- | --- |
| 变更 | ① **歌词修复**：同目录同名 `.lrc` 无 `[mm:ss]` 时间轴或内容无效时不再当作本地歌词返回，改为在线匹配并忽略旧 `lyric_done` 重试一次（`online_meta.source = local-bad` 防重复）——修复《最长的电影》取不到歌词；② **账号级「流转到小爱音箱」开关**：`users.cast_enabled`（迁移 v6），账号管理每行新增开关（最高权限管理员恒允许不可关、管理员不能改自己）；关闭时自动停流释放音箱占用；未开启账号 `cast_*` 接口 403，Web / 手机 / 平板 / Windows 隐藏流转入口并在流转中自动退出接回本机 |
| 提交 | `0d75fa5`（服务端 1.0.7 / 手机·平板 2.0.6 / Windows 1.0.4：无效本地歌词在线重试 + 账号级小爱流转开关） |
| 产物 | `QingNingMusic_1.0.7_x86.fpk` 7,480,267B sha256 `1d323728ab4f02f9bbbc2b855d6f183e7138445f0fce4f892d1bafc4d6e3f3bc`；`QingNingMusic-Phone-2.0.6-release.apk` 17,604,730B sha256 `6f78032153427d23240df68ea8706dbd3272cbc0d11f6ba68b23d247c0c90443`（versionCode 24）；`QingNingMusic-HD-2.0.6-release.apk` 16,140,457B sha256 `482f71241c2f842af354f35d0a9ead8c4dc7c66fca1efa8b674fd231a9ad5795`（versionCode 20）；`QingNingMusic-Windows-1.0.4-x64.msi` 5,156,864B sha256 `5523051a40135f197b602235186393a7674d79a09c1ca46f2fd5923d58a22f33` |
| 验证 | `cargo test` 42+1 通过；`scripts/accounts_test.py` PASS 71 / FAIL 0（新增 18 项断言）；歌词端到端（临时曲库同名无效 `.lrc`）`/api/v1/lyrics/{id}` 返回 `source: qq` 945 字并二次命中缓存、`online_meta` 写回 `source=qq / matched_id=003ZrdgZ0UnjDl`；Web puppeteer 实测开关与入口隐藏；真机 dev 实例（0.0.0.0:58300 + mock 小米云 59080 + 普通账号 bob）：手机 fe1de91a（2.0.6）、平板 fa705e3e（2.0.6）、Windows 1.0.4 dev exe 允许显示 / 关闭后隐藏 / 重开恢复 / 流转中关闭自动退出接回本机（Windows 提示「当前账号未开启小爱流转，已切回本机播放」） |
| 其余组件 | Android TV 2.0.5 / TV 兼容版 2.0.6 / 车机 2.0.5 与 `v2026.12.28` 相同，附件沿用 |
| versions.json | `phone` 2.0.6 / 24 / `QingNingMusic-Phone-2.0.6-release.apk` / sha256 `6f780321…0443` / 17,604,730；`hd` 2.0.6 / 20 / `QingNingMusic-HD-2.0.6-release.apk` / sha256 `482f7124…5795` / 16,140,457；`windows` 1.0.4 / 10004 / `QingNingMusic-Windows-1.0.4-x64.msi` / sha256 `5523051a…2f33` / 5,156,864；`server` 1.0.7 / `QingNingMusic_1.0.7_x86.fpk` / 7,480,267；其余条目不变 |
| Release | `v2026.12.28-2`（Latest）「青柠音乐 · 服务端 1.0.7 / 手机·平板 2.0.6 / Windows 1.0.4（2026-12-28 · 歌词修复与小爱流转开关）」；附件 8 个（5 APK 含 Phone 2.0.6 / HD 2.0.6 + MSI 1.0.4 + fpk 1.0.7 + `versions.json`）；公网 latest 链接全部 200，远程 `versions.json` phone 2.0.6 / 24、hd 2.0.6 / 20、windows 1.0.4 / 10004、server 1.0.7，远程 MSI / Phone sha256 与本地一致 |
| NAS | `//192.168.5.6/软件/青柠音乐/` 已同步 `QingNingMusic_1.0.7_x86.fpk`、`QingNingMusic-Windows-1.0.4-x64.msi`、`QingNingMusic-Phone-2.0.6-release.apk`、`QingNingMusic-HD-2.0.6-release.apk`、`versions.json`，sha256 全部一致；旧版 fpk 1.0.6 / MSI 1.0.3 / Phone 2.0.5 / HD 2.0.5 移入「旧版归档」 |

## 17. 手机·平板 2.0.7 修复发布记录（2026-12-29）

| 项 | 结果 |
| --- | --- |
| 变更 | ① 流转到小爱音箱时状态栏媒体控件只显示「暂停」、没有进度 → 新增 `CastAwarePlayer` 影子播放器，流转期间 MediaSession 改报音箱真实状态（播放中/暂停、实时进度、时长、当前曲目与封面），媒体控件控制转发给流转控制、拖动进度拦截提示；② 流转时后台/息屏播完不切下一首 → 流转播放中 `MediaSessionService` 保持前台服务 + `PARTIAL_WAKE_LOCK`；③ 状态栏偶现不显示封面 → `OnlineAssets.ensureLocalCover()` 播放时落盘封面并回调，`CastAwarePlayer` 实时补本地封面 + `notifyMetadataChanged()`；附带：流转中清缓存不重建本机队列、`pauseLocal()` 只暂停本机 |
| 提交 | `93f62e0`（Android 手机/平板 2.0.7：流转时媒体控件显示真实状态与进度、后台息屏自动续播、封面落盘刷新；手机 5 文件 / 平板 5 文件 + 两端 `build.gradle.kts`） |
| 产物 | `QingNingMusic-Phone-2.0.7-release.apk` 17,621,128B sha256 `5809b161fdd69bdd44724aee01f1224f8ed2d92f670ef22cc7ae2b538876a385`（versionCode 25 / versionName 2.0.7）；`QingNingMusic-HD-2.0.7-release.apk` 16,140,475B sha256 `e713339daf63c5640b24f9888f774d028d2f539465a3e87afc67e19704070ec1`（versionCode 21 / versionName 2.0.7）；均用正式证书签名（证书 SHA-256 `2F:2E:9D:E7:…:D8:FB`） |
| 验证 | 源码由用户在另一环境真机验证（Redmi Note 12 Turbo / Android 15，服务端 1.0.7，Xiaomi Sound Pro，音量 5）：流转通知卡片显示播放中 + 进度推进（state=PLAYING, speed=1.0）+ 当前流转曲目、服务 `isForeground=true (mediaPlayback)`；后台 + 熄屏（Dozing）播完自动推下一首（track ended → next index=1 年少有为，服务端 lastCast 同步切换）；媒体控件 暂停→停在 204967ms、播放→恢复、下一首→切歌；取消流转回本机正常；清空 `cover_cache` 后本机播放、切歌、流转均能显示封面；手机端、平板端均通过，无崩溃。本机重新 `assembleRelease` 构建成功（lintVitalRelease 通过），aapt2 校验版本 2.0.7 / 25·21、dex 含 `CastAwarePlayer` 等修复类、keytool 校验签名证书指纹一致 |
| 其余组件 | 服务端 1.0.7 / Windows 1.0.4 / TV 2.0.5 / TV 兼容版 2.0.6 / 车机 2.0.5 与 `v2026.12.28-2` 相同，附件沿用 |
| versions.json | `phone` 2.0.7 / 25 / `QingNingMusic-Phone-2.0.7-release.apk` / sha256 `5809b161…a385` / 17,621,128；`hd` 2.0.7 / 21 / `QingNingMusic-HD-2.0.7-release.apk` / sha256 `e713339d…0ec1` / 16,140,475；其余条目不变 |
| Release | `v2026.12.29`（Latest）「青柠音乐 · 手机·平板 2.0.7（2026-12-29 · 小爱流转媒体控件与后台续播修复）」；附件 8 个（Phone 2.0.7 / HD 2.0.7 + TV 2.0.5 / TV 兼容版 2.0.6 / Car 2.0.5 + MSI 1.0.4 + fpk 1.0.7 + `versions.json`）；公网 latest 链接全部 200，远程 `versions.json` phone 2.0.7 / 25、hd 2.0.7 / 21，远程 Phone / HD sha256 与本地一致 |
| NAS | `//192.168.5.6/软件/青柠音乐/` 已同步 `QingNingMusic-Phone-2.0.7-release.apk`、`QingNingMusic-HD-2.0.7-release.apk`、`versions.json`（sha256 全部一致）；旧版 Phone 2.0.6 / HD 2.0.6 移入「旧版归档」 |

## 18. 服务端 1.0.8 飞牛上架审核安全修复发布记录（2026-12-29）

| 项 | 结果 |
| --- | --- |
| 变更 | 飞牛应用上架审核不通过：音乐目录接口未限制可访问范围，可把 `/etc`、`/tmp`、`/proc`、`/var/log` 等系统目录添加为音乐扫描根并递归读取。修复：新增 `fspolicy`，音乐目录配置与文件读取统一在服务端校验——先 `canonicalize`（解析 `..` 与符号链接）再按目录边界判断；飞牛环境仅允许 `TRIM_DATA_ACCESSIBLE_PATHS`（应用设置「可访问文件」授权）存储目录（`/vol…`）及其子目录，未授权目录 / 系统目录 / 根目录 / 穿越 / 符号链接逃逸一律 400；非飞牛部署拒绝系统目录与根目录；`resolve_dirs` 对初始目录（飞牛）与 `settings.json` extra 同策略过滤；`/stream`、`/transcode`、流转推流与转码、本地 `.lrc` 读取校验文件位于音乐目录（或 `cast_cache`）内；目录封面与 `.lrc` 不跟随符号链接；Web 曲库说明补授权提示 |
| 提交 | `84cd1f3`（服务端 1.0.8（飞牛上架审核安全修复）：音乐目录与文件读取统一限制在平台授权存储目录内） |
| 产物 | `QingNingMusic_1.0.8_x86.fpk` 7,476,075B sha256 `842aaef10dcae17ca46efd615651e3b87178a2c9a92a2d8c6ec6cf480bcc9c3f`（开发者证书签名，含 `fspolicy` + Web 提示） |
| 验证 | `cargo test` 46+1（`fspolicy` 新增 4 项）；`accounts_test.py` 71/0；`smoke_test.py` 71/0；端到端 `_verify/fspolicy_e2e.py` 20/0（普通模式拒绝 `C://Windows`/`System32`/`Program Files`/相对路径/不存在目录并允许正常目录与播放；飞牛模拟模式拒绝 `C://Windows`、未授权目录、`..` 穿越并允许授权子目录与播放/歌词；篡改 `settings.json` 非法 extra 重启过滤；未授权目录时为空且拒添加） |
| 其余组件 | Android 手机/平板 2.0.7、Windows 1.0.4、TV 2.0.5、TV 兼容版 2.0.6、车机 2.0.5 与 `v2026.12.29` 相同，附件沿用 |
| versions.json | `server` 1.0.8 / `QingNingMusic_1.0.8_x86.fpk` / 7,476,075；其余条目不变 |
| Release | `v2026.12.29-2`（Latest）「青柠音乐 · 服务端 1.0.8（2026-12-29 · 飞牛上架审核安全修复：音乐目录限制在授权存储目录内）」；附件 8 个（fpk 1.0.8 + Phone 2.0.7 / HD 2.0.7 + TV 2.0.5 / TV 兼容版 2.0.6 / Car 2.0.5 + MSI 1.0.4 + `versions.json`）；公网 latest 链接全部 200，远程 versions.json server 1.0.8，远程 fpk sha256 与本地一致 |
| NAS | `//192.168.5.6/软件/青柠音乐/` 已同步 `QingNingMusic_1.0.8_x86.fpk` 与 `versions.json`（sha256 一致）；旧版 `QingNingMusic_1.0.7_x86.fpk` 移入「旧版归档」 |

## 19. 服务端 1.0.9 / 手机·平板 2.0.8 / Windows 1.0.5 发布记录（2026-12-29 · 小爱流转判定重做与息屏切歌修复）

| 项 | 结果 |
| --- | --- |
| 变更 | ① **流转播完判定重做（可冻结歌曲时钟）**：修复「流转到小爱音箱有时播到一半就切歌」。四端（Web / Windows / 手机 / 平板）改用服务端 `serverNow` 推进的歌曲时钟，确认音箱在播我们推的流时钟才走；暂停 / 语音打断 / 按键暂停 / 位置连续 4 秒不动（冻结）/ 未起播（含缓冲）时冻结，恢复后从停下位置续走；以音箱实测位置为权威进度（不夹到时长，越过 `dur+1.5s` 才判播完），总时长用音箱回报值校准；中途停止只停在流转暂停态不切歌。② **进度与服务端同步**：`/cast/live` 新增 `serverNow`，`lastCast` 新增 `fetchedAt`（按 token 记入媒体表，推流指令在途来取也不漏记）；新流已播放后每次 `live` 把实测进度回写 `lastCast`（`pausedMs` 跟随、播放中同步 `startedAt`，暂停 / 停流保留最后位置），`/cast/resume` 按真实位置续播不跳回；`fetchedAt==0` 时 15s 宽限期内回报「未起播」占位（不把上一首播放态 / 旧曲尾位置当新曲进度），超时通知回退本机；`isOurs` 按机型区分（URL 推流型号不按 `audio_id` 误判）。③ **手机 / 平板息屏流转不切歌**：流转期间整段持有 `PARTIAL_WAKE_LOCK` + `Wi-Fi WIFI_MODE_FULL_HIGH_PERF` 锁；首次进入流转未允许后台运行时引导到系统省电策略页（12h 一次）；「我的 → 播放与缓存」/ 平板设置页新增「息屏流转保护 · 已允许 / 去设置」，回前台立即刷新。④ Web 端流转期间播放极低音量循环音频防后台标签页深度节流 + 回前台立即补探测 |
| 提交 | `1ef9c78`（服务端 1.0.9 / 手机·平板 2.0.8 / Windows 1.0.5：流转播完判定重做（可冻结歌曲时钟）、音箱实测进度回写与服务端同步、息屏流转切歌修复） |
| 产物 | `QingNingMusic_1.0.9_x86.fpk` 7,488,819B sha256 `46d33d23d131a8f2569cfbbf4b996f92a9a7f4530c4bdcbe8d08c268ae4a6e7b`（解包 manifest version 1.0.9，内嵌二进制 16,277,528B sha256 `2940c1d6…`）；`QingNingMusic-Windows-1.0.5-x64.msi` 5,156,864B sha256 `54274a84a416254298c76e9bd34d86d3575f3638f76639297cf929db7ef2d97c`（解包内置 exe sha256 `ab5783da…8916` 与构建产物一致，FileVersion / ProductVersion 1.0.5）；`QingNingMusic-Phone-2.0.8-release.apk` 17,621,193B sha256 `7356bf83a1f0ea4bdadbef2598bb4c999a2267f0500e68f2607e76e72576d9fd`（versionCode 26 / versionName 2.0.8）；`QingNingMusic-HD-2.0.8-release.apk` 16,156,924B sha256 `a6bf92083a0ad8b559b6da3b2a032c3788686f7fcab66c28ca2196dcc6a2f829`（versionCode 22 / versionName 2.0.8） |
| 验证 | `cargo test` 48+1；`accounts_test.py` 71/0；服务端流转同步 E2E（mock 小米云）45/0（起播门控、进度回写、暂停/停流位置、`from=61234` 续播、片段位置换算、旧流残留估算、play 生效不重推、URL 型号 S12、15s 超时回退）；Web + Windows `castApplyLive` 源码 Node 仿真各 33 项共 66/0（起播前不锚定、打断 60s 不切、冻结 4s、缓冲 20s、时长校准、本机时钟快 1h、粗粒度位置不误判、越过曲尾即切、暂停/恢复/其它内容回退）；真机 Redmi Note 12 Turbo 2.0.8 与 Xiaomi Pad 5 2.0.8 连 dev 1.0.9 + mock：设置「无限制」白名单、`mWakefulness=Asleep` 下 CPU+Wifi 锁持有、息屏播完自动切歌（偏差 ≤0.9s）、息屏中语音打断 9s 不切、恢复后按实际位置切歌（手机 14.37s vs 13.5s+轮询、平板 16.74s vs 16.7s）；测后两台设备已切回真实 NAS 并保留后台白名单 |
| 其余组件 | Android TV 2.0.5、TV 兼容版 2.0.6、车机 2.0.5 与 `v2026.12.29-2` 相同，附件沿用 |
| versions.json | `phone` 2.0.8 / 26 / sha256 `7356bf83…d9fd` / 17,621,193；`hd` 2.0.8 / 22 / sha256 `a6bf9208…f829` / 16,156,924；`windows` 1.0.5 / 10005 / sha256 `54274a84…d97c` / 5,156,864；`server` 1.0.9 / `QingNingMusic_1.0.9_x86.fpk` / 7,488,819；其余条目不变 |
| Release | `v2026.12.29-3`（Latest）「青柠音乐 · 服务端 1.0.9 / 手机·平板 2.0.8 / Windows 1.0.5（2026-12-29 · 小爱流转判定重做与息屏切歌修复）」；附件 8 个（Phone 2.0.8 / HD 2.0.8 + TV 2.0.5 / TV 兼容版 2.0.6 / Car 2.0.5 + MSI 1.0.5 + fpk 1.0.9 + `versions.json`）；公网 latest 链接全部 200，远程 `versions.json` phone 2.0.8 / 26、hd 2.0.8 / 22、windows 1.0.5 / 10005、server 1.0.9，全部附件 sha256 与本地一致 |
| NAS | `//192.168.5.6/软件/青柠音乐/` 已同步 `QingNingMusic-Phone-2.0.8-release.apk`、`QingNingMusic-HD-2.0.8-release.apk`、`QingNingMusic-Windows-1.0.5-x64.msi`、`QingNingMusic_1.0.9_x86.fpk`、`versions.json`（sha256 全部一致）；旧版 Phone 2.0.7 / HD 2.0.7 / MSI 1.0.4 / fpk 1.0.8 移入「旧版归档」 |

## 20. 未发布迭代预检记录（服务端 1.0.11 / 手机·平板 2.0.9 / Windows 1.0.6 · 待用户指令打包发布）

> 状态（已更新）：**已于 2026-12-29 按用户「打包发布」指令完成打包、提交推送与 Release 发布（`v2026.12.29-4`，执行结果见 §21）；未传 NAS 共享目录**，随后用户又下达「同步」指令，NAS 共享目录已同步（见 §21）。以下保留发布前预检快照。
> 注：服务端 **1.0.10**（授权回调自动重启 + 引导音箱图标）曾单独打过签名包 `dist/QingNingMusic_1.0.10_x86.fpk`（sha256 `735629bb…c3f6`）且用户 NAS 已安装 1.0.10；其代码现已包含在 1.0.11 中。正式发布下一版应直接从 **1.0.11** 起打（跳过 1.0.10 发布）。

| 预检项 | 状态与结果 |
| --- | --- |
| 版本号 | 修复版已提升为：服务端 **1.0.12**、手机 **2.1.0（28）**、平板 **2.1.0（24）**、Windows **1.0.7**；TV 2.0.5 / TV 兼容版 2.0.6 / 车机 2.0.5 不变 |
| 文档同步 | `CHANGELOG.md`（1.0.11 未发布段 + 1.0.10 打包未发布段）、`API.md`（§5.1 `/cast/queue` 三接口与 `queue` 字段）、`README.md`（下载表保持已发布版本，功能说明补 1.0.11/2.0.9/1.0.6 未发布特性）、`fnos/README.md`、`ROADMAP.md` 已更新；正式发布时需再核对版本号、日期、下载表与附件名 |
| 服务端单测 | `cargo test --offline`：**53 + 1 通过**（含新增近尾卡顿墙上时钟防误切 `queue_clock_never_false_ends_when_position_stalls_near_end`） |
| 服务端 E2E | dev 服务端 + mock 小米云（最终 lead-cap 代码复跑）：**27 PASS / 0 FAIL**（完整队列推流、服务端自动连切、列表循环回绕、单曲循环、`playNow=false` 不推流、冻结 8s 不切、显式暂停不切、恢复后切歌、音箱被占 `active=false` 不抢音箱、手动重推恢复、`DELETE` 只停切歌不停音箱、服务端重启恢复、随机模式、`/cast/stop` 清队列） |
| 前端 / 接口测试 | Web + Windows 真实函数抽取 Node 仿真 **16 PASS / 0 FAIL**（冻结时钟、托管 `castDoEnded` 零推流、`adoptServerTrack` 跟随换 token、旧模式兼容、`playNow=true` 404 回退 `/cast/play`、`playNow=false` 404 不重推）；Android `CastQueueTest` **4/4 PASSED** |
| Windows 编译检查 | `cargo +stable check --offline` 通过（v1.0.6；须将 WinLibs MinGW `mingw64/bin` 置于 `~/.cargo/bin` 之前避免错误 `dlltool` 报 `os error 1006`）；MSI 尚未打包 |
| Android 构建 | `phone-app` `assembleRelease`（2.0.9/27）与 `pad-app` `assembleRelease`（2.0.9/23）均 `BUILD SUCCESSFUL`（未改签名配置，沿用项目正式签名） |
| 真机验证（平板 `fa705e3e`） | **19 PASS / 0 FAIL**（2.0.9 debuggable 同签名覆盖包连 dev 1.0.11 + mock 小米云）：移出电池优化白名单（非「无限制」）→ UI 发起托管上传完整队列 → 释放 `PARTIAL_WAKE_LOCK` → 息屏 `mWakefulness=Asleep` + `force-idle` Doze 下服务端自动连切 ≥2 首且全程零唤醒锁 → `am force-stop` 杀后台后服务端继续自动切歌 → 重开 App 自动接回（`castOn=true`、左栏显示当前服务端曲目、无唤醒锁）→ UI 点「切回本机播放」清空服务端队列且音箱停止。测后已恢复真实 NAS 会话与电池白名单，并用最新正式 `assembleRelease` 包覆盖掉 debug 测试包 |
| 未测项 | 手机 `fe1de91a` 因测试时正由用户用于真实音箱流转听歌而**全程未动**（手机 2.0.9 Release APK 已构建待用，逻辑与平板同步）；Windows MSI 实机安装与 Web 实机连真实音箱未做发布前回归 |
| 发布后待办（执行发布时） | 打签名 fpk 1.0.11 + Windows MSI 1.0.6 → 按 Release 规范上传 8 附件 + 更新 `versions.json`（phone 27/2.0.9、hd 23/2.0.9、windows 10006/1.0.6、server 1.0.11）→ 同步 NAS 共享目录并把旧版移入「旧版归档」→ 提示用户在飞牛应用中心升级服务端（升级后旧客户端无需更新即可自动回退兼容，四端更新后开启托管） |

## 21. 服务端 1.0.11 / 手机·平板 2.0.9 / Windows 1.0.6 发布记录（2026-12-29 · 服务端托管流转队列）

| 项 | 结果 |
| --- | --- |
| 变更 | ① **服务端托管流转队列（方案 A）**：新增 `POST/GET/DELETE /api/v1/cast/queue`（`playNow=false` 仅同步队列/模式不推流），队列持久化 `data_dir/cast-queue.json` 重启恢复；1.2s 后台监督循环接管自动切歌（占用者心跳自动续期、失败退避 15s、音箱被其它音频占用只置 `active=false` 绝不抢音箱、`/cast/stop` 清空队列）；**非流转本机队列仍归客户端本地**。四端接入（Web 随服务端、Windows 1.0.6、手机/平板 2.0.9）：托管时关本地切歌、Android 释放唤醒锁（电池优化非「无限制」也可息屏连播）、重开 App 自动接回；旧服务端 404 仅 `playNow=true` 回退 `/cast/play`。② **近尾防误切**：墙上时钟最多领先实测位置 1.5s（5 处同构 + 回归单测）。③ **1.0.10 内部包内容并入**：`config_callback` 修改「可访问文件」后自动重启后端 + `i-speaker` 双喇叭图标与居中 CSS 修复 |
| 提交 | 代码与发布文档提交 `28bb53a`（`28bb53a1e27a4ea557189493250214bc46886c48`，tag `v2026.12.29-4` 指向它）+ 发布记录文档提交（紧随本行之后） |
| 产物 | `QingNingMusic_1.0.11_x86.fpk` **7,621,099B** sha256 `45f8df80ded3a63ceaed1cea993e1aec0fe4a10bc65bfe94ea6ad0b2184ea82e`（开发者证书签名，包内 manifest `version = 1.0.11`、`config_callback` 纯 LF、内嵌二进制 16,589,080B sha256 `846787b301c85e4cf1b4041ef4d4278d8e681b24d35ffa54ee4fe643c3614a63`）；`QingNingMusic-Windows-1.0.6-x64.msi` **5,169,152B** sha256 `d22ddfbb3bbc213344e34d56fed57385a7f8ca18dc84afcb914fcfd03b7d11a3`（WiX `<Condition>1</Condition>` 重链，`msiexec /a` 解包 exe sha256 `b2771e8b…` 与构建产物一致，FileVersion / ProductVersion 1.0.6）；`QingNingMusic-Phone-2.0.9-release.apk` **17,621,211B** sha256 `96d116808d7b3c352a1763432eecf86ff0ce8bc5ce52c278e3729f4d4116631f`（versionCode 27 / 2.0.9）；`QingNingMusic-HD-2.0.9-release.apk` **16,156,918B** sha256 `e545d0f8bcbfe97292bad15b5d955625d01f65eee45b1ef5f90e2280787c3c89`（versionCode 23 / 2.0.9） |
| 验证 | 发布前：`cargo test --offline` 53+1、`accounts_test.py` 71/0、服务端托管 E2E 27/0、Web/Win 源码仿真 16/0、`CastQueueTest` 4/4、平板真机 19/0（非电池白名单息屏 Doze 连播、杀后台连播、重开自动接回、UI 取消清空队列停音箱）；发布后：`releases/latest` 指向 `v2026.12.29-4`、tag 指向 `28bb53a`，公网 latest 8 个附件全部 HTTP 200 且下载 sha256 与本地完全一致 |
| 其余组件 | Android TV 2.0.5、TV 兼容版 2.0.6、车机 2.0.5 与 `v2026.12.29-3` 相同，附件沿用（sha256 与 `versions.json` 一致） |
| versions.json | `phone` 2.0.9 / 27 / sha256 `96d11680…6631f` / 17,621,211；`hd` 2.0.9 / 23 / sha256 `e545d0f8…7c3c89` / 16,156,918；`windows` 1.0.6 / 10006 / sha256 `d22ddfbb…11a3` / 5,169,152；`server` 1.0.11 / `QingNingMusic_1.0.11_x86.fpk` / 7,621,099；其余条目不变 |
| Release | `v2026.12.29-4`（Latest）「青柠音乐 · 服务端 1.0.11 / 手机·平板 2.0.9 / Windows 1.0.6（2026-12-29 · 服务端托管流转队列：息屏/杀后台自动连播）」；附件 8 个（5 APK + MSI 1.0.6 + fpk 1.0.11 + `versions.json`） |
| CI / Docker / NAS | 提交 `28bb53a` 的 **CI**（run `52546288685`，3m2s）与 **Docker 镜像（服务端）**（run `52546288099`，5m27s）均 `completed / success`；ghcr.io `ziyang89/qingning-music` 标签 `latest` 与 `1.0.11`（linux/amd64 + linux/arm64）manifest 匿名查询均 HTTP 200。**NAS 共享目录已于 2026-12-29 23:07 按用户「同步」指令同步**：`//192.168.5.6/软件/青柠音乐/` 已放入 Phone 2.0.9 / HD 2.0.9 / MSI 1.0.6 / fpk 1.0.11 / `versions.json`，sha256 全部与 Release 附件一致（`versions.json` sha256 `875d4d15…`）；旧版 Phone 2.0.8 / HD 2.0.8 / MSI 1.0.5 / fpk 1.0.9 已移入「旧版归档」（NAS 本无 1.0.10 fpk，无需归档）；NAS 上正在运行的服务端程序仍待用户在应用中心安装 1.0.11 fpk 升级 |

## 22. 服务端 1.0.12 / 手机·平板 2.1.0 / Windows 1.0.7 发布记录（2026-12-30 · 全量审查修复）

| 项 | 结果 |
| --- | --- |
| 变更 | 服务端权限 fail-closed、普通点播清理旧托管队列、队列写盘失败回滚、revision 防旧任务覆盖新队列；Android 断线防双播、取消流转等待服务端确认停止、唤醒锁边沿、刷新 generation 防乱序；旧服务端回退时明确提示循环由本机控制 |
| 提交 / Release | 提交 `268eb2a2e79a2d85f86f1f86733776c7a7`，已推送 `main`；Release `v2026.12.29-5` 已创建并作为最新发布 |
| 产物 | Phone 2.1.0 (versionCode 28, 17,637,574B, sha256 `30c492e45d98d9b479cd8ea2f7cd598c815d35c59408829d98b41b429e670c46`); HD 2.1.0 (versionCode 24, 16,156,922B, sha256 `e7b7a86250dd351286b7a63a596a745b5b31c81a30866179b4e562057d1f8563`); Windows 1.0.7 (5,169,152B, sha256 `77c74599a7ee316fcdda669dc76b820cfa46c6ecc74cd0d925482063a4126b9e`); fnOS 1.0.12 (7,632,736B, sha256 `d7b49b01111ed3062623defb5564917461e28dfd06c73507f8e69080d18a9f94`，修正 changelog 重打包后最终值)；TV/车机附件沿用上一版 |
| 回归 | Rust 53+1、accounts 71/0、qn-client Gradle、Phone/Pad release 构建均通过；Windows MSI 构建成功（WiX，包含 `<Condition>1</Condition>` 重链流程） |
| NAS 同步 | `//192.168.5.6/软件/青柠音乐/` 已同步 Phone/HD 2.1.0、Windows 1.0.7、fpk 1.0.12、`versions.json`；对应新包 sha256 与本地一致；旧 Phone/HD 2.0.9、MSI 1.0.6、fpk 1.0.11 已移入「旧版归档」 |
| NAS 运行状态 | `GET /api/v1/health` 已确认运行版本 **1.0.12**，音乐目录与账号数据接口正常 |
| 真机只读检查 | 平板 `fa705e3e` 已安装 2.1.0 (versionCode 24)，媒体会话暂停且无正在播放；手机 `fe1de91a` 仍为 2.0.9 (versionCode 27)，媒体会话未显示正在播放。未对手机执行安装、强停、重启或播放操作，以免打断用户当前使用 |
| 真机交互验收 | 平板 `fa705e3e` 已完成：2.1.0 连接 Xiaomi Sound Pro 成功流转；关闭 Wi-Fi 等待约 18 秒后本机自动暂停、未回退出声（防双播通过）；恢复 Wi-Fi 后输出面板显示音箱「已暂停 · 恋人心」，点击「本机」后保持暂停，未出现音箱未停而本机抢播的竞态（取消等待停止通过）。测试后 Wi-Fi 已恢复，设备停在本机暂停状态。手机 `fe1de91a`：用户实测同时断开 Wi-Fi 与移动数据后，界面准确提示「暂时无法确认音箱已停止，本机保持静音；请重试取消」，**断线 fail-safe / 防双播通过**；本机未自动出声。 |
| 真机补充验证 | 手机 `fe1de91a` 连接 NAS 1.0.12 并将完整队列推送音箱；首曲《七友》结束后服务端自动切换为《さくらのうた（樱之歌）》，媒体会话 `active item id` 从 3 变 4，**服务端队列自动切歌通过**。随后手机手动点播队列外歌曲《孤单心事》，等待 12 秒仍保持该曲播放，未被旧托管队列接管，**普通点播清理旧队列通过**。测试结束已暂停手机播放。 |
| Web 真实连接 | NAS Web `http://192.168.5.6:58300/` 登录成功（admin），曲库显示 3,621 首；Web 选择《Love Song》后推送到 Xiaomi Sound Pro，按钮状态切换为「正在通过小爱音箱播放（再点一下取消推送，切回本机）」、音量显示 14，随后点击取消恢复为普通「推送到小爱音箱」状态，Web 真实推流/取消通过。 |
| Windows 真实连接 | Windows 1.0.7 MSI / 可执行文件已构建并校验，但本轮未在桌面启动安装包做 GUI 登录及音箱操作；受当前真实音箱已被 Web 流转占用影响，未强行安装/抢占。 |
| 未完成真机项 | 旧客户端与旧服务端互操作仍未单独做；Windows 仍需用户允许后进行安装、登录和实际流转验收。 |

## 23. 服务端 1.0.13 / Windows 1.0.8 发布记录（2026-12-30 · 自适应推流与小爱暂停/恢复修复）

| 项 | 结果 |
| --- | --- |
| 变更 | ① 服务端按设备自适应学习健康推流方式 `play_api_map`（`xiaomi.json` `playApiMap`）：Music API 候选 `music`→`music_type`→`url`（非 Music API 仅 `url`），首次下发 1.1s 后检查 `play_song_detail` + `status==1` 健康即记忆落盘，不限音箱型号；已学习/`url` 走零额外等待快路径，全部未健康确认但有下发成功保底 Ok。② `should_sync_last_cast_progress` 要求 `raw_pos>0` 才回写 `lastCast` 防止合成位置锁死，`soft_paused` 收紧，`value_i64` 兼容字符串数值。③ Web / Windows 幂等 `castSetPlaying`（4.5s 恢复宽限期、`otherCnt` 连续 3 次占用确认），Windows SMTC `Play`/`Pause` 分开派发事件并合入断线/停止 fail-closed 防双播保护 |
| 提交 / Release | 代码与发布文档提交 `83d2417588ac633d3cb94f1eaacc93d002c7d49a`（tag `v2026.12.30` 指向它，已推送 `main`）；Release `v2026.12.30` 为 Latest（8 个附件，公网 `releases/latest` 指向 `v2026.12.30`） |
| 产物 | `QingNingMusic_1.0.13_x86.fpk` **7,639,020B** sha256 `f742851dda4181b4cdb3b436e86413e2da8a3e8b4454f17db557fc22c27bea3f`（开发者证书签名，含 `META-INF/signature.json`，包内 manifest `version = 1.0.13` 且 changelog 为 1.0.13 文案）；`QingNingMusic-Windows-1.0.8-x64.msi` **5,169,152B** sha256 `dec43a1de675695686a0bf0305cf6ae7f8ff5c997c09d6810e2aaf34448b0d1f`（`Version="1.0.8"`，`Condition=1` WiX 重链） |
| versions.json | `windows` `versionCode:10008` / `1.0.8` / `dec43a1d…b0d1f` / 5,169,152；`server` `1.0.13` / `f742851d…ea3f` / 7,639,020；5 个 Android 条目不变。公网 latest `versions.json` sha256 `acb4c8f653549224b988bf28e59abe5e2c1c771a69a5dea95fa7a79e1c20a319` 与本地一致 |
| 验证 | 发布前：服务端 `cargo test --offline` 54+1 全过；真实 L17A 音箱 E2E 两轮暂停 0.86~0.90s（`halted=false`）、恢复无 `?from=` 重推且进度连续增长；自适应方案真机首次自动跳过 `music` 学习 `music_type`（3.88s）写入 `playApiMap`、第二次快路径 0.31s；Windows 前端 Node 源码仿真 13/13；Windows Tauri `cargo check --offline` 通过。发布后：Release 附件 8 个、非 draft 非 prerelease、公网 `versions.json` sha256 一致（注：当前沙箱环境拦截 `msiexec /a` 解包与 COM 读取，MSI 校验基于 WiX candle/light exit 0 与 `main.wxs` `Version="1.0.8"`/`<Condition>1</Condition>`） |
| NAS 同步 | `//192.168.5.6/软件/青柠音乐/` 已放入 fpk 1.0.13、MSI 1.0.8、`versions.json` 并逐一核对 sha256 一致（5 个 Android APK 原有 sha256 亦与 `versions.json` 全部一致）；旧 fpk 1.0.12 与 MSI 1.0.7 已移入「旧版归档」。NAS 上正在运行的服务端程序待用户在飞牛应用中心安装 1.0.13 升级（数据保留），Windows 用户安装 1.0.8 MSI 覆盖升级 |

## 24. 回退版发布记录（2026-12-30 · 代码整体回退至 `v2026.12.29-3`）

| 项 | 结果 |
| --- | --- |
| 背景 | 1.0.13 / Windows 1.0.8 修复桌面端流转暂停恢复后，手机端出现新问题，用户指令「直接回退 v2026.12.29-3 到这个版本，回退完打包提交发布同步」 |
| 回退范围 | `git checkout v2026.12.29-3 -- server web clients fnos docs/API.md README.md`，并删除 `v2026.12.29-3` 后新增的 `CastQueueTest.kt`；核验 `git diff v2026.12.29-3 -- server web clients fnos` 除版本号与 manifest changelog 外**零差异**。撤销 1.0.10–1.0.13 全部代码改动（含托管队列 `/cast/queue`、`config_callback` 自动重启改动、手机断线防双播、自适应推流 `playApiMap`） |
| 版本策略 | 版本号只增不减以便应用中心与自动更新覆盖升级：服务端 **1.0.14**（代码 1.0.9）、Windows **1.0.9** / 10009（代码 1.0.5）、手机 **2.1.1** / 29（代码 2.0.8 的 26）、平板 **2.1.1** / 25（代码 2.0.8 的 22）；TV 2.0.5 / TV 兼容版 2.0.6 / 车机 2.0.5 与 `v2026.12.29-3` 完全相同，沿用原包 |
| 提交 / Release | 回退提交 `2fc22189848f400752c26be4ea237b1847e453e6`（tag `v2026.12.30-2` 指向它，已推送 `main`）；Release `v2026.12.30-2` 为 Latest（非 draft 非 prerelease，8 附件） |
| 产物与 SHA-256 | fpk 1.0.14：7,489,759B `5b00ecb08691f5702ce8121dd1be7ac010d33fa01133ab0bef030a7e9a381ca9`（签名，`version = 1.0.14`）；MSI 1.0.9：5,156,864B `993516f35aea62575cf3e5de9cf940e752f4de5132e2c191522c9c7309298c16`（`Version="1.0.9"`、`Condition=1` 重链）；Phone 2.1.1 (29)：17,621,196B `dd096c84cf8db9ecee1ce5c3a659887666065dfa8a5c3520698eac6d1d584ba5`；HD 2.1.1 (25)：16,156,919B `dac28d48cb1068f4f8558d386cae75b5d32a04d374b993c2be93519684a3f7d9`（aapt 核对版本号、apksigner 核对证书 SHA-256 `2f2e9de7…d8fb` 与 2.1.0 完全一致） |
| 公网校验 | `releases/latest` 指向 `v2026.12.30-2`；公网 `versions.json` sha256 `e0bcdea8728d1732862e9dfcffc593fc804b0670a0fc793fdd3e65cfe907caa3` 与本地一致 |
| NAS 同步 | `//192.168.5.6/软件/青柠音乐/` 已放入 fpk 1.0.14、MSI 1.0.9、Phone 2.1.1、HD 2.1.1、`versions.json`，sha256 全部与本地一致；旧 fpk 1.0.13、MSI 1.0.8、Phone 2.1.0、HD 2.1.0 已移入「旧版归档」。待用户手动升级：飞牛应用中心安装 1.0.14 fpk、手机/平板更新至 2.1.1、Windows 安装 1.0.9 MSI |
