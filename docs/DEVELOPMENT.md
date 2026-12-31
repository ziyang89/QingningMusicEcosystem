# 青柠音乐 · 开发与发布文档

> 面向参与开发 / 构建 / 发布的维护者。用户向说明见 [`USER_GUIDE.md`](USER_GUIDE.md)，接口契约见 [`API.md`](API.md)，网络选路见 [`NETWORK.md`](NETWORK.md)，路线图见 [`ROADMAP.md`](ROADMAP.md)，API 变更记录见 [`CHANGELOG.md`](CHANGELOG.md)。

## 1. 仓库结构

```
orange-music/
├─ server/                     Rust 服务端（axum + tokio + rusqlite，单二进制；内嵌 Web 端 web/）
├─ web/                        服务端内置 Web 前端（HTML/CSS/JS，include_str 编进二进制，改动需重编服务端）
├─ clients/
│  ├─ windows/                 Windows 桌面端：src-tauri/（Rust 核心 + Tauri 2 配置/打包）+ web/（前端）
│  └─ android/
│     ├─ qn-client/            共享 Kotlin 库：接口模型、HTTP、选路 QnRouter、会话存储、缓存编解码、扫码登录流程、转码策略
│     ├─ qn-qr-ui/             共享扫码 UI（QrCodeView / QrLoginDialog）
│     ├─ phone-app/            手机端（Kotlin + Jetpack Compose，包名 com.qingning.phonemusic）
│     ├─ pad-app/              平板端（com.qingning.hdmusic）
│     ├─ tv-app/               TV 端（com.qingning.tvmusic）
│     ├─ tv-app-legacy/        TV 兼容版（com.qingning.tvmusic.legacy，Android 5/6 / armv7）
│     └─ car-app/              车机端（com.qingning.carmusic）
├─ fnos/qingningmusic/         飞牛 fnOS 应用包（manifest / cmd 生命周期脚本 / 图标 / 向导）
├─ docs/                       API / NETWORK / ROADMAP / 用户手册 / 开发文档 / CHANGELOG / 发布检查单 / 截图
├─ scripts/                    构建与回归脚本（env.sh / dev-run.sh / build-fnos.sh / *_test.py）
└─ dist/                       构建产物（git 忽略）：各端安装包、versions.json
```

技术栈：服务端与 Windows 核心为 **Rust**；Windows 界面为 **Tauri 2（WebView2）+ HTML/CSS/JS**；Android 五端为 **Kotlin + Jetpack Compose**（Media3/ExoPlayer 播放、OkHttp 网络、Coil 图片、CameraX+ZXing 扫码），逻辑复用 `qn-client`。

> 架构决策（2026-12-25）：Android 五端保留 Kotlin + Compose，**不做 Rust 核心重写**（原 M3 取消）；`qn-client` 是唯一逻辑共享层，`qn-qr-ui` 共享扫码 UI。

## 2. 构建环境

- Rust（stable，GNU 工具链）+ 便携 mingw：`source scripts/env.sh` 会把 `~/.cargo/bin` 与 `.toolchain/mingw64/bin` 加入 PATH，并设置 `CC`/`AR`。
- Node.js（仅 Windows 打包用 Tauri CLI）与 WiX 3.14.1（Tauri 首次打包自动下载到 `%LOCALAPPDATA%\tauri\WixTools-3.14.1`）。
- JDK 17 + Android SDK（`JAVA_HOME`、`ANDROID_HOME`）与 Gradle 8.11.1。
- Python 3（测试脚本，仅标准库）。

### 2.1 服务端

```bash
source scripts/env.sh
cd server
cargo test --offline            # Rust 单测（39 + 1 项）
cargo build --release --offline # 产物 target/release/qingning-music(.exe)
```

开发运行：`bash scripts/dev-run.sh`（或直接 `--bind 0.0.0.0:58300 --data-dir devdata --music-dirs testdata/music --admin-user admin --admin-password test1234 --scan-on-start`）。改 `web/` 需重编服务端。

### 2.2 Windows 端（MSI）

