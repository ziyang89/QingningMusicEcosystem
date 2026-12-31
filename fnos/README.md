# 青柠音乐 · 飞牛 fnOS 应用包（.fpk）

把 `qingning-music` 打包成飞牛 fnOS 原生应用：桌面有图标、应用中心可启停、数据落在应用共享目录、只通过「可访问文件」授权读取音乐目录。

> 对外显示名与图标均为**青柠音乐**（`manifest` 的 `display_name = 青柠音乐` / 桌面入口 `title` / `ICON*.PNG` / Web 端品牌与 logo / favicon；2026-12-25 1.0.0 起不再叫「青柠音乐生态版」）；包内 `appname` 为 `com.qingning.music`（安装目录、`/vol1/@appdata/com.qingning.music/` 日志路径都以它为准；运行用户/组与 data-share 名仍沿用 `qingningmusic`，重装后原曲库数据可继续使用）。二进制、环境变量（`QN_*`）、数据库文件（`qingning.db`）、浏览器存储键（`qn_token` / `qn_prefs`）已全部从旧代号改为 qingning。

## 包信息

| 项 | 值 |
| --- | --- |
| appname | `com.qingning.music` |
| 版本 | `1.0.14`（与 `fnos/qingningmusic/manifest`、`server/Cargo.toml` 同步） |
| 平台 | `x86` / `arm`（两个包分别提供：`QingNingMusic_<版本>_x86.fpk` 内置 `x86_64-unknown-linux-musl` 静态二进制，`QingNingMusic_<版本>_arm.fpk` 内置 `aarch64-unknown-linux-musl` 静态二进制，均不依赖系统 glibc；`manifest` 的 `platform` 必须与二进制架构一致，否则应用中心拒装） |
| 服务端口 | `58300`（`checkport=true`，启动前检查占用） |
| 运行身份 | `run-as: package`，专用用户/组 `qingningmusic`（不随包名改，保持 Linux 用户名合法并沿用旧数据权限） |
| 桌面入口 | `app/ui/config`：`type: "url"` + `protocol: "http"` + `port: "58300"` + `url: "/"` —— 按官方文档「`url`：在浏览器标签页或外部 Web 视图中打开」，点桌面图标会在**新标签页**直接打开 `http://<NAS IP>:58300/`（不用 `iframe`：fnOS 桌面多为 HTTPS，内嵌 http 端口会被浏览器拦或走网关前缀导致资源 404）；`allUsers: true`（应用自带登录） |
| 数据目录 | `config/resource` 声明 data-share `qingningmusic`（`TRIM_DATA_SHARE_PATHS`，实测为 `/vol1/@appshare/qingningmusic`），存 `qingning.db` 与封面缓存；不可写时依次回退 `${TRIM_PKGVAR}/data` → `${TRIM_PKGTMP}/data` |
| 音乐目录 | ① 应用中心「青柠音乐 → 应用设置 → 可访问文件」授权，`cmd/main` 把 `TRIM_DATA_ACCESSIBLE_PATHS`（冒号分隔）转成逗号传给 `QN_MUSIC_DIRS`；② 网页「设置 → 曲库 → 添加文件夹」只能添加**已授权目录及其子目录**的绝对路径（如 `/vol1/1000/音乐`；1.0.8 起服务端统一校验：未授权目录、`/etc`、`/tmp`、`/proc`、`/var/log` 等系统目录、`../` 穿越与符号链接逃逸一律拒绝），**无需重启**，写入 `data_dir/settings.json` 后立即生效并自动重扫；也可逐项移除 |
| 首次账号 | **首次安装引导**：首次打开网页（`http://<NAS IP>:58300`）进入两步引导 —— ① 设置管理员账号与密码（`admin` 可改；1.0.2 起不再内置默认密码 `qingning1234`）② 绑定小爱音箱（可选，可点「跳过，稍后设置」）。升级的老安装已有账号不受影响。如需预设账号密码（跳过引导第 1 步），可显式提供环境变量 `QN_ADMIN_USER` / `QN_ADMIN_PASSWORD`（只在首次初始化生效） |
| 启动行为 | 拉起时带 `QN_SCAN_ON_START=true`（增量扫描）；ffmpeg 自动探测（`command -v ffmpeg`，找不到也不影响无损直放） |

## 应用介绍（应用中心展示）

- **显示名**：`青柠音乐`
- **介绍文案**（`manifest` 的 `desc`，`<br>` 换行）：

  装在自己的 NAS 上，把音乐库变成全家人的私人音乐 App。
  1. 无损直放，弱网自动转码：FLAC / APE / WAV 原码直出，网络差时自动切 MP3，手机流量也流畅；
  2. 歌词封面自动补全：滚动歌词、专辑封面、艺术家头像在线补全并缓存，支持拼音与首字母搜歌；
  3. 六端同听：Windows、手机、平板、电视、车机、浏览器扫码即登，收藏、歌单、播放历史跟着账号走；
  4. 一键流转小爱音箱：本机静音、音箱续播，播放暂停、音量、切歌、点歌都能在电脑和手机上控制；
  5. 数据都在自己 NAS：只读扫描本机音乐目录，不搬移不改名，扫码登录不输入密码。

  装好后在应用中心「青柠音乐 → 应用设置 → 可访问文件」授权音乐文件夹，打开应用点「扫描曲库」即可。

- **宣传图**：8 张 1920×1080，仅用于飞牛应用中心「应用介绍」上传（按应用中心卡片风格制作：深色底 + 大标题卖点 + 真实界面截图），不随仓库分发；源文件 `design/make_promo.py` / `design/promo/`。

## 目录

```
fnos/qingningmusic/
├─ manifest                 应用清单（INI）
├─ ICON.PNG / ICON_256.PNG  应用中心图标（64 / 256，由 scripts/make-fnos-icons.mjs 生成）
├─ app/
│  ├─ bin/qingning-music   Linux 静态二进制（构建时由 scripts/build-fnos.sh 拷入，不入库）
│  └─ ui/{config, images/}  桌面入口与图标
├─ cmd/                     main（start/stop/status）+ install_*/upgrade_*/uninstall_*/config_*
├─ config/privilege         运行身份
├─ config/resource          data-share 声明
└─ wizard/install          安装向导：IPv6 与网络安全提示（默认关闭外网访问 + 访问控制措施说明）
```

## 构建

在 Windows Git Bash 下（依赖 `orange-music/.toolchain/zig-x86_64-windows-0.14.1`、`orange-music/.toolchain/fnpack.exe`、rustup 1.89.0 工具链已带 `x86_64-unknown-linux-musl` 与 `aarch64-unknown-linux-musl` 标准库）：

```bash
bash orange-music/scripts/build-fnos.sh              # 交叉编译 + 图标 + 打包（默认 x86）
bash orange-music/scripts/build-fnos.sh --arch arm   # ARM64（aarch64）包
bash orange-music/scripts/build-fnos.sh --arch all   # 依次打 x86 + arm 两个包
bash orange-music/scripts/build-fnos.sh --skip-build # 跳过编译，只重新打包
# 产物：orange-music/dist/QingNingMusic_<version>_x86.fpk / QingNingMusic_<version>_arm.fpk
#       （manifest 包名仍为 com.qingning.music；两个包除二进制与 manifest 的 platform 外完全相同）
```

说明：

- 首次编 ARM 包前需装好标准库：`rustup +1.89.0 target add aarch64-unknown-linux-musl`（x86 是 `x86_64-unknown-linux-musl`）；
- 打包时脚本把 `fnos/qingningmusic` 复制到 `fnos/.build/<arch>/pkg/qingningmusic`（不入库），按架构改写 `manifest` 的 `platform`（`x86` / `arm`）并放入对应二进制；`fnos/qingningmusic/manifest` 入库值保持 `platform = x86`，**ARM 包只能由脚本/CI 生成**（手工改 manifest 打 ARM 包时记得把 `platform` 改成 `arm`，否则应用中心拒装）；
- ARM 与 x86 功能一致（同一份 Rust 服务端源码、同一套 `cmd` 脚本 / 配置 / 向导 / 图标）；ARM 包未在 ARM 真机上验证，发布前请在 ARM 设备上自测（见下方「已知限制」）；
- zig 交叉编译在沙箱里会报 `unable to build libubsan: AccessDenied`，需在非沙箱终端执行（或直接跑上面的脚本）；
- `fnpack build --nosign` 生成的是**未签名本地测试包**，只能手动安装，不能上架；
- Windows 上 fnpack 打出的 `cmd/*` 与 `app.tgz` 内文件权限是 `666`；`cmd/main` 启动时会自行 `chmod +x` 服务端二进制。若应用中心执行 `cmd/main` 报权限错误，SSH 登录设备后执行一次：
  `chmod +x /var/apps/com.qingning.music/target/bin/qingning-music /var/apps/com.qingning.music/cmd/*`（路径以实际安装位置为准）。

## 部署到飞牛（手动安装）

1. 把 `QingNingMusic_<版本>_x86.fpk`（当前 `QingNingMusic_1.0.6_x86.fpk`）放到 NAS 能访问的位置（已同步到共享目录 `软件/青柠音乐/`）。
2. 打开「应用中心」→ 手动安装，选这个 fpk。
   - 手动安装入口默认关闭；如界面没有入口，SSH 登录 NAS 执行一次：`appcenter-cli manual-install enable`
   - 或者命令行直接装：`appcenter-cli install-fpk /vol1/.../QingNingMusic_1.0.6_x86.fpk`
   - 现行 `com.qingning.music` 的 fpk 之间可直接覆盖升级（数据目录 data-share `qingningmusic` 不变，账号、收藏、历史、曲库索引与在线补全缓存都会沿用）。（历史）0.1.18 及更早的旧包名 `qingningmusic` 与现行包名不同，不能覆盖升级：若仍在使用旧包，先卸载旧包（保留数据目录，不要删除 `/vol1/@appshare/qingningmusic`）再装新版，装好后再去「应用设置 → 可访问文件」重新授权音乐目录。
   - 打开方式：桌面图标现在是**新标签页打开** `http://<NAS IP>:58300/`（`type: url`），不再用桌面内嵌 iframe。若浏览器没弹新标签页，直接访问该地址即可。
3. 安装完成后进入「应用中心 → 青柠音乐 → 应用设置 → 可访问文件」，把你存放音乐的文件夹加进去（例如飞牛音乐原来扫描的目录）。
4. 启动应用（或在应用设置里保存后重启），打开桌面「青柠音乐」图标（或直接访问 `http://<NAS IP>:58300`）。
5. 首次打开网页按引导设置管理员账号密码（小爱音箱可跳过），之后用该账号登录；进「设置 → 曲库」确认音乐目录已列出，点「扫描曲库」。
6. 排查：启动日志在 `/vol1/@appdata/com.qingning.music/info.log`（`${TRIM_PKGVAR}/info.log`，含每次启动的账号/架构/二进制版本/data/music/ffmpeg 路径与实际 TRIM 变量值）；也可 `appcenter-cli list` / `appcenter-cli status com.qingning.music`。

### 1.0.8 更新记录（2026-12-29）

- **安全修复（飞牛应用上架审核）**：音乐目录接口未限制可访问范围，管理员登录后可把 `/etc`、`/tmp`、`/proc`、`/var/log` 等系统目录添加为音乐扫描根并递归读取。现在服务端统一校验（新增 `fspolicy` 模块）：音乐目录只能位于飞牛应用设置「可访问文件」已授权的存储目录（`TRIM_DATA_ACCESSIBLE_PATHS`，`/vol…`）内；未授权目录、系统目录、根目录、`../` 穿越与符号链接逃逸一律 400 拒绝；`settings.json` 中被手改 / 遗留的非法目录启动时过滤；`/stream`、`/transcode`、流转推流与本地 `.lrc` 读取都校验实际文件位于当前音乐目录内；Web 设置页补充授权提示。
- 构建产物：`dist/QingNingMusic_1.0.8_x86.fpk`（7,476,075 字节，sha256 `842aaef10dcae17ca46efd615651e3b87178a2c9a92a2d8c6ec6cf480bcc9c3f`）。

### 1.0.7 更新记录（2026-12-28）

- 修复本地同名 `.lrc` 为无效说明文字时被当作本地歌词、导致在线歌词被跳过的问题（只认带时间轴的有效歌词，无效时在线重试一次）。
- 账号级「流转到小爱音箱」开关：账号管理每行新增开关（最高权限管理员恒允许不可关），关闭自动停流释放音箱占用；未开启账号的流转接口返回 403，各客户端隐藏流转入口并退出流转。

### 1.0.6 更新记录（2026-12-27）

- **同曲目在线补全串行化**：`POST /api/v1/tracks/{id}/enrich` 对同一曲目加异步锁，多端（手机 / 平板 / TV / Web / Windows）同时为同一首歌请求补全时只向外部接口请求一次，后到请求等待完成后直接返回最新状态。配合 Android 2.0.5 / Windows 1.0.2 歌词与封面统一由服务端提供。
- 其余接口与 1.0.5 一致，升级保留全部数据。
- 产物 `dist/QingNingMusic_1.0.6_x86.fpk`（7,466,191 字节，sha256 `b8371fdf1d6ee1e9c596609f2d16c9513970639f67458f41bee227e65deac709`），随 Release `v2026.12.27-4` 发布。

### 1.0.5 更新记录（2026-12-27）

- **修复 Web 端非空歌单无法打开**：歌单详情曲目行模板误用未定义变量 `i`（应为 `idx`），打开任意带歌曲的歌单都会抛错并停留在歌单列表；已修正。
- **歌单曲目 ↑↓ 排序按钮可见性**：桌面端排序按钮此前受通用行操作隐藏样式影响不可见；现在默认半透明显示、悬停高亮，首尾禁用态置灰。
- 产物 `dist/QingNingMusic_1.0.5_x86.fpk`（7,464,809 字节，sha256 `af7976e389cb037143689c2de593e6ab919f08bb1f2e7ccd713bbe2bdb337637`），随 Release `v2026.12.27-3` 发布。

### 1.0.4 更新记录（2026-12-27）

- **全代码审查修复**：扫描遇到目录 / 文件读取错误时标记扫描不完整并跳过缺失对账（避免误判删除）；`/api/v1/client/version` 统一规范平台 / 渠道名（`phone / pad / car / tv / windows` + `release / legacy`，兼容 `hd`、`tvlegacy` 与旧 `clients.json` 键）；`versions.json` 为 Android 通道补充 `sha256`；`/api/v1/artists/{id}/tracks` 支持超过 5000 首分页合并；Web 端歌单改名与曲目 ↑↓ 排序、流转媒体键 play / pause 明确语义、新建歌单输入框明文、Service Worker 只清理自有 `qn-shell-` 缓存。
- **工作流**：`ci.yml` 不再由 tag 触发并加 concurrency；飞牛 fpk 打包拆到 `fnos.yml`（`server-v*` tag / 手动）；`docker.yml` 不再由 release tag 重复触发。
- 产物 `dist/QingNingMusic_1.0.4_x86.fpk`（7,467,264 字节，sha256 `958ab75d3ba2563740f1417356f3a50b9406a102d40948cda2fa90b2c354d986`），随 Release `v2026.12.27-2` 发布。

### 1.0.3 更新记录（2026-12-27）

- **Web 端 PWA**：新增 `GET /manifest.webmanifest`、`GET /sw.js`（应用外壳 network-first 缓存，`/api/*` 与带 `Range` 的媒体请求不走缓存，离线回退外壳）、`GET /icons/{name}`（icon-192 / icon-512 / icon-maskable-512 / apple-touch-icon）；`index.html` 增加 manifest / theme-color / apple-touch-icon；浏览器可「安装应用 / 添加到主屏幕」以独立窗口全屏运行（需 HTTPS 或 localhost）。
- 随 Release `v2026.12.27` 发布。

### 1.0.2 更新记录（2026-12-26）

- **首次安装引导**：不再内置默认密码 `qingning1234`；首次安装后打开网页进入两步引导 —— ① 设置管理员账号与密码（创建后自动登录）② 绑定小爱音箱（可选，可点「跳过，稍后设置」，之后在「设置 → 小爱音箱」里配置）。
- 安装向导（`wizard/install`）新增「安装完成后怎么开始用」提示；`cmd/main` 不再导出 `QN_ADMIN_PASSWORD` 默认值（显式提供时仍按旧行为直接建号并跳过引导）。
- 与 1.0.1 完全兼容，升级保留全部数据（已有账号的安装不会出现引导）。

### 1.0.1 更新记录（2026-12-26）

- **卸载提醒（新增）**：`wizard/uninstall` 在卸载时弹向导，可选择「保留数据（推荐）」或「删除全部数据」；`cmd/uninstall_init` 先停服务，`cmd/uninstall_callback` 仅在选「删除全部数据」时清理应用自有目录（数据共享目录 `qingningmusic`、`TRIM_PKGVAR`、`TRIM_PKGTMP`、`TRIM_PKGETC`，删除前校验目录名），**授权音乐目录里的原始文件任何选项都不动**。
- **Web 端**：「设置 → 客户端下载」卡片底部新增「备用下载 · 百度网盘」链接（`/api/v1/client/downloads` 的 `backupUrl`，`QN_BACKUP_URL` 可覆盖）；「设置 → 关于」新增「项目介绍」链接（`ziyang89.github.io/QingningMusicEcosystem`，`siteUrl`）。
- 与 1.0.0 完全兼容，升级保留全部数据。
- 产物 `dist/QingNingMusic_1.0.1_x86.fpk`（7,262,307 字节，sha256 `a1369856…c4f4e8`），随 Release `v2026.12.26` 发布。

### 1.0.0 更新记录（2026-12-25）

- **正式版 1.0.0**（服务端 0.3.13 → 1.0.0）：与 0.3.13 完全兼容，升级保留曲库、账号、收藏、歌单与播放数据。
- **Web 端新增「设置 → 客户端下载」卡片**（位于「关于」之前）：6 个客户端磁贴（Windows 桌面端 / Android 手机 / 平板 / TV / TV 兼容版（带「Android 5/6 老电视」标签）/ 车机）+ 底部「飞牛 NAS 服务端 fpk」胶囊 + 「全部版本与更新说明」链接；整块磁贴为超链接，链接始终指向最新 Release，发新版无需改页面。
- **新增公开接口 `GET /api/v1/client/downloads`**（卡片数据源）与 `GET /api/v1/client/version` 扩展：`clients.json` 缺失 / 无该平台时自动从 GitHub Release `versions.json` 推导条目（`QN_VERSIONS_FALLBACK=off` 可关闭），响应新增 `asset / size / sha256 / source`。
- **应用中心展示更新**：显示名改为「青柠音乐」，`desc` 改为 5 条卖点介绍，新增 8 张 1920×1080 宣传图（仅用于应用中心上传，不随仓库分发）。
- 其他：`versions.json` 生成脚本增加各通道 `size` 与 `server` 条目；文档新增用户手册、开发文档、变更记录、发布检查单。

### 0.3.13 更新记录（2026-12-23 深夜）