```bash
cd clients/windows
export CARGO_TARGET_DIR="<绝对路径>/clients/windows/target"
node ../../../node_modules/@tauri-apps/cli/tauri.js build --bundles msi
```

Tauri 生成 `target/release/wix/x64/main.wxs` 后，把桌面快捷方式组件的 `<Condition>NOT WIX_UPGRADE_DETECTED OR DESKTOPSHORTCUTEXISTS</Condition>` 改为 `<Condition>1</Condition>`（保证升级时也重建桌面快捷方式），再用 WiX 3.14.1 重链：

```bash
cd target/release/wix/x64
WIX="$LOCALAPPDATA/tauri/WixTools-3.14.1"
"$WIX/candle.exe" -arch x64 -dTauriLanguage=2052 -dTauriCodepage=936 -ext WixUIExtension -ext WixUtilExtension -out main.wixobj main.wxs
"$WIX/light.exe" -sval -cultures:zh-cn -loc locale.wxl -ext WixUIExtension -ext WixUtilExtension \
  -out "../../bundle/msi/青柠音乐_<版本>_x64_zh-CN.msi" main.wixobj
```

- 应用名 / 开始菜单 / 桌面快捷方式 / 安装目录为中文「青柠音乐」，可执行文件与附件名保持 `QingNingMusic`；安装向导中文化（`src-tauri/wix/zh-CN.wxl`，代码页 936）；`upgradeCode` 固定 `d039b7c8-4add-53e8-8434-f1b1399d8e4b` 支持覆盖升级。
- 可把 `青柠音乐_<版本>_x64_zh-CN.msi` 复制为 `dist/QingNingMusic-Windows-<版本>-x64.msi`；用 `msiexec /a <msi> /qn TARGETDIR=<dir>` 可解包校验内置 exe 哈希。
- 调试：`target/debug/QingNingMusic.exe`；前端在 `clients/windows/web/`（`index.html` / `style.css` / `app.js`，桌面歌词在 `lyrics.html|css|js`）。

### 2.3 Android 五端

```bash
export JAVA_HOME="$PWD/.toolchain/jdk-17.0.21.1+2" ANDROID_HOME=/c/Users/ziyan/AppData/Local/Android/Sdk
./.toolchain/gradle-8.11.1/bin/gradle.bat -p orange-music/clients/android/phone-app assembleRelease --offline --console=plain
# 其余：pad-app / tv-app / tv-app-legacy / car-app
cd orange-music/clients/android/qn-client && ./gradlew test --offline   # qn-client 单测（74 项）
```

签名：`keys/qingningmusic-release.jks` + `keys/signing.properties`（release 包统一证书 `CN=QingNing Music`，覆盖安装不丢登录态）。产物归档为 `dist/QingNingMusic-<端>-<版本>-release.apk`（TV 兼容版 `-legacy-release.apk`）。

### 2.4 飞牛 fpk

```bash
bash scripts/build-fnos.sh              # 默认 x86：产物 dist/QingNingMusic_<版本>_x86.fpk（脚本已直接按发布附件名输出）
bash scripts/build-fnos.sh --arch arm   # ARM64（aarch64）：dist/QingNingMusic_<版本>_arm.fpk
bash scripts/build-fnos.sh --arch all   # 依次打 x86 + arm 两个包
```

- 脚本把 `fnos/qingningmusic` 复制到 `fnos/.build/<arch>/pkg/qingningmusic` 后打包，并按架构改写 `manifest` 的 `platform`（`x86` / `arm`，必须与二进制架构一致，否则应用中心拒装）；入库的 `manifest` 保持 `platform = x86`。
- 交叉编译：`x86_64-unknown-linux-musl` / `aarch64-unknown-linux-musl`（rust 1.89.0 + cargo-zigbuild + zig；首次需 `rustup +1.89.0 target add aarch64-unknown-linux-musl`）。两个包除二进制与 `platform` 外完全相同（`cmd` 脚本 / `config` / `ui` / `wizard` / 图标一致），功能对齐 x86。
- 下载卡片不挂跨架构链接：x86 包不显示 ARM 下载、ARM 包不显示 x86 下载（`/api/v1/client/downloads` 的 `server` 链接只在 x86_64 构建里返回，ARM 构建置空；`versions.json` 的 `server` 条目保持 x86 包不变）。