- **扫码登录边界修复**：确认后**交付宽限**（默认 30 秒，`QN_QR_GRACE_SECS`）保证临近过期确认也能取到 token；首次交付后默认 10 秒（`QN_QR_REPEAT_SECS`）内重复轮询**幂等返回同一 token**；已确认从未取走的会话在过期 / 被撤销 / 被淘汰时**同步从 `sessions` 表撤销**；`scan` 不允许其他账号抢占（409）、`deny` 仅扫码者本人（未扫码 400、他人 409）；新增 `DELETE /api/v1/auth/qr/{code}` 主动撤销（撤销未取走会话，已取走的不受影响）；待确认码满时淘汰最早过期的码（不再 429 挡所有人）；测试用 `QN_QR_RATE_MAX` / `QN_QR_MAX_ACTIVE` 可调。
- **移除跨端播放进度同步（「继续聆听」下线）**：删除 `GET/PUT /api/v1/progress*` 路由与实现（`social.rs`）、`play_progress` 表（`db.rs` 启动时 `DROP TABLE IF EXISTS play_progress`）、删除账号时清理进度的语句；`social_test.py` 同步去掉进度用例。
- 测试：Rust 单测 28 + 1、`qrlogin_test.py` 70 项（宽限 / 幂等 / 撤销 / 抢占 / 淘汰 / 限流）全绿。

### 0.3.12 更新记录（2026-12-23 深夜）

- **扫码登录**：新增 `server/src/qrlogin.rs` —— `POST /api/v1/auth/qr` 出一次性 32 位十六进制登录码（128 bit、120 秒、同 IP 10 次/分钟、待确认码上限 256）→ `GET /api/v1/auth/qr/{code}` 轮询 `pending / scanned / approved / denied / expired` → 手机端 `POST /api/v1/auth/qr/{code}/scan|approve|deny`（需登录）；approve 写入与密码登录同一 `sessions` 表（`device_id = qr:<设备>`），与手机端会话互相独立。网页登录页新增「密码登录 / 手机扫码」两个 tab（`qrcode.js` 绘制二维码、自动登录、拒绝 / 过期提示与刷新）；移除设置页「连接手机」地址码卡片。回归 `scripts/qrlogin_test.py` 47 项。
- 服务端日志只记录登录码前 8 位（完整登录码不落日志）。

### 0.3.11 更新记录（2026-12-23）

- 实验性「连接手机」地址码（设置页出地址码、手机扫码回填服务器地址）；随后在 0.3.12 按产品方向整体废弃（设置页卡片与手机端「扫码连接」入口均已删除）。

### 0.3.10 更新记录（2026-12-23）

- **歌单（按账号隔离）**：`GET/POST /api/v1/playlists`、`GET/PUT/DELETE /api/v1/playlists/{id}`、`POST /api/v1/playlists/{id}/tracks`（`trackId` 或 `trackIds`，去重/忽略已有）、`DELETE …/tracks/{trackId}`、`PUT …/tracks/order`（完整重排）；名称 1–60 字、简介 ≤200 字、每账号最多 200 个歌单；列表/详情带 `trackCount`、`coverTrackId`、`coverUri`。网页端新增「歌单」视图：新建歌单（网页弹窗）、歌单卡片、歌单详情（播放全部 / 删除歌单 / 移出曲目），歌曲行新增「＋ 添加到歌单」选择弹窗（可新建并添加）。
- **跨端播放进度同步**：`PUT/GET /api/v1/progress/{trackId}`、`GET /api/v1/progress?limit=`；`positionMs` 钳制到曲目时长，客户端 `updatedAt` 旧于已有记录时忽略（后写胜出），每账号保留最近 300 条；列表返回完整曲目信息供各端「继续聆听」。（跨端播放进度同步已于 0.3.13 随「继续聆听」下线整体移除）
- **用户自助改密**：`POST /api/v1/me/password`（旧密码 + 新密码 6–64 位、不能与旧密码相同）；成功后该账号其他会话全部失效、当前会话保留。网页「设置 → 账号」新增「修改密码」弹窗（当前密码 / 新密码、显示隐藏切换、即时校验）。
- **推荐接口**：`GET /api/v1/recommend?limit=`（`affinity-v1`：收藏 + 播放历史衰减 + 全库热度的歌手/流派/专辑亲和度；最近 2 小时听过强降权、同歌手最多 2 首、每天稳定抖动）。
- **P2 安全**：登录失败限流新增**按来源 IP**（5 分钟 20 次，与用户名 8 次并存）；搜索按来源 IP 限流（60 秒 120 次，超限 429 `42900`）；新增**媒体短效令牌** `POST /api/v1/media/token`（`m1.<userId>.<exp>.<sig>`，默认 6 小时、60 秒–7 天，只能用于 `stream/transcode/cover/lyrics`，过期/篡改/越权 401）；会话 token 仍可放 `?token=`。
- **数据库**：`playlists` / `playlist_tracks` / `play_progress` 三张新表（老库启动自动创建，`user_version = 5`）；删除账号时一并清理其歌单与进度。
- **测试**：Rust 单测 26 + 1（含媒体令牌签名/过期/篡改单测）；新增 `scripts/social_test.py`（77 项，已接入 CI）；既有回归全部通过（accounts 53 / network 112 / external_access 24 / smoke 71）。
- **真机验收（2026-12-23 晚，NAS donggua）**：临时账号跑通 62 项（歌单 API + 网页歌单视图全流程、播放进度、推荐、媒体短效令牌、自助改密、修改密码弹窗），老库自动建表、3594 首曲库无损；验收暂无问题。

### 0.3.9 更新记录（2026-12-22）

- **真机验收（2026-12-23，NAS donggua）**：安装向导 IPv6 风险提示与访问控制措施正常；设置页外网访问开关默认关闭（开启需风险确认、关闭需确认），关闭后公网 IPv6 直连被拒、域名不可达，局域网访问正常（刷新/重启后保持）；重置密码网页输入弹窗（校验提示、显示/隐藏、Esc 取消）正常。
- **重置密码改为网页内输入弹窗**（`qnPrompt`，替代浏览器原生 `window.prompt`，至此网页端不再有任何原生 confirm / prompt）：同款柔光玻璃弹窗，密码输入框 + 显示 / 隐藏切换（眼睛图标）、6–64 位即时校验提示（按字符计，与服务端一致）、非法时「保存新密码」禁用、回车提交、Esc / 点遮罩 / 取消关闭；保存后提示「已重置，旧登录已失效」。

### 0.3.8 更新记录（2026-12-22）

- **确认弹窗改为网页内柔光玻璃弹窗**：所有 `window.confirm` 换成网页内自定义弹窗（`qnDialog`，Promise API），统一「黑胶库」视觉：深梅夜色玻璃卡片 + 顶光 / 柔光描边、警示沙色图标、底部取消 / 主按钮，遮罩模糊背景。
- **外网访问风险确认重新排版**：标题下方分「公网暴露风险」（沙色块：公网 IPv6 / 端口映射 / 自动化扫描、任何人都能访问登录页与接口）与「访问控制措施」（薄荷块：全接口登录鉴权、权限分级、限流与随时可关）两块 + 脚注；关闭外网访问弹窗单独说明「公网将无法访问、当前外网页面会断开、局域网不受影响」。
- 其余确认同步统一：强制结束小爱占用、解除小米账号绑定、关闭 HTTPS、删除账号；键盘 Esc 取消、Tab 焦点在取消 / 确认间循环、点遮罩取消，风险与破坏性操作默认焦点在「取消」，关闭外网访问默认焦点在「确认」。
- 浏览器原生 `window.prompt`（重置密码）暂未改，仍为系统输入框。

### 0.3.7 更新记录（2026-12-22）

- **新增「外网访问」开关（应用过审要求）**：网页设置页（管理员）新增「外网访问」卡片，**默认关闭**；开启前弹出风险确认（说明开启后会监听所有接口含公网 IPv6/IPv4，设备具备公网 IPv6 且网络放行或路由器做了端口映射时互联网上任何人都能访问登录页与接口，并说明访问控制措施）。
- **默认只监听局域网**：外网访问关闭时服务只绑定 `127.0.0.1` 与局域网私有地址（私网 IPv4 / ULA IPv6，过滤虚拟网卡），**不监听 `0.0.0.0` / `[::]`**，局域网访问一切正常（桌面入口 `http://<NAS IP>:58300/` 照旧）；并且对非局域网来源的 TCP 连接直接断开、UDP 局域网发现只应答局域网来源（即使路由器做了端口映射，公网流量也进不来）。开启后按 `--bind` 监听（默认 `[::]:58300` 双栈，含公网 IPv6 / IPv4）。
- **运行时切换**：设置页开关 → `PUT /api/v1/network/settings { externalAccess }`（管理员）即时重绑监听地址，无需重启；失败自动回滚并提示。设置持久化到 `data/net.json` 的 `externalAccess`（旧数据文件缺省即关闭）。
- **安装向导 IPv6 提示**：包内 `wizard/install` 新增安装前提示：设备具备公网 IPv6 且网络放行时服务可能被互联网直接访问、造成服务或数据暴露，并说明访问控制措施（默认关闭外网访问 + 仅局域网监听、自带账号登录鉴权与权限分级、登录失败限流、外网访问需手动开启并二次确认、强密码/HTTPS/按需开启等）。
- **测试**：Rust 单测新增监听目标与局域网来源判定（`netbind`）；新增 `scripts/external_access_test.py`（默认关闭不监听通配地址、开关即时生效、重启持久化、未登录 401 / 非管理员 403、局域网访问正常）。

### 0.3.6 更新记录（2026-12-21）

M1 服务端补齐（P0，客户端接入前置）：