数据目录：优先 `TRIM_DATA_SHARE_PATHS` 共享目录，其次 `TRIM_PKGVAR/data`；日志 `TRIM_PKGVAR/info.log`。

### 2.5 Docker 镜像（服务端）

```bash
# 仓库根目录（orange-music/）执行；多阶段构建：rust:1.89-slim-bookworm 编译 → debian:bookworm-slim 运行（内置 ffmpeg）
docker build -t qingning-music .
docker compose up -d        # 或 docker run，见 docker-compose.yml（/data 数据卷、/music 只读音乐目录、58300 + 58309/udp）
```

- 推送：`.github/workflows/docker.yml` 在 `main` 改动 `server/`、`web/`、`Dockerfile`、`docker-compose.yml`（或手动触发）时自动构建并推送 `ghcr.io/ziyang89/qingning-music:latest` 与 `:<Cargo.toml 版本>`（`linux/amd64` 用 `ubuntu-latest`、`linux/arm64` 用 `ubuntu-24.04-arm` 原生 runner 各建单架构镜像按 digest 推送，再 `imagetools create` 合并清单；GHA 层缓存），并在 runner 上跑容器冒烟测试（`/api/v1/ping`、`/api/v1/health`、`/api/v1/setup/status`、Web 首页 200、`ffmpeg -version`）。release tag 不再重复触发镜像构建（版本号变更随 `main` 推送已构建）。
- `.dockerignore` 只放行 `server/` 与 `web/`（内嵌前端），构建上下文很小。
- 首次推送后确认 GHCR 包可见性为 **Public**（GitHub → Packages → qingning-music → Package settings → Change visibility），否则匿名 `docker pull` 会 401。
- 不锁定平台：本地 `docker buildx build --platform linux/amd64,linux/arm64 -t ... --push .` 可同时出双架构镜像。

## 3. 共享模块 qn-client

- `QnBackend`：所有服务端接口（登录 / 曲库 / 搜索 / 歌词 / 收藏 / 历史 / 歌单 / 推荐 / 改密 / 小爱流转 / 扫码登录 `qrLogin*` / 单曲补全 `enrichTrack`）。
- `QnRouter`：多端点选路与回退（LAN / 公网，RTT 探测，失败切换；规范见 `docs/NETWORK.md`）。
- `SessionStore` / `EndpointStore`：各端用 SharedPreferences 实现（`qn_session` / `qn_endpoints`），密码不落盘。
- `LibraryCache`：版本化曲库快照编解码；`LibraryPaging`：五端统一的分页拉取（失败显式抛错并回滚，不写不完整快照）；`TranscodePolicy`：格式 → 转码档位；`CastStop`：流转停止带超时（Stopped / Failed / Timeout）；`QrLoginFlow`：扫码登录状态机（出码 / 轮询 / 到期换码 / 撤销）；`Errors.kt`：统一错误类型与用户可读文案。
- 新能力优先加到 `qn-client`，五端复用；改动需跑 `./gradlew test --offline`。

## 4. 测试与回归

| 范围 | 命令 | 当前规模 |
| --- | --- | --- |
| 服务端 Rust 单测 | `cd server && cargo test --offline` | 39 + 1 |
| 网络 / 选路 / 版本检查端到端 | `python scripts/network_test.py` | 172 项（含 clients.json 与 GitHub 兜底） |
| 社交（收藏 / 历史 / 推荐等） | `python scripts/social_test.py` | 66 项 |
| 账号与权限 | `python scripts/accounts_test.py` | 53 项 |
| 扫码登录 | `python scripts/qrlogin_test.py` | 70 项 |
| 外网访问开关 | `python scripts/external_access_test.py` | 24 项 |
| 曲库冒烟（需先起服务端 + testdata/music） | `python scripts/smoke_test.py --base ... --music testdata/music --user admin --password test1234` | 71 项 |
| Windows 客户端 | `cd clients/windows/src-tauri && cargo test --offline`；`cargo build --release` | 6 项 |
| Android 共享库 | `cd clients/android/qn-client && ./gradlew test --offline` | 74 项 |