- **中文拼音 / 首字母搜索**：新增 `server/src/pinyin.rs`（`pinyin 0.10` 纯 Rust，仅启用 `plain` 特性），入库时给曲目 / 艺术家 / 专辑生成检索键 `全拼连写 + 空格 + 首字母连写`（「周杰伦」→ `zhoujielun zjl`、「晴天」→ `qingtian qt`、「Lemon Tree」→ `lemontree lt`），写入 `tracks.title_py / artist_py / album_py`、`artists.name_py`、`albums.name_py / artist_py`；旧库首次启动按 `PRAGMA user_version = 4` 一次性回填（幂等）。`GET /api/v1/search` 与 `GET /api/v1/tracks?q=` 每个关键词同时匹配原标题列与检索键，支持中文子串、全拼、首字母、中英混排与空格多词 AND；排序为「整串命中标题 > 首词标题前缀 > 首词拼音前缀 > 最新入库」。
- **搜索接口扩展**：`/api/v1/search` 新增 `type=tracks|albums|artists|all`（缺省 `all`）、`page` / `size` 分页，响应新增 `total: { tracks, albums, artists }`；`/api/v1/tracks` 新增 `q` 关键词过滤。
- **客户端版本检查**：新增公开接口 `GET /api/v1/client/version?platform=tv|pad|car|phone|windows&channel=release`，每次请求实时读 `data_dir/clients.json`（改完即生效，无需重启），返回 `{ platform, channel, available, version, versionCode, url, asset, notes, mandatory, sha256, source }`；未知渠道回落该平台 `release`；**1.0.0 起** `clients.json` 缺失/损坏/无该平台时自动从 GitHub Release `versions.json` 推导条目（`QN_VERSIONS_FALLBACK=off` 可关闭），因此常规发版无需再手工维护 NAS 数据目录里的 `clients.json`（它保留作覆盖版本/强制更新/灰度渠道用）。
- **错误码文档**：`docs/API.md` §0 补全错误码与客户端处理映射表（40000 / 40100 / 40300 / 40400 / 40900 / 42900 / 50000 / 50100 / 50200 / 50300 + 416 Range 越界）。
- 测试：Rust 单测 22+1（新增 `pinyin` 3 项、`db` 迁移回填 1 项）、`network_test.py` 112/112（新增 client/version 9 项）、`smoke_test.py` 71/71（新增拼音搜索 / type / 分页 / tracks?q 20 项）、`accounts_test.py` 53/53。

### 0.3.5 更新记录（2026-12-21）

全量代码梳理后的修复与精简（无新功能、无界面变化）：

- **会话**：`AuthUser` 活跃时间写库节流为同一会话 60 秒最多一次（流转时前端每秒轮询不再每秒写 SQLite）；登录时清理 180 天未活跃会话，每账号最多保留最近活跃的 20 个会话。
- **小爱流转锁拆分**：`xiaomi.rs` 新增锁外网络调用层与 `CAST_OP` 串行闸门——push / pause / resume / stop / volume / live / check / 设备列表 的网络请求不再持有 `st.xiaomi` 状态锁，`snapshot`、`get_media`、占用状态轮询不再被暂停/恢复（数秒）或云端调用阻塞；状态读写只在锁内做瞬时操作。登录/扫码等低频管理流程保持原样。
- **数据库**：`Db::call` 在 tokio 多线程运行时工作线程上改用 `block_in_place` 让出调度线程（运行时自动补线程），同步 SQLite 调用（含等写锁最长 15 秒）不再占住 async 调度线程。
- **ffmpeg 并发上限**：`/transcode`、流转整曲转码、续播片段共用全局闸门（同时最多 2 个 ffmpeg 进程），排队超过 20 秒返回「转码任务繁忙，请稍后重试」（503 / 流转接口 400）；`/transcode` 的 `start` 限制在 24 小时内。
- **续播片段**：`from` 夹到 `[0, 时长)` 并取整到秒，缓存文件数量有界（每首最多「时长秒数」个）。
- **音箱拉流地址**：`public_base` 改为「手动覆盖 > 服务端枚举出的第一个局域网地址 > 127.0.0.1:端口」，不再取请求 Host（外网域名打开页面时音箱绕 NAT 回流不通）与 8.8.8.8 探测；`cast/status` 不再返回 `ffmpeg` 字段。
- **搜索排序**：`ORDER BY` 修正为「标题完全匹配 > 首词标题命中 > 入库时间」，多词搜索排序不再失效。
- **校验**：登录 `deviceId` 截断为 64 个非控制字符；公网地址拒绝 `user@host`、`?`、`#`；`/api/v1/network` 带 `?token=` 也参与公网地址学习。
- **精简**：`session_valid` 统一 token 校验（`health` / `network` / `auth` 三处）；`online.rs` 补全预筛改为单条 JOIN（去掉逐曲 N+1 查询与死代码）；`library.rs` 扫描主流程拆成 `scan_roots / collect_entries / load_existing / parse_entries / write_scan_result / upsert_parsed`，搬家检测查询提到循环外；测试脚本公共工具抽到 `scripts/_testkit.py`；`web/app.js` 的 `bindEvents / initCastSettings / renderSettings` 按职责拆成子函数；根 `README.md` 重写为当前 0.3.x 状态。
- 测试：Rust 单测 18+1、`accounts_test.py` 53/53、`network_test.py` 103/103、`smoke_test.py` 51/51、流转接口 `cast_test.py` 160/160、界面 `ui_test.mjs` 70/70、占用锁 `ui_lock_test.mjs` 13/13、设置页探针 `netui_probe.mjs` 7/7。

### 0.3.4 更新记录（2026-12-21）

- 设置页「歌词、封面与头像」卡片去掉标题旁的说明「公开在线接口：QQ 音乐 / 网易云音乐」。

### 0.3.3 更新记录（2026-12-21）

- **换域名 / 旧域名到期对策：始终记住最近可正常连接的网址**。用户在域名到期、换 DDNS 服务商等情况下换域名后，首次用新域名成功访问并登录（或带有效 token 访问任意接口，含带 token 的 `/api/v1/network`）时：`observedUrl` 立即替换为新域名（`https`/`http` 按实际连接协议），`/api/v1/network` 与 UDP 发现应答里的公网端点随之变为新域名，所有客户端下次刷新即切到新地址。
- 新增 `data/net.json` 字段：`observedSeenAt`（最近一次确认该地址可连通的时间戳，同一地址重复访问写盘节流 5 分钟）、`observedHistory`（最近成功连接过的公网地址历史，最新在前、去重、最多 5 条）。旧域名不再作为端点公布，历史只在登录后的 `GET /api/v1/network/settings`（`learnedSeenAt` / `learnedHistory`）可见，公开接口与页面均不暴露。
- 行为边界：过渡期内两个域名都能连时以「最近一次成功连通的地址」为准；旧域名被他人抢注时客户端应在发 token 前校验 `/api/v1/ping` 的 `serverId`（已写入 `docs/NETWORK.md` §2.9 客户端约定：端点缓存 lastOkAt、连续失败/30 天未成功剔除、以服务端端点列表为准刷新、serverId 不匹配一律不发凭证并删除端点）。
- 测试：`scripts/network_test.py` 103 项（新增换域名 13 项：新域名立即生效、旧域名退历史且不再公布、历史去重/上限 5、带 token 访问 network 学习、未登录不覆盖、切回以最新连通为准、重启保留）；Rust 单测 18+1；`.hallmark/netui_probe.mjs` 7/7。

### 0.3.2 更新记录（2026-12-21）

- **去掉设置页「网络与访问」卡片**（0.3.1 的只读卡片对用户没有任何用处）：设置页不再渲染该卡片，加载设置时也不再请求 `/api/v1/network`、`/api/v1/network/settings`，相关样式一并移除。网络发现、公网地址自动学习、`/api/v1/ping`、`/api/v1/network`、UDP 发现、CORS 等服务端能力全部保留，客户端自动选路不受影响；需要排查时直接访问 `GET /api/v1/network`。
- 测试：`.hallmark/netui_probe.mjs` 7/7（无卡片、无残留 DOM、设置页不再请求网络接口、其它设置卡片正常）；`scripts/network_test.py` 90/90；Rust 单测 18+1。

### 0.3.1 更新记录（2026-12-21）

- **网络地址全自动，不再交给用户设置**：设置页「网络与访问」改为**只读状态卡片**（serverId、显示名、局域网地址、公网地址、局域网发现状态），去掉显示名/公网地址输入框、保存按钮和发现开关。
- **公网地址自动学习**：任何已登录（有效 token / 登录成功）的请求，服务端从 `Host` 头 + 连接协议（TLS→https）识别并记住公网地址（写 `data/net.json` 的 `observedUrl`，`/api/v1/network` 与 UDP 发现应答、`GET /api/v1/network/settings` 的 `learnedPublicUrl` 都带出）。外网客户端用 DDNS 域名成功连上一次（登录一次）即永久记住，之后所有客户端都能同时看到 LAN + 公网端点并自动选路。
- 学习规则（防污染）：未登录请求不参与；只接受公网可见主机（排除 localhost、私网/回环/链路本地/CGNAT IP、无点主机名、`.local/.lan/.home/.internal/.arpa`）；同一域名已学到 https 不会被明文访问降级；已有域名端点时不被裸 IP 覆盖；`x-qn-tls` 由连接层写入并覆盖客户端伪造值。手动 `PUT /api/v1/network/settings` 与 `--public-url` 仍保留为高级覆盖（优先级最高，界面不展示）。
- 测试：`scripts/network_test.py` 90 项（新增自动学习 17 项：未登录不学、已登录学习、伪造 TLS 头无效、私网/裸 IP 不覆盖、普通用户可更新、手动优先、重启保留）、`.hallmark/netui_probe.mjs` 17 项（只读卡片无控件 + 模拟 DDNS 登录学习 + 重开设置页显示「自动记住」）、Rust 单测 18+1。

### 0.3.0 更新记录（2026-12-21）

- **服务端网络发现与多地址选路（为安卓/车机/TV 客户端做准备）**，设计见 [`docs/NETWORK.md`](../docs/NETWORK.md)：
  - 稳定 `serverId`：`data/server_id`（首次启动生成 32 位十六进制，保留数据目录重装不变），客户端用它确认局域网地址与公网地址是同一台服务端。
  - `GET /api/v1/ping`（免登录、约 76 字节、`no-store`）→ `{ ok, serverId, ts }`，客户端测往返时延并核对身份。
  - `GET /api/v1/network`（免登录）→ `serverId / name / version / tls / port / discoverPort / endpoints[]`；端点 = 本机网卡枚举出的局域网地址（`http://<lan-ip>:58300`，过滤回环/链路本地/docker/veth 等虚拟网卡，IPv4 私网在前）+ 设置的公网地址（`https://域名:58300`）。客户端连上任一地址即可拿到全部地址。
  - UDP 局域网发现：默认 UDP `58309`（`--discover-port` / `QN_DISCOVER_PORT`，0 关闭），收到 `QN_DISCOVER_V1` 即单播回服务器信息（≤1200 字节，支持广播与指定 IP 单播）。
  - `GET /api/v1/network/settings`（登录）、`PUT /api/v1/network/settings`（管理员）：显示名、公网地址、局域网发现开关，写入 `data/net.json` 立即生效。启动参数 `--public-url` / `--server-name` 作为默认值。
  - 所有 `/api/*` 响应加 CORS（`ACAO: *`，支持 `Authorization`、`Range`、`If-None-Match`，OPTIONS 预检 204），配合 Bearer token 支持跨地址回退（不依赖 Cookie）。
- 网页设置页（管理员）新增「**网络与访问**」卡片：显示服务端 ID、设置显示名/公网地址、开关局域网自动发现、列出当前公布的局域网/公网地址。
- 客户端选路约定（详见 docs/NETWORK.md）：不靠猜网络类型，并行探测各候选端点的 `/api/v1/ping`（LAN 超时 700ms / WAN 2500ms），校验 serverId 后用「RTT + 公网惩罚 40ms」评分，LAN 可用优先 LAN，失效自动切 WAN，带 30%/5ms 迟滞与 10 秒冷却防抖；Android 在网络回调、回前台、连续失败时重探；鉴权统一用 Bearer token，按 serverId 存 token。

### 0.2.11 更新记录（2026-12-21）

- **支持 HTTPS（与 HTTP 共用 58300 端口）**：服务端按连接首字节自动分流——TLS ClientHello（0x16）走 HTTPS（rustls，TLS 1.3 / HTTP/1.1），其余照常按 HTTP 处理；原来的 `http://` 访问（含飞牛桌面图标入口）完全不受影响。去掉了 `axum::serve`，改用 hyper 单连接服务统一承载两种协议。
- **证书管理**：管理员在网页「设置 → HTTPS 访问」卡片里选择 PEM 证书文件（证书链，fullchain 优先）与私钥文件（`.key`）→ 点「保存并启用 HTTPS」即写入 data 目录（`cert.pem` / `key.pem`，私钥 chmod 600）并立即热生效、无需重启；可在同一卡片「关闭 HTTPS」删除证书。重启后自动加载 data 目录下的 `cert.pem` / `key.pem`。也可用 `--tls-cert` / `--tls-key`（env `QN_TLS_CERT` / `QN_TLS_KEY`）指定路径。
- 新接口：`GET /api/v1/tls/status`（登录，查看是否启用及文件位置）、`PUT /api/v1/tls`（管理员，`{ cert, key }` PEM 文本，校验通过后保存并启用）、`DELETE /api/v1/tls`（管理员，关闭并删除文件）。
- 证书怎么来：从证书服务商（阿里云/腾讯云免费证书等）或 Let's Encrypt（acme.sh、DNS 验证）下载 **Nginx 版 PEM**（`fullchain.pem` + `privkey.pem`）；也可用飞牛「证书管理」里给 `nas.zhutihome.cn` 签发的那张证书导出。

### 0.2.10 更新记录（2026-12-21）

- **服务端改为双栈监听**：`QN_BIND` 默认 `[::]:58300`（Linux/Windows 下同时接受 IPv4 与 IPv6 连接），系统没有 IPv6 时自动退回 `0.0.0.0:58300`。原因：NAS 已做 DMZ，但 `nas.zhutihome.cn` 只有 IPv6（AAAA）解析，之前服务只监听 `0.0.0.0`（IPv4），外网经 IPv6 访问 58300 连不上（同为飞牛应用的 TrackFerry 能通是因为它监听了 IPv6）。
- `cmd/main` 导出 `QN_BIND="[::]:${PORT}"`。外网访问仍是 `http://nas.zhutihome.cn:58300/`（纯 HTTP，无 TLS）。

### 0.2.9 更新记录（2026-12-21）

- **回退 0.2.7 / 0.2.8 的飞牛统一网关接入**（`gatewayPrefix` / `gatewaySocket` / Unix Socket 监听 / 前缀路由 / 相对路径前端 / 诊断接口全部撤销，代码回到 0.2.6 状态），恢复「端口服务」入口：`app/ui/config` 为 `type:"url", protocol:"http", port:"58300", url:"/"`。
- 使用方式：路由器把 TCP **58300** 端口映射到 NAS 的 `192.168.5.6:58300`，外网访问 `http://<你的域名>:58300/`（DDNS 需有 IPv4 A 记录；若只走 IPv6 则无需端口映射，只需 IPv6 防火墙放行 58300）；局域网照旧 `http://192.168.5.6:58300/`。
- 注意：该方式为 HTTP 明文，公网传输账号密码/token 不加密，请使用强密码；后续如需 HTTPS 可给服务加证书参数或前置反代。

### 0.2.8 更新记录（2026-12-21）

- 统一网关前缀改为标准 `gatewayPrefix = "/app/com.qingning.music"`（`app/ui/config` 的 `gatewayPrefix`/`url` 与 `cmd/main` 的 `GW_PREFIX` 同步修改）：0.2.7 试的短前缀 `/app/qingning` 在 NAS 上访问返回网关 404，未被 fnOS 注册（推测 fnOS 要求前缀以 `/app/{appname}` 开头）。
- 新增 `GET /api/v1/gateway/state`（需登录）诊断接口：返回声明的前缀、`gatewaySocket` 路径与实际文件类型（socket/missing/...）、监听结果（ok / bind failed: ...）、经网关转发的请求计数与最后一条路径、TRIM_* 环境变量。

### 0.2.7 更新记录（2026-12-21）

- **接入飞牛 fnOS 统一网关，支持用 NAS 访问域名（DDNS / 门户 HTTPS）打开青柠音乐**。此前入口是「端口服务」（`type:url, protocol:http, port:58300`）：从 `https://nas.zhutihome.cn:5667` 门户点图标会拼出 `http://nas.zhutihome.cn:58300/`，外网既没放行该端口、应用也只讲明文 HTTP（TLS 握手失败），所以打不开。
- `app/ui/config` 改为统一网关入口：`gatewayPrefix: "/app/qingning"`、`gatewaySocket: "app.sock"`、`url: "/app/qingning"`、`protocol: ""`（`port` 在网关模式下被忽略）；包名 `com.qingning.music` 保持不变。前缀用短名 `/app/qingning`（不含点号；网关按应用声明的前缀注册路由——注意这偏离文档推荐的 `/app/{appname}`，若某版本 fnOS 校验前缀必须等于 appname，改 `app/ui/config` 与 `cmd/main` 的 `GW_PREFIX` 为标准前缀即可）。
- 服务端新增 `--gateway-socket`（`QN_GATEWAY_SOCKET`）与 `--gateway-prefix`（`QN_GATEWAY_PREFIX`）：除 TCP 58300 外额外监听 `${TRIM_APPDEST}/app.sock`（chmod 666），用 `Router::nest` 把 `/app/qingning/...` 剥前缀后复用全部路由（`/app/qingning` 与 `/app/qingning/` 都给首页）；首页渲染时按访问方式注入 `<base href="/app/qingning/">`（局域网直连保持 `/`）。
- 前端资源与 API 全部改为相对基路径：`index.html` 增加 `<base id="qnBase" href="/">`、资源引用去前导斜杠，`style.css` 字体改相对 `fonts/...`，`app.js` 的 `api()/coverUrl()/streamUrl()/transcodeUrl()` 统一 `relUrl()` 去前导斜杠——同一份前端既能跑在独立端口根路径，也能跑在网关子路径下。
- `cmd/main` 启动时传 `QN_GATEWAY_PREFIX=/app/qingning`、`QN_GATEWAY_SOCKET=${TRIM_APPDEST}/app.sock`，启动前/停止后清理旧 socket。
- 网关自身会校验 NAS 登录态并注入 `X-Trim-Userid / X-Trim-Isadmin / X-Trim-Username`；青柠音乐自己的账号登录照旧。

### 0.2.6 更新记录（2026-12-21）

- **修复小爱流转「暂停后再点播放」网页进度不动、歌词卡住**。原因有两层：① 恢复播放时旧逻辑只要音箱状态报 `status=1`（播放中）就认为恢复成功，但部分型号（软暂停后忽略 `play`）状态仍报播放、位置却冻结在暂停点；② 前端同步轮询读到「位置没变」仍把进度锚点重置回该位置，于是进度条和歌词每轮都被拉回暂停点。
- 服务端 `POST /api/v1/cast/resume`：发 `play` 后隔 1.1 秒再探测一次，**位置真的前进（或超过 `pausedMs`）才算恢复**；不回报位置的型号才只信状态。位置冻结时先把旧流停干净（`pause+stop`），再按暂停位置带 `from=<pausedMs>` 重推续播片段；正常恢复不再多余重推。
- 服务端 `/cast/live` 归一化：`offsetMs>0` 时若换算后的位置超过续播片段长度（重推前旧流的绝对位置残留），按重推后的经过时间估算，避免位置瞬间翻倍；`resume` 返回前对刚重推的结果也做了同样保护。
- 前端进度锚定（`castApplyLive`）：只在音箱回报的位置**有变化**时重新对齐，且只忽略 2~10 秒内的小幅回退抖动；回报与上一轮相同（回报滞后或冻结）时保持本地时钟推进——进度条与歌词不会再被拽回暂停点；暂停/继续响应里也记录当前回报位置作为锚点。
- 测试：接口 160/160（新增正常自动前进只发 play 不重推、位置冻结的「假恢复」被识别为停流+带偏移重推、旧流残留位置保护、片段相对位置换算）；界面 70/70（新增暂停进度停住、恢复后重推自暂停位置、进度持续前进不回弹、歌词高亮跟随前进）；占用锁界面 13/13 回归通过。