真机 / 模拟器验收记录见 `docs/ROADMAP.md`（各版本迭代记录）与 `docs/RELEASE_CHECKLIST.md`（历次发布记录）。

## 5. 版本检查与 clients.json

`GET /api/v1/client/version?platform=tv|pad|car|phone|windows&channel=release`（公开，`Cache-Control: no-store`）：

1. 优先读 `data_dir/clients.json`：`{ "<platform>": { "<channel>": { version, versionCode, url, notes, mandatory, sha256? } } }`（实时读取，改完即生效；`clients.json` 可覆盖版本、下载地址、说明、强制更新、灰度渠道）。平台 / 渠道先规范化为 `phone / pad / car / tv / windows` 与 `release / legacy`（兼容旧参数 `hd`、`tvlegacy` 与旧键名 `hd` / `tvLegacy` / `tvlegacy`）。
2. **1.0.0 起兜底**：`clients.json` 缺失 / 损坏 / 无该平台时，服务端从 GitHub Release `versions.json`（与各端更新器同一份数据源，GitHub 直连 + `gh-proxy.com` 镜像并发竞速，成功缓存 10 分钟 / 失败 30 秒）推导条目：
   - 规范名映射：`tv → tv`、`tv` + `channel=legacy` → `tvLegacy`、`pad → hd`、`car → car`、`phone → phone`、`windows → windows`（旧写法 `hd` / `platform=tvlegacy` 仍兼容）；
   - `url` 缺省为 `https://github.com/ziyang89/QingningMusicEcosystem/releases/latest/download/<asset>`；
   - 环境变量：`QN_VERSIONS_FALLBACK=off|0|false|no` 关闭兜底；`QN_VERSIONS_URLS` 覆盖源地址（逗号分隔，测试 / 镜像用）。
3. 响应：`{ platform, channel, available, version, versionCode, url, asset, size, notes, mandatory, sha256, source }`（`platform` / `channel` 为规范化后的值；`source` = `clients.json` / `github` / 空串；`size` 为附件字节数）。
4. `GET /api/v1/client/downloads`（公开）：Web 端「设置 → 客户端下载」卡片的数据源 —— 固定 6 个客户端条目（`windows / phone / pad / tv / tvLegacy / car`）+ `server`（飞牛 NAS 服务端 fpk；仅 x86_64 构建返回链接，ARM 构建置空不挂 x86 下载链接）+ `releaseUrl`，解析逻辑同上；前端只渲染接口返回的名称 / 版本 / 大小 / 链接，发新版无需改前端。
5. `versions.json` 由 `tools/make_versions_json.py` 生成，各通道含 `versionCode / versionName / asset / sha256 / size`（APK 与 MSI 都算 SHA-256），并含 `server` 条目（`versionName / asset / size`，对应 `QingNingMusic_<ver>_x86.fpk`）。

客户端更新器：
- **Windows**（`core.rs::check_update`）：服务端优先（带 `sha256` / `url`）→ 服务端无可用条目才回退 GitHub `versions.json`（优先用条目里的 `url`，否则 `releases/latest/download/<asset>`）；`update_download` 流式下载 + SHA-256 校验，`update_install` 调 `msiexec /i /passive /norestart AUTOLAUNCHAPP=1` 后退出。
- **Android 五端**（各端 `update/AppUpdater.kt`，逻辑一致，仅 `CHANNEL` 不同：`phone` / `hd` / `car` / `tv` / `tvLegacy`）：先问已连接服务端 `/api/v1/client/version`（`platform` / `channel` 用规范名：phone→phone、hd→pad、tvLegacy→tv+legacy、car→car、tv→tv；会话地址读 `qn_session/currentUrl`，TV 兼容版读旧 `fncar/host`）→ 失败则并发竞速 GitHub 直连与 gh-proxy 读取 `versions.json` 并记住可用源；下载优先用服务端 / `versions.json` 返回的 `url`，否则 GitHub / 镜像 + asset；提供 `sha256` 时校验安装包（失败视为该源失败并尝试下一源），系统安装器校验签名。