### 0.2.5 更新记录（2026-12-21）

- **真机暂停/恢复可靠化**（对齐 trackferry 的实机经验）：`POST /api/v1/cast/pause` 改为三层确认——① 发 pause 等 350ms，状态已非播放中即成功；② 仍回报播放、但位置「暂停前先动过、随后 800ms 不动」→ 记 `softPaused`（假暂停），`/cast/live` 归一化回报「已暂停」；③ 两次都不听话 → 连发 `pause+stop` 把流停掉并记 `halted` + `pausedMs`，`/cast/live` 仍回报「已暂停在 pausedMs」。前端暂停态不再被音箱回报的 `status=1` 弹回「播放中」。
- **恢复播放（断点续播）**：正常暂停发 `player_play_operation("play")` 并确认；`halted` 或 play 没生效时，按暂停位置重推 `…/cast/audio/<token>?from=<pausedMs>`——拉流接口新增 `from` 偏移支持：mp3/flac 用 ffmpeg 流拷贝秒出片段（`cast_cache/resume_*`），无损转码目标用 FLAC，m4a 等转 MP3 192k；同时记录 `offsetMs`，live 把片段内位置换算成整曲绝对位置，前端进度/歌词/自动续播仍按整首计。恢复后重置 `startedAt`，避免长暂停后误判播完。
- **静音按型号下限判定**：新增各型号「设 0 后实际落到的最低音量」表（L17A≈1、S12/LX01≈2、OH2≈5、OH2P≈6、LX06≈7、LX5A≈13，未知型号 12），`/api/v1/cast/status` 返回 `volumeFloor`；前端静音判断改为「音量 ≤ 下限即已静音」，记住静音前音量（至少高于下限一档），解除时恢复——设 0 后音箱回报 1/5 不再让静音图标和滑杆弹回。
- 顺带：`/cast/live` 在 `halted` 后若发现音箱在播 `audio_id` 为空的其它内容，会返回 `isOurs=false`（按被占用处理，自动切回本机）。
- 测试：接口 147/147（新增假暂停、无视暂停→停流→带 `from` 续播→片段拉流、二次暂停偏移不重复、停流后被占用、`volumeFloor` 与静音回报）；界面 64/64（新增假暂停不回弹、无视暂停停流续播、下限静音保持/恢复）；占用锁界面 13/13 回归通过。

### 0.2.4 更新记录（2026-12-21）

- **小爱音箱推送占用锁**（多人共用 NAS 时防止互相抢音箱）：推送成功后调用者成为占用者（记录 `user_id` + 昵称）；占用期间其他用户的流转按钮在首页右栏与播放页都**置灰锁定**（`aria-disabled`，悬停/点击提示「小爱音箱正由「XXX」推送，结束后才能再推」），且服务端拒绝其推送（409）、暂停/继续/停止/音量（403）。占用者本人（含同账号另一标签页）不受限。
- 释放时机：占用者再点按钮取消推送、退出登录、管理员强制结束、账号被删除，或占用者页面心跳（流转模式下 `/cast/live` 轮询）超过 90 秒未更新且当前曲预计结束 + 60 秒宽限已过；他人尝试推送时若发现心跳过期会实时探测音箱，确认已空闲则自动回收。
- 管理员入口：设置 → 小爱音箱卡片显示「小爱音箱使用中」占用行（谁在用 + 说明），非本人占用时出现「**强制结束占用**」按钮（二次确认）；结束后对方页面在约 1 秒内收到会话失效并自动切回本机播放。
- 所有登录用户每 ~3 秒轻量轮询 `GET /api/v1/cast/status`（本地快照，不访问小米云端；切回前台/窗口聚焦立即刷新）来同步占用状态；`castLock: { busy, mine, name, sinceMs, canForce }` 也随之写入接口文档。

### 0.2.3 更新记录（2026-12-20）

- **小爱流转改为「播放器跟随音箱」的同步模式**：点气泡里的音箱推送后，本机 `<audio>` 暂停不出声，但播放器状态延续——曲目、进度条、时间、歌词高亮、播放/暂停图标、音量滑杆全部按小爱音箱的真实状态与进度同步（`GET /api/v1/cast/live` 约每 1 秒轮询，进度在两次轮询之间按本地时钟平滑推进）。
- 流转模式下所有播放操作都发给音箱：播放/暂停（`/cast/pause|resume`）、上一首/下一首（按列表/单曲/随机模式重新推流；播放超过 3 秒按上一首 = 从头重放当前曲）、音量滑杆与静音（`/cast/volume`，本机音量偏好保持不变）、点歌/播放全部/漫游、键盘空格与媒体键；进度条在流转模式下暂不支持拖动。
- 自动续播：当前曲播完（按 `lastCast.startedAt+durationMs` 或音箱回报位置到结尾判定）按播放模式自动推下一首（单曲循环重放本曲、列表下一首、随机下一首；队列只有一首时同本机逻辑切整库漫游随机）。
- 取消推送 = 再点一下流转按钮：停止小爱（pause+stop×2）、清空流转会话，本机从音箱当前进度接着播放并恢复本机音量显示；若小爱被语音/其它内容占用或云端连续失败 4 次，自动退出流转并把本机接回来。
- 流转按钮交互简化：未推送时只弹出「音箱图标 + 名称」小气泡，点一下即推送；推送中按钮亮红点并在首页正在播放卡/播放页显示「小爱播放中 · 客厅小爱」标记。旧的流转大面板与其中控件已移除。
- 刷新/重新登录后自动接管仍在进行的流转（`localStorage qn_cast_<uid>` 记录本次推流令牌，并用实时状态确认）；退出登录时停止小爱播放并退出流转。
- 服务端：`status_inner` 把「暂停且 audio_id 为空但有 lastCast」的 `player_play_url` 型号也识别为我们的流（isOurs），其余接口不变。

### 0.2.2 更新记录（2026-12-20）

- **小爱音箱支持米家 App 扫码登录**（参考 trackferry 的二维码登录协议）：设置页「小爱音箱」未绑定时默认展示登录二维码——后端 `POST /api/v1/cast/qr` 用 `sid=mijia` 取 `_sign/qs/callback` → `/longPolling/loginUrl` 拿官方二维码图（PNG base64）、`loginUrl`、`lp`（长轮询地址）与有效期（通常 300 秒）；前端显示二维码与倒计时、过期遮罩与「刷新二维码」；`POST /api/v1/cast/qr/poll` 对 `lp` 长轮询（最长约 15 秒），手机米家确认后拿到 `passToken/userId` → 换 `micoapi` 的 `serviceToken` → 自动选在线 L17A → `loginMode="qr"`。扫码绑定不保存账号密码，过期后靠 `passToken` 静默续期。
- 账号密码登录保留为备选：设置页「改用密码登录」展开原表单（图形验证码 / 二次验证流程不变）。
- 新增 `GET /api/v1/cast/qr`（恢复同一张未过期二维码，页面重渲染不换码）与 `DELETE /api/v1/cast/qr`（放弃扫码会话）；`GET /api/v1/cast/status` 增加 `loginMode`，扫码账号显示为「米家扫码 12****78」。
- 二次验证与扫码登录共用同一个 `exchange_pass_token` 换令牌实现。

### 0.2.1 更新记录（2026-12-20）

- 修复小米账号「二次验证」卡住：真机上小米要求打开它下发的验证页面并点「获取验证码」后短信/邮件才会发出。`POST /api/v1/cast/account`、`POST /api/v1/cast/captcha` 返回 `verify` 时新增 `verifyUrl`（绝对 http(s) 地址）；设置页「小爱音箱」二次验证区显示三步提示与「打开小米验证页面 ↗」按钮（新标签页打开），再把收到的验证码填回青柠。
- 二次验证通过后账号密码一并落盘（此前该路径只写了会话文件，服务重启后 `configured` 会变回 false）。
- 图形验证码提交失败不再清空暂存密码，会话过期前可继续重试。

### 0.2.0 更新记录（2026-12-20）

- **小爱音箱流转**（内置，不依赖 Node / 小爱点歌台进程）：小米账号登录（密码 + 图形验证码 + 短信/邮箱二次验证；`data_dir/xiaomi.json` 存账号与目标设备、`xiaomi-session.json` 存会话，权限 0600，密码不下发浏览器）、Mina UBus 推流/状态/暂停/继续/停止/音量、短效拉流地址 `/api/v1/cast/audio/<token>`（mp3/flac/m4a(AAC) 直通，ALAC/APE/WAV 转 FLAC，其余转 MP3 192k，`data_dir/cast_cache/` 缓存上限 1.5GB/400 首）。Web 端右栏与播放页的流转按钮打开「流转到小爱音箱」弹层；管理员设置页「小爱音箱」卡片完成账号绑定 / 验证码 / 选择音箱 / 访问地址。
- 端口/数据目录/权限不变；**若服务端使用 ffmpeg 转码**（ALAC 等转 FLAC/MP3）需系统 PATH 有 ffmpeg（`cmd/main` 自动探测并写入 `QN_FFMPEG`）；直通格式（mp3/flac/m4a-AAC）无需 ffmpeg。

### 0.1.22 更新记录（2026-12-20）

- 视图代次守卫（`state.navSeq`）：`setView` 每切一次菜单 +1，首页/全部歌曲/收藏/最近播放/专辑/艺术家/设置各加载函数与搜索、专辑详情、艺术家详情在 `await` 返回后检查代次，过期结果直接丢弃（含提示、缓存写入、定时器），解决慢请求晚到把新页面覆盖回去的问题。
- 在线补全取消：`spawn_enrich` 遇到取消返回独立状态 `cancelled`、消息「已取消在线补全」；设置页文案与 `watchEnrich` 对应显示/提示，不再显示成「上次补全失败：在线补全失败：已取消」。
- 扫描状态轮询加 `clearTimeout(state.scanTimer)` 防多条定时器叠加。
- `gc_covers` 只清理 `created_at` 早于 1 小时前的孤儿封面，避免与在线补全并发时误删「刚写入 covers 表、尚未挂到曲目/艺术家」的封面。
- 合并重复的 `visibilitychange` 监听（隐藏时停轮播并保存播放进度）。

### 0.1.21 更新记录（2026-12-20）

- 播放续播：队列/当前曲/播放模式/进度按账号存 localStorage（超大队列自动降级只存当前曲），刷新或重新登录后恢复并停在原进度；切歌、暂停、翻页/隐藏时自动保存。
- 队列抽屉虚拟滚动：固定行高 60px，只渲染可视窗口上下缓冲，漫游整库 3594 首不再一次生成几千个 DOM 节点。
- 搜索与艺术家：`/search` 的艺术家条件同时匹配 `track_artists` 关联曲目的原始 `artist_name`（搜「张学友/周慧敏」返回张学友、周慧敏）；搜索页与艺术家详情页在后台补到头像后自动轮询刷新；`/artists/{id}/tracks` 单页上限 500→5000，`/tracks` size 上限 500→5000。
- 数据层：新增 `track_plays(track_id, plays)` 计数表（迁移 v3 从 `play_history` 回填），`sort=plays,desc` 直接读计数；`add_history` 事务累加计数并把每账号历史裁剪到最近 500 条；删除账号时扣回其计数。`Db` 改为多连接池（最多保留 4 条空闲连接，WAL 读并发，busy_timeout 15s）。扫描写库后回收未被引用的封面原图/缩略图/行。
- HTTP：只读 JSON 接口加 `ETag` + `Cache-Control: no-cache` + `Vary`，带 `If-None-Match` 命中返回 304（gzip 压缩仍由 CompressionLayer 负责）；`/health` 未登录时不返回 `musicDirs`；登录同一用户名 5 分钟内连续失败 8 次返回 429 限流；`artist_inflight` 防并发重复抓同一艺术家头像。
- 播放体验：预加载下一首元数据；mediaSession 增加 seekbackward/seekforward/seekto 与进度状态；全局快捷键空格播放/暂停、←/→ 快退/快进 5 秒（输入框/按钮聚焦不抢键）。
- 清理：删除未使用的 `--public-base` / `QN_PUBLIC_BASE` / `/health.publicBase`。

### 0.1.20 更新记录（2026-12-20）

- 专辑页不再只显示前 300 张：`loadAlbums(more)` 每页 300 条分页，「加载更多」继续追加并显示剩余数量；切回已浏览的专辑页时按已加载页数后台静默刷新；翻页失败自动回退页码并恢复按钮。
- 非管理员界面统一：`applyUserChip()` 隐藏 `#scanBtn` 与用户菜单的「扫描曲库」，不再出现点击 403 的入口。
- 在线补全开关一致性：`enrich_track_now`、`run_enrich` 曲目/艺术家循环都检查 `online_enabled()`，关闭开关后不再发任何在线请求；`watchEnrich` 完成提示/刷新条件计入 `avatars`；搜索返回艺术家时也会调用 `spawn_artist_enrich` 后台补头像。
- 清理 `resetPlayerUi` 中不存在的 `npcShuffle` 死引用。

### 0.1.19 更新记录（2026-12-20）

- 飞牛应用包名（`manifest.appname`）由 `qingningmusic` 改为 **`com.qingning.music`**，桌面入口 ID 同步改为 `com.qingning.music.Application`（`desktop_applaunchname` 与 `app/ui/config` 一致），打包产物改名 `com.qingning.music_<version>_x86.fpk`。
- 运行用户/组（`config/privilege`）与 data-share 名（`config/resource`）保持 `qingningmusic` 不变：Linux 用户名不合法字符问题规避，且重装后共享目录 `/vol1/@appshare/qingningmusic` 里的曲库数据库、账号、收藏、历史、封面缓存继续沿用；日志/包变量目录变为 `/vol1/@appdata/com.qingning.music/`。
- 升级注意：与旧包名不同不能覆盖升级，需卸载旧 `qingningmusic` 包（保留数据）后手动安装新包，并在应用设置里重新授权音乐目录。

### 0.1.18 更新记录（2026-12-20）

- `nextTrack()`：当 `state.queue.length <= 1` 且当前模式不是单曲循环（`one`）时，自动调用 `roamPlay(true)`——从整库拉取曲目打乱为新队列并切到随机播放（优先把当前曲换出队首）继续播放；`roamPlay(auto)` 返回是否成功，`auto=true` 时提示「播放列表只有一首歌，已自动切换为随机播放」。播放结束（`ended`）与手动点下一首都生效；单曲循环模式下行为不变。

### 0.1.17 更新记录（2026-12-20）

- 右栏「正在播放」卡的播放模式按钮 `#npcRepeat` 改为三态循环（与播放页 `#plMode` 共用 `cyclePlayMode`）：列表循环 → 单曲循环 → 随机播放，图标/提示/`aria-pressed` 随模式同步；启动时调用 `setPlayMode` 统一初始 UI。
- 首页「漫游播放」调用 `setPlayMode('shuffle')` 后，右栏与播放页按钮立即显示随机播放（交叉箭头）。
- 登录页副文案改为：飞牛 NAS 专属个人音乐平台，你的私人曲库，打开就能听。

### 0.1.16 更新记录（2026-12-20）

- **艺术家拆分（多对多）**：新增 `track_artists(track_id, artist_id, position)` 表与索引；扫描入库与老库迁移（`PRAGMA user_version` 0→2）都会按 `tidy::split_artists()` 把 `artist_name` 拆成多位独立艺术家：默认按 `/ ／ × ✕ & ＆ 、 ; ； , ，` 和 `feat./ft./featuring/with` 拆，括号内不拆；白名单保护 `AC/DC`、`Tyler, The Creator`、`Bob Marley & The Wailers`、`Earth, Wind & Fire` 等（支持前缀保护，如 `Tyler, The Creator & Kali Uchis`）；`Various Artists` 归为群星、`未知歌手` 原样不拆。
- `tracks.artist_name` 与专辑署名仍保留原文（列表/播放页/队列显示不变）；`tracks.artist_id` 指向第一位主艺术家；艺术家列表、艺术家详情、艺术家曲目、搜索、曲库统计、待补头像列表全部改走 `track_artists` 关联，合唱曲目计入每位参与者。
- 迁移后自动清理不再被引用的旧联合艺术家实体；拆出的新艺术家同样会进入后台头像自动获取队列。

### 0.1.15 更新记录（2026-12-20）

- 登录页主标题 `#loginTitle` 由静态改为按浏览器本地时间换词：清晨（5:00–10:59）、午后（11:00–17:59）、晚上（18:00–22:59）、深夜（23:00–4:59），结构保持「自己的曲库，<时段>慢慢听。」，每次显示登录页时刷新。
- 登录页副文案重写：把存在 NAS 里的歌收进一个曲库——无损原声、专辑封面、滚动歌词和你的收藏，打开浏览器就能接着听。

### 0.1.14 更新记录（2026-12-20）

- 右栏「正在播放」卡片的圆形封面与进度环 `#npRingWrap` 改为可点击入口：点击（或聚焦后 Enter/空格）进入播放页，悬停封面轻微放大，带手型光标与焦点环。
- 修复播放队列抽屉里当前播放歌曲左侧序号空白：当前曲原本应显示跳动条，但 `.q-item .bars` 未设 `display:flex`，内部 `<i>` 是行内元素宽高不生效；补上后跳动条正常显示。

### 0.1.13 更新记录（2026-12-20）

- **切换菜单不再干等**：前端为 首页 / 全部歌曲 / 专辑 / 艺术家 / 收藏 / 最近播放 增加视图快照缓存（`state.viewCache`）——切回看过的菜单立即显示上次画面，同时后台静默请求新数据并替换；刷新失败保留缓存画面。登录切换账号、扫描完成时清空缓存。
- **后端慢查询重写**（大曲库收益明显）：
  - `GET /api/v1/library/stats`：由 5 条查询（含对 2000+ 专辑、1200+ 艺术家的逐行 `EXISTS` 探测）改为对 `tracks` 的单次扫描（`COUNT(*)`、`SUM`、`COUNT(DISTINCT album_id/artist_id)`）。
  - `GET /api/v1/albums`：先在 `tracks` 上按 `album_id` 聚合（`GROUP BY`）再连接 `albums`，总数改 `IN (SELECT album_id ...)`。
  - `GET /api/v1/artists` 与待补头像列表：同样改为 `tracks` 按 `artist_id` 聚合后连接，去掉每位艺术家的两个相关子查询。
- **艺术家头像补全降负载**：图片合法性校验改为 `ImageReader::into_dimensions` 只读取宽高（不整图解码），后台补全上千位艺术家时 CPU 占用大幅下降。

### 0.1.12 更新记录（2026-12-20）