## 6. 发布流程（每次发版）

1. 升版本：服务端 `server/Cargo.toml`（+ `fnos/qingningmusic/manifest` 同步）、Android 各端 `app/build.gradle.kts` 的 `versionCode`（只增不减）/ `versionName`、Windows `tauri.conf.json` + `Cargo.toml`。
2. 构建各端产物并归档到 `dist/`（附件名：`QingNingMusic-Windows-<ver>-x64.msi`、`QingNingMusic-Phone-<ver>-release.apk`、`QingNingMusic-HD-<ver>-release.apk`、`QingNingMusic-TV-<ver>-release.apk`、`QingNingMusic-TV-<ver>-legacy-release.apk`、`QingNingMusic-Car-<ver>-release.apk`、`QingNingMusic_<ver>_x86.fpk`、`QingNingMusic_<ver>_arm.fpk`）。
3. `python tools/make_versions_json.py` 生成 `orange-music/dist/versions.json`（含 windows 通道 `versionCode` = major*10000+minor*100+patch 与 `sha256`；各 Android 通道也带 APK 的 `sha256` 与 `size`；`server` 条目仍为 x86 包）。
4. 提交并推送 `main`；CI 全绿（`ci.yml`：服务端单测 + Python 回归 + qn-client 单测 + Windows 客户端测试；`fnos.yml` 仅在 `server-v*` tag / 手动触发时打包 fpk（x86_64 + aarch64 两个包）；`docker.yml` 随 `main` 的 `server/`、`web/` 等改动自动构建推送 `ghcr.io/ziyang89/qingning-music`（`latest` + 服务端版本号 tag，amd64 + arm64）并跑容器冒烟；release tag 不再重复触发 CI / Docker）。
5. 建 GitHub Release（tag `vYYYY.MM.DD`，同日多版用 `-2`、`-3`；`--latest`），上传全部附件（含 `versions.json`）；说明**只写本次版本更新内容**（简洁列出更新项即可，不再附截图 / 下载表 / 安装步骤 / 进度表）。
6. 同步 NAS 共享 `//192.168.5.6/软件/青柠音乐/`：新安装包 + `versions.json`，旧版安装包移入该目录下「旧版归档」子目录，逐一校验 sha256 一致。
7. 校验公网：`https://github.com/ziyang89/QingningMusicEcosystem/releases/latest/download/versions.json` 与各附件 HTTP 200、sha256 一致。
8. 更新 `docs/ROADMAP.md`、`docs/RELEASE_CHECKLIST.md`（追加本次发布记录）、工作区记忆日志；**并同步更新 `README.md`**：顶部徽章（server / Windows / Android 版本号）、「最新下载」链接、下载与安装表格（当前版本 / 附件名 / 体积）、安装步骤里的附件名、各端功能说明中的版本号。

> 发布节奏约定：commit / push / Release / 传 NAS **只在用户明确指令时执行**；平时改动留在工作区，本地构建与测试验收并更新路线图 / 记忆即可。
> 1.0.0 发布矩阵、历次版本发布记录与回滚步骤见 [`RELEASE_CHECKLIST.md`](RELEASE_CHECKLIST.md)。

## 7. 约定

- 错误文案统一为用户可读中文：Android 在 `qn-client/Errors.kt`（`ErrorKind` → 文案），Windows 在 `api.rs::ApiErr`；禁止把原始异常栈直接展示给用户。
- 接口响应统一信封 `{ code, msg, data }`；错误码表见 `docs/API.md §0`。
- 客户端凭据只存 token（不落盘密码）；媒体地址可用短效令牌（`POST /api/v1/media/token`，默认 6 小时）。
- 文档改动同步：接口变化改 `API.md` + `CHANGELOG.md`；用户可见行为改 `USER_GUIDE.md`；计划与进度改 `ROADMAP.md`。