- **艺术家头像自动获取**：`artists` 表新增 `avatar_id`（指向 covers 表）与 `avatar_done`（已尝试标记），老库启动自动补列。后端在打开「艺术家」页（`GET /api/v1/artists`）或执行「立即补全」时，对还没头像的艺术家在后台逐个请求公开接口：QQ 音乐搜索建议的歌手 `pic`（换 300×300）与网易云歌手搜索 `picUrl`（`?param=300y300`），只用**名字完全一致**的候选；下载后存入本地封面库缓存，无需浏览器直连外网。页面加载后 2.5 秒静默刷新（最多 4 次）直到头像出现；新增 `GET /api/v1/artists/{id}` 供详情页显示圆形头像。补全状态新增 `avatars` 计数。
- **安装包签名**：`scripts/build-fnos.sh` 支持飞牛开发者证书签名（默认读 `.toolchain/certs/developer.crt` + `developer.key`，可用 `QN_CERT`/`QN_KEY` 覆盖，`--nosign` 跳过）；证书与私钥不入库。

### 0.1.11 更新记录（2026-12-20）

- 首页曲库列表默认视图由「最近添加」改为**「全部歌曲」**，按播放次数倒序排列：后端 `/api/v1/tracks` 新增 `sort=plays,desc`（统计 `play_history` 全库播放次数，同次数按入库时间倒序；并给 `play_history.track_id` 加索引）；副标题显示「共 N 首 · 按播放次数」。
- 「全部歌曲」页（侧栏/首页「全部 >」进入）同步改为按播放次数排序，标题统一为「全部歌曲」。
- 「最近添加 / 无损音质 / 收藏 / 流派」筛选保持原逻辑不变。

### 0.1.10 更新记录（2026-12-20）

- 左侧「我的专辑」改为**当前账号最近听过的专辑**：读 `/api/v1/history?limit=100`（最近播放在前），按专辑去重取前 5 张，切歌时自动刷新（当前专辑已在第一位则不重复请求）；新账号无播放历史时回退到 `/api/v1/albums?size=5` 最近入库的 5 张；标题「我的专辑」变为可点击，进入完整专辑页。

### 0.1.9 更新记录（2026-12-20）

- 飞牛应用图标按官方《图标》规范重做：`ICON.PNG`(64) / `ICON_256.PNG`(256) 与入口 `icon_64.png` / `icon_256.png` 统一为 **圆角矩形风格**（红色渐变圆角方底 + 居中白色音符，圆角 25% 对齐官方示例，四角透明、主体满铺，64px 清晰可辨）。
- 首页右栏「正在播放」卡的播放列表按钮 `#npcQueue`：改为在首页直接拉出队列抽屉（原地展开、点遮罩或 Esc 关闭、点队列项直接切歌），不再跳转播放页；进播放页仍用卡片右上角的展开按钮。

### 0.1.8 更新记录（2026-12-20）

- 设置页按角色精简：**非管理员只看到「账号」（自己的头像、昵称、退出登录）与「关于」两张卡片**；播放偏好（音量/自动转码/码率）、曲库（目录管理/扫描/统计）、歌词与封面补全、小爱音箱占位只对管理员显示，非管理员也不再请求这些接口。服务端写接口原本就限管理员，无需改动。

### 0.1.7 更新记录（2026-12-20）

- 播放页：唱臂枢轴再往外移，摆臂从歌曲开始（外圈）到结束（贴纸边缘）完整摆动，切歌回到原点；封面与歌词两栏之间间距加大（40→64px）；确认封面中心无打孔（0.1.6 已去掉右栏与播放页的孔）。
- 右栏「正在播放」卡片控件新增「播放列表」按钮（静音与小爱流转之间），点击打开播放页并拉出队列抽屉。
- 账号层级：最早创建的账号自动成为「最高权限管理员」（`is_owner`，老库启动时自动识别最早账号）；其他后设置的管理员不能更改/删除最高权限管理员，也不能互相更改/删除或新增管理员（只能管理普通用户）；最高权限管理员不可被任何人更改或注销，自己也不能注销/降级自己。

### 0.1.6 更新记录（2026-12-20）

- **多账号系统**：管理员可在「设置 → 账号 → 账号管理」新增账号（用户名、昵称、初始密码、是否管理员），并可设为/取消管理员、重置密码、删除账号；非管理员看不到账号管理入口，服务端接口也仅管理员可调用。所有用户可在「设置 → 账号」修改自己的昵称与头像（160×160 压缩后存库）。曲库全员共享，收藏、播放记录与首页「为你推荐」按账号分开保存。老数据库启动时自动补 `display_name` / `avatar` 列，无需手动迁移。
- **右栏「正在播放」唱片去掉中心打孔**（封面完整显示）；播放页黑胶唱片中心的小孔也一并去掉。

### 0.1.5 更新记录（2026-12-20）

- **歌词与封面自动获取**：服务端内置在线补全（QQ 音乐 / 网易云音乐公开接口，免登录、无需 Key），扫描完成后 / 服务启动时 / 播放时自动补齐缺失的歌词（LRC）与专辑封面；设置页新增「歌词与封面」卡片（自动获取开关、补全状态与进度条、立即补全 / 停止补全）。NAS 需要能访问外网（`c.y.qq.com`、`u.y.qq.com`、`y.gtimg.cn`、`music.163.com`）；离线环境下自动跳过，不影响本地 `.lrc` 与内嵌封面。
- **歌曲信息整理（ROOMusic 规则）**：扫描入库前统一清洗标签——乱码修复、格式/码率噪声、曲名编号与括号噪声、`feat.` 嘉宾补进艺人、多艺人规范化、合辑占位统一「群星」、专辑碟号剥离、文件名与目录名兜底推断（升级后重新扫描一次即可让整理规则对已有曲库生效）。
- **播放页改版**：左侧旋转黑胶唱片（中心显示封面）+ 唱臂随进度缓慢摆动、切歌回原点；右侧滚动歌词；去掉「正在播放」眉标；播放控件的格式胶囊只保留格式标签，并新增「流转小爱音箱」占位按钮；顶栏去掉与播放卡片重复的展开按钮。

### 0.1.4 更新记录（2026-12-20）

- 「设置 → 曲库」新增：**添加文件夹**（输入服务端绝对路径 + 回车/点按钮，校验路径存在、可读、不重复；1.0.8 起仅允许添加「可访问文件」已授权目录及其子目录，系统目录 / 未授权路径会被拒绝）与**逐项移除**（×），保存到 data-share 下的 `settings.json`，即时生效并自动重新扫描，不用重启应用；添加时若提示「应用没有权限读取这个目录」或「不在已授权的存储目录内」，需先在「可访问文件」里授权该目录或它的上级。
- 修复首页「继续聆听」卡片标题被裁切（flex 压缩 + 行高不足）。

### 0.1.2 更新记录（2026-12-20）

- 扫描引擎补齐进度与可观测性：`/api/v1/library/status` 增加 `stage`（walk/parse/write）、`toParse`、`current`，`totalFound` / `processed` 在扫描过程中实时增长；设置页「同步状态」显示分阶段进度文字 + 进度条 +「停止扫描」按钮（新增 `POST /api/v1/library/scan/cancel`，状态变 `cancelled`），左栏底部同步状态也显示实时进度。
- 扫描线程用 `catch_unwind` 包住：解析库 panic 也会把状态收尾为失败而不是永远停在「扫描中」；ffprobe 兜底解析加 15 秒超时。
- 排查提示：如果一直停在「正在遍历目录，已发现 0 个」，说明授权目录里没有音频文件或目录不可读，去「可访问文件」确认路径；解析很慢时可在设置页点「停止扫描」后缩小音乐目录重试。

### 0.1.1 修复记录（2026-12-20）

- **修复打开出问题**：入口从 `type: iframe`（嵌入飞牛桌面窗口）改为 `type: url`、`protocol: http`、`port: 58300`、`url: "/"`，按官方文档在**新浏览器标签页**打开应用端口，不再经过飞牛网关/iframe，避免 HTTPS 桌面内嵌 http 端口被拦或前缀路径导致静态资源 404。
- 入口配置是安装时固化到应用中心数据库的：**必须卸载旧包再装 0.1.1**。

### 0.1.0 修复记录（2026-12-20 首次真机测试后）

- **修复「无法启用：服务端启动后立即退出」**：根因是未授权任何音乐目录时 `QN_MUSIC_DIRS=""` 传给了服务端，clap 把空值当成「有参数但缺值」直接报错退出。现在 `cmd/main` 只在授权目录非空时才导出 `QN_MUSIC_DIRS`，服务端也在 `Config::parse` 前把空的 `QN_MUSIC_DIRS` 当作未设置处理（双保险）。
- `fail()` 会把日志最后 8 行一起写进应用中心弹窗，后续排错不用再翻日志；启动前先跑一次 `qingning-music --version` 自检可执行性；数据目录/程序目录均带自动回退；启动用子 shell + `trap '' HUP` + `exec` 直接拉起（不依赖 `nohup`），并在脚本开头补齐 PATH。

## 已知限制

- ARM64 包（`QingNingMusic_<版本>_arm.fpk`，`platform = arm`，aarch64）与 x86 包功能一致，但**尚未在 ARM 真机上验证**（交叉编译产物只做了 ELF / 打包结构校验）；ARM 设备安装前请确认机型是 aarch64（RK3588 / RK3568 等）。非 ARM 设备不要装 arm 包（应用中心会按 `platform` 拒装，手动安装也不行）。
- 转码依赖设备上的 ffmpeg（`ffmpeg` / `ffprobe`，x86 fnOS 系统自带）；ARM 设备上若系统没有 ffmpeg 且未自行安装，设置页「关于」显示「未启用」，仅影响直放不支持的格式、服务端转码与小爱流转转码（无损直放不受影响）。
- 应用内在线补全（歌词 / 封面 / 头像）需要 NAS 能访问外网（`c.y.qq.com`、`u.y.qq.com`、`y.gtimg.cn`、`music.163.com`）；离线环境下自动跳过，不影响本地 `.lrc` 与内嵌封面。
- 应用中心「手动安装」入口默认关闭；如界面没有入口，SSH 登录 NAS 执行一次 `appcenter-cli manual-install enable`。
