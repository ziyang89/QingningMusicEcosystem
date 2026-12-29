# 青柠音乐生态版 · 路线图与实施计划

> 更新：2026-12-29 · 当前已发布版本：服务端 **1.0.11** / Windows **1.0.6** / Android 手机·平板 **2.0.9**、TV 兼容版 **2.0.6**、TV·车机 **2.0.5**（最新 Release `v2026.12.29-4`）；修复批次待发布：服务端 **1.0.12** / Windows **1.0.7** / 手机·平板 **2.1.0**
> 目标：把「青柠音乐生态版」从**服务端 + Web 端 + 小爱音箱流转**扩展成完整的多端音乐生态（服务端 + Web + Windows + Android 手机 / 平板 / TV / TV 兼容版 / 车机）。
> 状态：M0–M6 全部完成（1.0.0 已于 2026-12-25 发布），后续进入 **M7 持续迭代**。

---

## 0. 现状基线（历史快照：已完成，v0.3.6；最新状态见 §M7 与 `docs/CHANGELOG.md`）

| 模块 | 状态 | 关键能力 |
| --- | --- | --- |
| 服务端 `server/`（Rust / axum） | ✅ 0.3.6 | 曲库扫描（Lofty + ffprobe 兜底）、标签整理、稳定 ID、搬家/缺失对账、目录热增删；曲目/专辑/艺术家/搜索/收藏/历史/歌词/封面/转码（mp3/flac/aac/opus）/封面缩略图；多账号与权限（最高管理员/管理员/普通用户）、登录限流、会话节流与清理；歌词/封面/头像在线补全（QQ 音乐 / 网易云）；HTTPS 同端口（HTTP/HTTPS 自动识别、证书上传热生效）；小爱音箱流转（密码 + 米家扫码登录、播放/暂停/继续/音量同步、占用锁、暂停容错）；网络发现（`serverId`、`/api/v1/ping`、`/api/v1/network`、UDP 58309、CORS、公网地址自动学习/换域名） |
| Web 端 `web/` | ✅ | 三栏布局、Bento 首页、全部歌曲/专辑/艺术家/收藏/最近播放/搜索、全屏播放页（歌词/队列/信息）、列表/单曲/随机、流转弹层、设置页（账号/播放/曲库/补全/小爱/HTTPS） |
| 飞牛包 `fnos/` | ✅ | `com.qingning.music` x86_64 `.fpk`（musl 静态二进制，开发者证书签名），数据目录 `qingningmusic` |
| 文档 | ✅ | `docs/API.md`（接口契约）、`docs/NETWORK.md`（客户端选路规范与伪代码）、`fnos/README.md`（逐版本更新记录） |
| 测试 | ✅ | Rust 单测 18+1；`smoke_test.py` 51、`accounts_test.py` 53、`network_test.py` 103；流转接口 160、界面 70、占用锁 13、设置页探针 7 |
| 客户端 | ⏳ 进行中 | **TV 1.8.2 / 平板 1.0.10 / 车机 0.9.31 三端已接入 `qn-client`**（单后端 = 青柠服务端，多地址选路 + 端点缓存；已移除飞牛 NAS 双后端；平板 1.0.5–1.0.10 **小爱音箱流转**完善：弹窗音量滑块、胶囊只图标、弹窗按小米「音频输出」样式 + 柔光白玻璃蒙皮（本机/小爱设备列表、点即切换、本机/小爱音量条）、设置页胶囊改白色蒙皮；车机 0.9.31 同套接入并回归方向盘媒体键 / 驾驶模式 / 通知栏元数据；`dist/FnMusicTV-1.8.2-release.apk`、`dist/FnMusicHD-1.0.10-release.apk`、`dist/FnMusicCar-0.9.31-release.apk`，HK1 Box / 平板 / 平板模拟车机屏实测通过） |

**明确不做**：HLS 转码会话（客户端统一走 `/api/v1/transcode/{id}` progressive 直链 + `Range` 原始流）；不依赖 Cookie（统一 `Authorization: Bearer`，媒体由客户端拦截器/`?token=` 附带）。

---

## 1. 当前架构（2026-12-27）

```
                    ┌──────────────────────────────────────────────┐
                    │  青柠音乐服务端（Rust，axum + SQLite）58300    │
                    │  /api/v1 · Bearer · 选路 · 转码 · 歌词/封面补全 │
                    │  小爱流转 · 扫码登录 · 内置 Web 端（PWA）       │
                    └───────▲──────────────▲──────────────▲─────────┘
                            │              │              │
        ┌───────────────────┘              │              └──────────────────┐
        │                                  │                                 │
  Android 五端（Kotlin + Compose）    Windows 桌面端（Rust + Tauri 2）   浏览器 Web 端
  phone / pad / tv / tv-legacy / car   src-tauri（Rust 核心）+ web/       （服务端内置）
   ├─ qn-client（共享 Kotlin 库）       界面 WebView2，资源编译期嵌入
   ├─ qn-qr-ui（共享扫码 UI）           播放 rodio + symphonia / 服务端转码
   └─ Media3 / ExoPlayer 播放
```

- **Android 五端**：Kotlin + Jetpack Compose，逻辑统一收口在 `clients/android/qn-client`（接口 / 选路 / 会话 / 快照 / 分页 / 转码策略 / 小爱流转 / 扫码登录 / 单曲补全），扫码 UI 共享 `qn-qr-ui`；各端只做界面壳与平台适配（TV 遥控焦点、平板双栏、车机驾驶模式、手机竖屏、TV 兼容版 Android 5/6）。**原「Rust 核心 qn-core + Kotlin 界面重做」方案已于 2026-12-25 取消**（见 §M3）。
- **Windows 桌面端**：Rust 核心 + Tauri 2（WebView2），界面为静态 HTML/CSS/JS；播放 `rodio` + `symphonia`，不支持的格式走服务端转码。
- **歌词 / 封面**：统一由服务端提供（本地 `.lrc` / 内嵌封面 → 服务端缓存 → 服务端在线补全），客户端不直连外部歌词 / 封面接口。
- **服务端与客户端解耦**：API v1 契约（`docs/API.md`）+ `docs/NETWORK.md` 选路规范是唯一接口面；服务端版本与客户端版本独立。

---

## 2. 阶段总览

| 阶段 | 目标 | 主要交付 | 验收标准 | 预估 |
| --- | --- | --- | --- | --- |
| **M0 发布基线** | 新仓库上线、可复现构建 | GitHub `QingningMusicEcosystem`、LICENSE/NOTICE、CI、Release v0.3.5 | 克隆后按 README 可编译/测试通过；Release 附件可下载安装 | 0.5 天 |
| **M1 服务端补齐** | 补齐客户端需要的接口 | 拼音/首字母搜索、客户端版本检查、歌单（P1）、播放进度同步（P1）、限流加固 | 新接口有测试与文档；旧测试全过 | 3–5 天 |
| **M2 现成三端改造** | 现有 TV/平板/车机连上青柠服务端，功能对齐 | 共享 Kotlin 模块 `qn-client`；三端接入青柠服务端单后端（2026-12-21 决定移除飞牛 NAS 双后端）；三端接入服务端统一扫码登录（TV 1.8.4 / 平板 1.0.12 / 车机 0.9.33；共享扫码 UI 模块 `qn-qr-ui`） | 三端验收清单全过 | 8–12 天 |
| **M3 Android 共享层收口（原 Rust 核心重做已取消）** | 五端保留 Kotlin + Compose，不重写架构 | **2026-12-25 决定取消 Rust 核心重做**：`qn-client` 继续作为逻辑共享层、`qn-qr-ui` 共享扫码 UI；按需抽 Kotlin `ui-core` 组件；核心规则用跨语言一致性测试向量兜底（按需，不设排期） | 五端现网可用即达标；不做 v2 灰度/双跑 | 按需（0，不设排期） |
| **M4 手机端** | 新增 Android 手机客户端 | **已完成**：`phone-app` 2.0.0（1.0.0 发布矩阵，`dist/QingNingMusic-Phone-2.0.0-release.apk`），竖屏 Compose，复用 `qn-client` + 共享扫码 UI `qn-qr-ui`；歌单 / 自助改密 / 扫一扫授权大屏登录；「继续聆听」（跨端进度同步）已于 1.1.6 整体下线 | 连接/播放/歌词/收藏/流转/扫码/后台播放验收通过 | 5–8 天 |
| **M5 Windows 端** | 新增 Windows 桌面客户端 | MSI 正式安装包（Rust 核心 + Tauri 2 / Web 端同款界面） | 局域网/外网连接、播放、歌词、歌单、扫码登录、MSI 打包（托盘/媒体键、流转、自动更新待补） | 8–12 天 |
| **M6 收尾 1.0** | 跨端一致性与发布 | **已完成（2026-12-25）**：统一更新检查（服务端 `client/version` GitHub 兜底 + 各端服务端优先）、Web 设置页「客户端下载」卡片、跨端一致性审计、用户手册 / 开发文档 / CHANGELOG / 发布检查单、1.0.0 发布矩阵（Release `v2026.12.25-2`） | 各端版本矩阵发布完成，回滚预案可用 | 3–5 天 |

> 2026-12-25：**M0–M2、M4、M5、M6 全部完成，1.0.0 已发布**（Release `v2026.12.25-2`：服务端 1.0.0 / Windows 1.0.0 / Android 五端 2.0.0）；**M3 取消 Rust 核心重做**（见 §3 M3）；后续进入 **M7 持续迭代**。

> 合计约 **28–43 人日**（M3 取消后；单人节奏约 1.5–2 个月；M1 与 M2 可并行）。**M0–M6 全部完成**，1.0.0 已发布；后续为 M7 持续迭代（按需）。

---

## 3. 各阶段任务拆解

### M0 发布基线（立即做）

- [x] 新 GitHub 仓库 `ziyang89/QingningMusicEcosystem`（青柠音乐生态版），与 `ziyang89/QingningMusic`（原青柠音乐客户端）区分。
- [x] `README.md` 重写为生态版定位；`LICENSE`（CC BY-SA 4.0 官方全文）；`NOTICE.md`（品牌、版权、第三方署名：`xiaomi.rs` 参考 `ziyang89/xiaoai-jukebox`）。
- [x] `docs/ROADMAP.md`（本文件）。
- [x] GitHub Actions：`.github/workflows/ci.yml` —— `cargo test`（Linux）+ Python 回归（自起服务端跑 `network_test.py` / `accounts_test.py`）+ fnOS 交叉编译打包（`workflow_dispatch` 可选，产物上传为 artifact）。
- [ ] Release 规范：服务端 `server-vX.Y.Z`（附 `.fpk`）、Android `android-vX.Y.Z`（附 APK）、Windows `windows-vX.Y.Z`（附 MSI）；`releases/latest` 仅用于服务端更新检查，客户端更新走各自 tag。

### M1 服务端补齐（3–5 天）

> **0.3.12 扫码登录（2026-12-23 深夜）**：按产品方向重做扫码 —— **大屏出一次性登录码，手机（已登录）扫码确认授权**，替掉 0.3.11「设置页出地址码、手机扫来填服务器地址」那套（设置页「连接手机」卡片与手机端「扫码连接」入口均已删除；手机端回归手输地址 + 账号密码 + 局域网发现；`/qrcode.js` 留作登录二维码绘制）。服务端新增 `server/src/qrlogin.rs`：`POST /api/v1/auth/qr`（无需登录；`kind` web/tv/windows/tablet/car，`device` 缺省按 UA 识别为「Chrome · Windows」这类展示名；登录码 32 位十六进制 = 128 bit 随机、默认 120 秒有效、用一次即废；同 IP 每分钟 10 个、待确认码上限 256）→ `GET /api/v1/auth/qr/{code}` 轮询 `pending → scanned → approved`（一次性返回新签发的 `token` 与 `user`，取走即销毁；`denied` / `expired` 同样可辨）→ 手机端 `POST /api/v1/auth/qr/{code}/scan|approve|deny`（需登录）：approve 写入与密码登录同一套 `sessions` 表（device_id 记 `qr:<设备>`），与手机端会话互相独立；已被其他账号扫过不可替确认（409）、已确认 / 已拒绝 / 过期各有明确错误码；测试可用 `QN_QR_TTL_SECS` 调短有效期。Web 端：登录页新增「密码登录 / 手机扫码」两枚胶囊 tab（`#tabPwd` / `#tabQr`），扫码 tab 生成并展示二维码（208dp 白底圆角卡、`qrSvg` 单 path 自适应），文案「等待手机扫码…（N 秒后失效）」→「已扫码，请在手机上点「确认登录」（用户名）」→ 自动登录进主界面；拒绝 / 过期给出警示文案并停止轮询，可「刷新二维码」重新出码；切回密码 tab 即停止轮询。回归：`scripts/qrlogin_test.py` 47 项（出码形状 / 不含凭证 / pending 不泄露 token / 未登录 401 / 他账号不可确认 / 一次性交付且新 token 与手机 token 独立可登出 / 拒绝 / 直接确认 / 多码互不影响 / 过期 / 限流 429）；`tools/web_qr_ui.mjs` 重写为登录页扫码 UI 测试 37/37（桌面 1440 + 移动 390、SVG 与 node 端独立生成逐字符一致、扫码 → 确认 → 自动登录 → 刷新保持登录、拒绝 / 过期 / 切 tab 停轮询、刷新换新码、设置页无旧卡片、无原生 dialog、无横向溢出）。截图 `shots/web-qrlogin-{desktop,scanned,denied,mobile}.png`。产物 `dist/com.qingning.music_0.3.12_x86.fpk`。

> **0.3.13 扫码登录边界修复 + 移除播放进度同步（2026-12-23 深夜）**：
> - 扫码登录（`qrlogin.rs`）：① 确认后**交付宽限**（默认 30 秒，`QN_QR_GRACE_SECS`）——临近过期才确认也能让发起端取到 token；② 首次交付后默认 10 秒内（`QN_QR_REPEAT_SECS`）重复轮询**幂等返回同一 token**（发起端断网重试不再丢会话），之后销毁登录码；③ 已确认但从未取走的码过期 / 被撤销 / 被淘汰时**同步从 `sessions` 表撤销会话**（不留孤儿会话，`sweep` 返回待撤销 token 统一清理）；④ `qr_scan` 不允许被其他账号抢占（已扫 409）、`qr_deny` 仅扫码账号本人可拒绝（未扫码 400、他人 409、已拒绝幂等 200）；⑤ 新增 `DELETE /api/v1/auth/qr/{code}` 主动撤销（作废旧码 + 撤销未取走的会话，已取走的不受影响）；⑥ 待确认码总量达上限时**淘汰最早过期的码**（按 `expires_at, seq`）而不是 429 拒绝所有人；⑦ 二维码内容展示 `kind` 增加 `pad`。Rust 单测 28+1；`scripts/qrlogin_test.py` 扩到 **70 项**（宽限 / 幂等重试 / 重复窗口过期 / 撤销三种时机 / 抢占与代拒绝 409 / 未扫码拒绝 400 / 淘汰最旧 / 限流 10 每分钟）；`scripts/social_test.py` 去掉进度用例。
> - **移除「继续聆听」与跨端播放进度**：服务端删 `GET/PUT /api/v1/progress*` 路由与实现（`social.rs`）、`play_progress` 表（`db.rs` 改为启动时 `DROP TABLE IF EXISTS play_progress`）、删除账号时清理进度的语句；`qn-client` 删 `PlayProgressItem / ProgressEntry`、`progressList / putProgress` 与相关测试；手机端删首页「继续聆听」卡片（`ResumeCard` / `resumeHidden`）、`progressList / resumeEntry / continuePlayback / loadProgress / reportProgress` 与全部上报调用（切歌 / 暂停 / 拖动 / 落盘），`LibraryRepository` 删对应封装。Web 首页的「最近播放→接着听」卡片用的是本地播放历史，与进度接口无关，保留。
> - 产物 `dist/QingNingMusic_0.3.13_x86.fpk`、`dist/QingNingMusic-Phone-1.1.8-release.apk`、`dist/QingNingMusic-TV-1.8.4-release.apk`、`dist/QingNingMusic-HD-1.0.12-release.apk`、`dist/QingNingMusic-Car-0.9.33-release.apk`、`dist/QingNingMusic-TV-1.7.4-legacy-release.apk`；`versions.json` 随 Release 上传（见 2.6）。

> **0.3.10 真机快速验收（2026-12-23 晚，NAS donggua）**：`/api/v1/health` 版本 0.3.10、设置页显示「青柠音乐服务端 0.3.10」，老库升级自动建表正常（3594 首曲库保留）。用临时账号（验完已删）跑通 62 项：歌单 API（建/改名/加 3 首/重复忽略/重排/缺曲重排 400/移出/列表/删除、跨账号 404 隔离）、播放进度（后写胜出、钳制到时长、列表带完整曲目、按账号隔离）、推荐（`affinity-v1` 5 首不重复）、媒体短效令牌（`m1.` 流/封面 200、访问非媒体接口 401、篡改 401）、自助改密（旧密错/同密 400、成功后当前会话有效 + 其他会话 401、旧密码登录失败、新密码可登）；真实页面 UI：侧栏「歌单」、新建歌单网页弹窗（聚焦/禁用/确认）、曲库点＋打开选择弹窗（可新建并添加）、歌单卡片与详情（2 首 / 播放全部 / 移出）、删除歌单为网页内 alertdialog、修改密码弹窗（双输入/眼睛/即时「还差 3 位」提示/Esc 取消），全程无原生 dialog。注：验收时发现 NAS 的 `externalAccess` 为 **开启**（公网 IPv6 直连 200、域名 `nas.zhutihome.cn:58300` 200；`customPublicUrl` 等配置未丢，应为手动开启），验收未改动该开关。脚本 `tools/nas_accept_0310.mjs`，截图 `shots/nas-pl-{empty,new-dialog,picker,list,detail}.png`、`nas-pw-change.png`、`nas-settings-0310.png`。

> **过审整改验收（2026-12-23，NAS donggua 真机，真实公网 IPv6 环境）**：安装向导含 IPv6 风险提示与 5 条访问控制措施；设置页「外网访问」开关、关闭确认弹窗（`role=alertdialog`、默认焦点「确认关闭」）、开启风险确认弹窗（沙色「公网暴露风险」+ 薄荷「访问控制措施」+ 脚注、默认焦点「取消」、Esc 取消、无原生 dialog）全部通过；关闭后立即只监听本机与局域网（公网 IPv6 直连 `ConnectionRefused`、域名 `nas.zhutihome.cn:58300` 不可达、局域网 `192.168.5.6:58300` 200），刷新后仍为关闭；重置密码网页输入弹窗（密码框自动聚焦、6 位校验「至少 6 位，还差 3 位」、保存禁用、眼睛切换明文、Esc 取消不改密码）通过。注：验收前 NAS 上 `externalAccess` 为开启状态（此前手动开过），验收后已保持关闭。截图 `shots/nas-ext-{before,close-dialog,after,open-dialog}.png`、`nas-pw-dialog.png`。

**P0（客户端必需）**

1. ✅ **中文拼音 / 首字母搜索**（0.3.6）：`GET /api/v1/search`、`/api/v1/tracks?q=` 支持拼音全拼与首字母（如 `zhoujielun` / `zjl`）；入库时生成 `title_py` / `artist_py` / `album_py`（全拼连写 + 空格 + 首字母连写）存表，`artists.name_py`、`albums.name_py/artist_py` 同步；旧库启动时按 `user_version=4` 一次性回填；`LIKE` 匹配，不引入 FTS5。
2. ✅ **客户端版本检查**（0.3.6）：`GET /api/v1/client/version?platform=tv|pad|car|phone|windows&channel=release` → `{ platform, channel, available, version, versionCode, url, notes, mandatory }`（每次请求实时读 `data/clients.json`，改完即生效；未知渠道回落 `release`）；配合 GitHub Release 附件下载。
3. ✅ **搜索接口扩展**（0.3.6）：`type=tracks|albums|artists|all`、`page/size`、返回 `total: { tracks, albums, artists }`；`/api/v1/tracks?sort=plays,desc` 已有；`sort=title,asc` 按拼音排序暂未做（可选）。
4. ✅ **错误码文档补齐**（0.3.6）：`docs/API.md` §0 新增完整错误码与客户端处理映射表（40000/40100/40300/40400/40900/42900/50000/50100/50200/50300 + 416）。

**P1（体验增强，可与 M2 并行）**

5. ✅ **歌单**（0.3.10）：`GET/POST/PUT/DELETE /api/v1/playlists`、`GET/PUT/DELETE /api/v1/playlists/{id}`、`POST /api/v1/playlists/{id}/tracks`、`DELETE …/tracks/{trackId}`、`PUT …/tracks/order`（按账号隔离）；网页端新增「歌单」视图与「＋ 添加到歌单」弹窗。
6. ~~**播放进度同步**~~（0.3.10 加入，**0.3.13 移除**）：`PUT/GET /api/v1/progress/{trackId}` + `GET /api/v1/progress?limit=` 与 `play_progress` 表已随手机端「继续聆听」下线一并删除（老库启动时自动 DROP）。
7. ✅ **推荐接口**（0.3.10）：`GET /api/v1/recommend?limit=30`（`affinity-v1`：收藏 + 播放次数 + 72h 半衰期衰减 + 全库热度 + 同歌手限 2 首），客户端离线时仍用本地算法兜底。
8. ✅ **用户自助改密**（0.3.10）：`POST /api/v1/me/password`（旧密码 + 新密码，成功后其他会话失效）；网页「设置 → 账号 → 修改密码」弹窗。

**P2（运维与安全）**

9. 登录/搜索限流（按 IP + 账号）；媒体令牌短期签名（`?token=` 仍可用，增加 `exp` 可选）。
10. 压测：5000 首库 + 10 并发播放/搜索；SQLite WAL 写放大检查。

### M2 现成三端改造（8–12 天）

目标：**最小改动**让现有 Kotlin 工程连上青柠服务端并功能对齐。**决策（2026-12-21）：移除飞牛 NAS 后端，只保留青柠服务端单后端**（代码更简单、少一套维护面）。

**2.1 共享 Kotlin 模块 `qn-client`（纯 JVM Kotlin 库 `clients/android/qn-client`，2–3 天）——已完成（2026-12-21，49 项单测，单后端，含小爱流转接口）**

- [x] `MusicBackend` 接口（登录/曲库/搜索/歌词/收藏/历史/媒体地址/转码/封面）。
- [x] `QnBackend`：`/api/v1/*` 全量对接；Bearer token；媒体 URL 用虚拟域名 + OkHttp 拦截器改写（选路切换后无需重建 Track）；`transcodePlayUrl` 返回 progressive 直链。
- [x] ~~`FnBackend`~~：**已移除**（2026-12-21 决定不再支持飞牛 NAS；`FnBackend.kt`/`FnBackendTest.kt` 删除，`MusicBackend` 只保留 `QnBackend` 一个实现；同时去掉 `transcodeHls`/`transcodeHeartbeat` 与 `SessionRecord.backend`，`LibraryCacheCodec.keyOf(serverId, host)` 简化为 `qn:<serverId>`）。
- [x] `QnRouter`：`/api/v1/ping` 并行探测（LAN 700ms / WAN 2500ms）、serverId 校验、RTT + 公网惩罚 40ms 评分、LAN 优先、30%/5ms 迟滞、10s 冷却、60s 缓存；`/api/v1/network` 展开端点；UDP 58309 发现；失败重试一次；按 `serverId` 持久化端点缓存（连续 2 次失败 / 30 天未用剔除）；**serverId 不匹配绝不发 token**。（`ConnectivityManager` 回调由各端壳接入 `onNetworkChanged()`）
- [x] `SessionStore`：接口 + `InMemorySessionStore`（token 按 serverId 存、密码不落盘）；Android 侧 SharedPreferences/DataStore 实现随 tv-app 接入时补。
- [x] `LibraryCacheCodec`：快照 key = `qn:<serverId>`（不随端点切换失效）；版本化 JSON（`VERSION=1`）；临时文件写入再改名。
- [x] 单元测试 49 项（JVM + MockWebServer）：选路评分/迟滞/冷却/剔除、serverId 校验、换域名/换服务端、失败重选重试、登录顺序（换服务端不误清新 token）、转码档位、错误映射、拼音 `q` 透传、媒体域名改写、小爱流转（状态/实时/推送/冲突/控制）、快照校验。CI 新增 `client` job。

**2.2 TV 端（基准端，3–4 天）——已完成（2026-12-21，TV 1.8.0，`includeBuild` 接入 `qn-client`，单后端）**

- [x] 连接页：只连青柠音乐服务端（`GET /api/v1/health` 探测确认，非青柠地址明确报「未找到青柠音乐服务端」）；扫码登录页文案/占位改为 58300；记住上次地址/账号（`PrefsSessionStore`，旧版 `fncar` 青柠会话自动迁移，旧飞牛会话直接丢弃）。
- [x] 首页/音乐库/搜索/播放页/歌词/收藏/历史/队列：走 `qn-client`（`LibraryRepository` 只面向 `QnBackend`；`Track` 改为 `typealias` 到 `qn-client` 模型；首页服务端名取 `serverName`）。搜索仍用本地 `PinyinSearch` 索引（离线可用）。
- [x] 播放：原始流直连；ALAC/DSD 与报错曲目自动降级 progressive 转码（flac → mp3 320 → mp3 128）；断网/切换端点后续播（Range）。媒体请求经 `Net.insecureClient` 拦截器改写虚拟域名并附加 Bearer；去掉 HLS MIME 与 10s 心跳（progressive 无会话）。
- [x] 设置页：当前服务端、当前端点（`局域网直连` / `公网连接`）、断开连接；版本号改为读 `BuildConfig`。（「调试信息可复制」留到 M3 重做时补）
- [x] 回归：HK1 Box（Android 9 / armv7）实测（2026-12-21 单后端版）：旧飞牛会话被丢弃停在连接页 → 模拟手机扫码提交登录（`probeHealth`→`login`→`/network`→选路→落盘）→ 首页/推荐/ALAC 转码播放 → 设置页「局域网直连」→ 断开（token 清空、回到扫码页）→ 同码重试：错密码提示「用户名或密码错误」、正确密码登录成功 → 冷重启直接恢复会话 + 快照 0ms → 连真实 NAS `192.168.5.6:58300` 探测通过并回传服务端错误文案；平板/小米电视回归待做。

**接入要点（平板 / 车机照抄）**：`settings.gradle.kts` `includeBuild` + `dependencySubstitution` → `PrefsSessionStore` / `PrefsEndpointStore`（SharedPreferences，按 `serverId` 分键）→ `QnRouter(onPersist, onServerChanged)` + `QnBackend`（单后端）→ 媒体客户端拦截器读 `LibraryRepository.mediaBase` / `authToken` → `ConnectivityManager` 回调与 `onStart` 调 `onNetworkChanged()` → 曲库快照用 `LibraryCacheCodec`。

**2.3 平板端（2–3 天）——已完成（2026-12-21，HD 1.0.4 接入 → 1.0.5 新增小爱音箱流转）**

- [x] Gradle：`settings.gradle.kts` `includeBuild("../orange-music/clients/android/qn-client")` + `dependencySubstitution`；`app/build.gradle.kts` 加 `com.qingning.eco:qn-client:0.1.0`。
- [x] 会话 / 端点存储：`data/PrefsStores.kt`（`PrefsSessionStore` 表 `qn_session` + `PrefsEndpointStore` 表 `qn_endpoints` 按 `ep:<serverId>` 分键）；旧版 `fncar` 表是飞牛会话，不迁移（首次从连接页登录青柠服务端）。
- [x] 数据层：`LibraryRepository` 重写为 `QnRouter(onPersist, onServerChanged)` + `QnBackend`（`connect()` 先 `/api/v1/health` 探测，否则报「未找到青柠音乐服务端」）；`Track` 改 `typealias` 到 qn-client；`LibraryCache` 改 `LibraryCacheCodec`（`library_snapshot.json`，键 `qn:<serverId>`，旧 `.bin` 删除）；删除旧 `FnMusicApi.kt` / `Auth.kt`（备份 `pad-app/_archive_m2/`）。
- [x] 媒体通道：`Net.insecureClient` 拦截器改为读 `LibraryRepository.mediaBase` / `authToken`（虚拟域名改写 + Bearer）；`PlaybackBridge` 转码地址改 `LibraryRepository.transcodePlayUrl(t.id)`，去掉 HLS MIME 与 10 秒心跳（progressive 无会话）。
- [x] 生命周期：`FnHdApp` 注册 `ConnectivityManager.NetworkCallback`、`MainActivity.onStart` 调 `LibraryRepository.onNetworkChanged()`。
- [x] 文案：连接页「连接青柠音乐」（58300 / 支持 http+https）、设置页显示服务端名 + `局域网直连` / `公网连接`、首页「DONGGUA 已连接」；`disconnect()` 增加 `PlaybackBridge.stopAndClear()`（断开即停播清队列，避免重连接回报错状态的旧队列；**TV 1.8.1 同步补上此修复**）。
- [x] **小爱音箱流转（1.0.5）**：左栏标签行（歌手 / 格式之后）与播放页选项胶囊行（整行居中）各加一个「流转到小爱」胶囊（流转中显示「小爱播放中 / 小爱已暂停」，薄荷色）；点击打开流转弹层（目标音箱 / 型号 / 当前曲 / 推送到小爱音箱 · 当前曲目 / 取消推送 · 回到本机播放 / 占用者提示 / 未绑定引导）；流转模式本机静音，播放/暂停/上下首/进度都走服务端 `/api/v1/cast/*` 与小爱音箱同步（约 1 秒轮询 `/cast/live`，位置锚定 + 本地时钟推进，自然播完按播放模式自动推下一首，音箱播别的内容 / 被管理员结束 / 连接失败自动退回本机续播；流转时进度条不支持拖动，给 Toast 提示并回弹）；`qn-client` 新增 `CastState / CastLive / CastPushResult / CastLast / CastStatusInfo / CastLock` 模型与 `castStatus / castLive / castPlay / castPause / castResume / castStop`（49 项单测）；`disconnect()` 顺手取消推送释放占用。
- [x] 顺带修复：① 断开连接后重连会接回报错状态的旧队列 → `PlaybackBridge.stopAndClear()`（TV 1.8.1 同步）；② 重建队列时第 0 首（如 ALAC）先报错会劫持当前曲 → 刚下发切歌指令 800ms 内忽略非当前项的报错；③ 三端播放服务数据源改 `DefaultDataSource.Factory(this, OkHttpDataSource.Factory(...))`——此前直接用 OkHttpDataSource 不认 `file://`，自动缓存命中的曲目播放失败再降级转码（顺带暴露）。
- [x] 小爱流转联调（模拟小米云端 `mock_xiaomi.mjs` + 3 首 90 秒长曲）：打开弹层（客厅小爱 L17A）→ 推送成功（本机暂停、音箱 status=1 位置推进、胶囊「小爱播放中」）→ 暂停（音箱 status=2 位置冻结、胶囊「小爱已暂停」）→ 继续 → 下一首（推新曲）→ 90 秒自然播完自动推下一首 → 播放页胶囊行居中与弹层「正在播放」→ 取消推送（音箱停流、本机从音箱当前进度续播 17.3s→20.0s）→ 流转中拖进度条提示「小爱音箱播放时暂不支持拖动进度」并回弹。
- [x] 回归（平板 `fa705e3e`，Android 13，本机 dev server + `adb reverse`，2026-12-21 深夜）：全新安装停在连接页 → 手输 `127.0.0.1:58300` / admin / test1234 登录 → 首页「DONGGUA 已连接 · 6 首」+ 自动开播 → ALAC 自动降级 progressive 转码（flac/320）播放 → 设置页「DONGGUA · http://127.0.0.1:58300 · admin · 已连接 · 局域网直连 · 版本 1.0.4」→ 断开（token 清空、快照删除、回连接页且地址账号预填）→ 错密码提示「用户名或密码错误」→ 正确密码重连后新队列正常播放 → 冷重启恢复会话 + 快照 0ms → 输入非青柠端口 5667 提示「未找到青柠音乐服务端（请检查地址与端口，默认 58300）」→ 连真实 NAS `192.168.5.6:58300` 探测通过并回传「用户名或密码错误」。

**2.4 车机端（3–4 天）——已完成（2026-12-22，车机 0.9.31 接入 `qn-client`，单后端）**

- [x] 同 TV 项：`settings.gradle.kts` `includeBuild("../orange-music/clients/android/qn-client")` + `dependencySubstitution`；新增 `data/PrefsStores.kt`（`qn_session`/`qn_endpoints`）、`LibraryRepository` 切 `QnRouter(onPersist/onServerChanged)+QnBackend`、`Net.insecureClient` 虚拟域名改写 + Bearer、`LibraryCache` 走 `LibraryCacheCodec`（键 `qn:<serverId>`）、`Track` typealias 到 qn-client；删 `Auth.kt/FnMusicApi.kt`（旧数据层备份 `car-app/_archive_m2/`）。
- [x] 转码改 progressive：`PlaybackBridge` 同平板版（`LibraryRepository.transcodePlayUrl` 直链、`needsServerTranscode`、`stopAndClear`）；`CarViewModel` 去掉 HLS 心跳（`heartbeatJob/startHeartbeat`），保留降档档位与离开时 `transcodeQuit`、`disconnect()` 调 `stopAndClear()`；快照保存/读取改 `cacheKey()`；`FnCarApp` 网络回调 + `MainActivity.onStart` → `onNetworkChanged()`。
- [x] 文案：连接页「连接青柠音乐服务端 / 服务器地址 / 青柠音乐账号 / 登录密码」、首页 `${serverLabel} 已连接 · N 首 · 高音质优先`、歌词空态「该曲目在服务端没有歌词文件」、设置页「青柠音乐服务端 · host · user · 已连接 · 局域网直连」；`ChipTone.White` 同步（设置页已连接/重新扫描/下载安装白蒙皮）。

**2.5 三端接入服务端统一扫码登录（2026-12-23 深夜）——已完成（TV 1.8.3 / 平板 1.0.11 / 车机 0.9.32）**

方向与 0.3.12 服务端扫码登录一致：**大屏 / 未登录端出一次性登录码，已登录的手机端「我的 → 扫一扫」确认授权，服务端给发起端签发会话 token**；账号密码只在手机上输入，不经过电视 / 平板 / 车机。

- [x] `qn-client`（单测 62 项）：`QrLoginPoll` 增加 `username`（解析 approved 返回的 user.username，发起端存为会话账号显示名）；新增 `QnBackend.loginWithToken(base, token)` —— 与密码登录相同的收尾（bind → `refreshNetwork` 拉端点 → 写入新 token（刷新期间若换服务端会清旧 token，故写在其后）→ `pickBest` 选路 → `onPersist` 落盘）。
- [x] **TV 端 1.8.3**（`tv-app`，versionCode 43）：删掉旧的本地 HTTP 服务 `data/QrLoginServer.kt`（电视起随机端口网页、手机浏览器填密码回传电视那套），连接页扫码模式改为服务端扫码登录：
  - 服务器来源：上次保存的地址 → 局域网 UDP 发现（58309，lan 线路优先），**逐个候选 probeHealth + qrLoginCreate**，旧版服务端（如 NAS 还是 0.3.10）没有扫码接口会自动跳到下一个候选；找不到时显示「未找到局域网内的青柠音乐服务端」并引导「重新查找」或「手动输入」；
  - `POST /api/v1/auth/qr`（kind=tv，device=「青柠 TV」）→ 216dp 白底二维码（`QrCodeView` 渲染 `qingning://login?code=…`，与 zxing 解码互验）；每 1.2s 轮询：`pending` 等待手机扫码 /「已扫码，请在手机上确认登录（admin）」/ `approved` 调 `vm.connectWithToken(...)` 自动进首页 / `denied` 显示「手机上拒绝了这次登录，可点「刷新二维码」重新发起」/ `expired` 自动换新码；按钮「刷新二维码」「手动输入」保留；底部「登录码 120 秒内有效、扫一次即失效」；
  - `LibraryRepository.connectWithToken(host, token, user)` + `TvViewModel.connectWithToken(...)`（与 connect 相同的后台拉库、接回队列 / 开播）；
  - 真机（HK1 Box / Android 9 / 1920×1080，连接真实 NAS 0.3.12）：设置页断开 → 连接页自动出码（192.168.5.6:58300）→ 脚本模拟手机 scan 后 TV 显示「已扫码，请在手机上确认登录（admin）」→ approve 后自动进首页（donggua 已连接 · 3594 首，封面正常加载）；再断开出码 → deny → TV 显示拒绝提示、二维码置灰文案；重新出码确认后恢复登录。截图 `shots/tv-183-{connect-qr,scanned,denied,home}.png`。
- [x] **平板端 1.0.11 / 车机端 0.9.32**（`pad-app` / `car-app`，versionCode 12 / 48）：`build.gradle.kts` 加 `com.google.zxing:core:3.5.3`；复制 `QrCodeView.kt`；`LibraryRepository.connectWithToken` + `HdViewModel/CarViewModel.connectWithToken`；连接页「连接」旁新增「**手机扫码登录**」玻璃胶囊按钮 → `ui/screens/QrLoginDialog.kt` 弹层（按已填「服务器地址」`POST /api/v1/auth/qr` kind=pad/car、device=「青柠音乐 平板 / 车机」；白底圆角二维码 + 服务器地址 + 状态胶囊「等待手机扫码… / 已扫码，请在手机上确认登录（admin）」+「刷新二维码」「取消」；拒绝 / 过期 / 出错各有文案，过期自动换新码；未填地址提示「请先填写服务器地址（例如 192.168.5.6:58300），再点「手机扫码登录」」；确认后 `vm.connectWithToken` 自动进入首页）。连接页底部提示补「也可点「手机扫码登录」，用已登录的手机端扫一扫授权登录」。
  - 平板真机 `fa705e3e`：断开 donggua → 连接页出现「手机扫码登录」→ 按保存的 NAS 地址出码 → 模拟手机 scan 显示「已扫码，请在手机上确认登录（admin）」→ approve 后进入首页（donggua 已连接 · 3594 首，自动开播）。截图 `shots/pad-1011-{connect-qr,scanned,home}.png`。
  - 车机（同一台平板 `fa705e3e` 安装 `com.qingning.carmusic` 0.9.32）：新装连接页 → 空地址点「手机扫码登录」→ 弹层提示先填服务器地址 → 填 `192.168.5.6:58300` → 出码（kind=car / device=「青柠音乐 车机」）→ scan → approve → 进入首页（donggua 已连接 · 3594 首）。截图 `shots/car-0932-{empty-host,qr,scanned,home}.png`。
- [x] **真机相机实扫**（Redmi Note 12 Turbo 手机端 1.1.5，登录真实 NAS）：电脑整屏展示 NAS 生成的 kind=tv 登录码（`tools/show_login_qr.mjs`）→ 手机「我的」右上角扫一扫瞬间识别 → 确认弹层显示「请求登录的设备 青柠 TV / 类型 电视端 / 来源地址 ::ffff:192.168.5.17 / 还剩约 76 秒」→「确认登录」→ 手机 Toast「已授权「青柠 TV」登录」，发起端轮询收到 `approved` 与新 token。截图 `shots/phone-115-scan-tv-{confirm,approved}.png`。
- 产物：`dist/FnMusicTV-1.8.3-release.apk`、`dist/FnMusicHD-1.0.11-release.apk`、`dist/FnMusicCar-0.9.32-release.apk`（同证书）。注：按用户要求，本轮改动**暂不提交 / 不发布 / 不同步 NAS**，等用户说「提交发布 / 传 NAS」时再一起做。

**2.6 2026-12-23 深夜修复批次（服务端 0.3.13 / 手机 1.1.8 / TV 1.8.4 / 平板 1.0.12 / 车机 0.9.33 / TV 兼容版 1.7.4）**

- **应用内更新检查修复（四端）**：TV / 平板 / 车机 / 手机 `AppUpdater` 的 `BASES` 从旧仓 `ziyang89/QingningMusic`（旧 `versions.json` 只有 tv 39 / car 46 / hd 4、没有 phone，且版本码都比现版小 → 永远「已是最新」）改为 `ziyang89/QingningMusicEcosystem` + gh-proxy 镜像；`tools/make_versions_json.py` 改为从 `orange-music/clients/android/*` 读取版本、输出 `orange-music/dist/versions.json`（键 `tv / tvLegacy / car / hd / phone`，`asset` 用现发布附件名 `QingNingMusic-TV-x.y.z-release.apk` 等，见下「附件统一改名」），发布时随 APK 一起 `gh release upload`。
- **客户端轮询本地到期兜底 + 主动撤销**：`qn-client` 新增 `QrLoginFlow`（统一出码 / 轮询 / 本地到期自动换新码 / 取消或离开时 `DELETE` 撤销旧码）与 `QnBackend.qrLoginRevoke / connectWithLoginToken`；TV `ConnectScreen`、平板 / 车机连接页弹层、Web 登录页全部接入；Web `stopQrLogin` 在刷新 / 切 tab / 成功页收起 / `pagehide` 时撤销旧码，网络异常按本地截止时间判过期并停止轮询。
- **手机确认弹层倒计时**：`QrApproveDialog` 按 `expiresIn` 每秒递减显示「还剩 N 秒」，到 0 显示「已过期，请重新扫码」并禁用「确认登录」。
- **日志脱敏**：TV / 平板 / 车机扫码日志只打登录码前 8 位（`code.take(8)…`），与服务端日志一致。
- **手机扫码体验**：`QrScanOverlay` 复用亮度 / 行缓冲（不再每帧分配数 MB）、相机打开失败给出提示 + 重试 / 返回（不再黑屏）；「我的」右上角扫码按钮触摸目标 42 → 48dp。
- **二维码静区**：`QrCodeView` 静区 `MARGIN` 1 → 2（加外层 12dp 白底约 4 个模块）；`tools/show_login_qr.mjs` 的整屏测试二维码外扩 4 模块静区。
- **共享扫码 UI 模块 `qn-qr-ui`**：新建 Android library（`orange-music/clients/android/qn-qr-ui`，group `com.qingning.eco`），内含 `QrCodeView`（TV / 平板 / 车机共用）与 `QrLoginDialog`（平板 / 车机共用，样式常量与原两端主题一致），三端 `settings.gradle.kts` 增加 `includeBuild("../qn-qr-ui")` 并移除各自的 `QrCodeView.kt` / `QrLoginDialog.kt` 与直连 zxing 依赖。
- **三端源码纳入仓库**：`tv-app` / `pad-app` / `car-app` / `tv-app-legacy` 从工作区根目录移入 `orange-music/clients/android/`（`includeBuild` 路径改 `../qn-client`、`../qn-qr-ui`；`.gitignore` 增加 `_archive_*`），统一在一个 git 仓版本管理。
- **TV 兼容版 1.7.4 修复**：`applicationId` 由 `com.qingning.tvmusic` 改为 `com.qingning.tvmusic.legacy`、应用名「青柠音乐 TV 兼容版」（与生态版 TV 共存不互覆盖）；`AppUpdater` 改生态版仓 + 通道 `tvLegacy`；versionCode 41。
- **平板端「修改密码」**：设置页新增「账号 → 修改密码」入口 + `HdChangePasswordDialog`（旧密码 / 新密码 / 即时校验 / 眼睛明文 / 错误提示），`LibraryRepository.changePassword` + `HdViewModel.changePassword`（成功后其他设备被踢下线、Toasts 提示）；TV / 车机按产品要求不加此入口。
- **附件统一改名 `QingNingMusic-*`（2026-12-24 凌晨）**：Release 附件全部改为品牌前缀 —— `QingNingMusic-TV-x.y.z-release.apk` / `QingNingMusic-TV-x.y.z-legacy-release.apk` / `QingNingMusic-Car-…` / `QingNingMusic-HD-…` / `QingNingMusic-Phone-…`、服务端 `QingNingMusic_<ver>_x86.fpk`（`scripts/build-fnos.sh` 输出名同步；fnOS `manifest.appname` 仍为 `com.qingning.music`）；`tools/make_versions_json.py` 的 `asset` 同步新名；`versions.json` 保持原名（四端 `AppUpdater` 固定按该文件名拉取更新清单，改名会让已装客户端检查更新失效）。同时修复手机端 `AppUpdater` 的 `BASES` 仍指向旧仓 `ziyang89/QingningMusic`（旧仓 latest 为 v2026.12.20，导致手机端永远检测不到新版本）→ 改为 `QingNingMusicEcosystem` + gh-proxy；手机 1.1.7（versionCode 17）。
- **手机端补上「应用更新」入口（1.1.8，versionCode 18）**：此前手机端只有 `AppUpdater`（启动静默检查 + 下载/安装/FileProvider 全套）却没有任何界面消费 `AppUpdater.state`（`MineScreen` 只显示了版本号，注释里写的「设置页应用更新行」实际不存在）→ 在「我的 → 关于」卡片新增「应用更新」行（`Icons.Rounded.SystemUpdate` + `FnChip`），状态与 TV / 平板 / 车机一致：检查 / 正在检查… / 已是最新 / 发现新版本→下载 / 下载中 N% / 已下载→安装（未授权未知来源时提示）/ 更新失败→重试。真机实测：点「检查」→ 经 gh-proxy 拿到 `versions.json`（latest=17）→ 显示「已是最新」。
- **文档 / 注释同步**：`docs/API.md` §4.2（新接口与规则）、`fnos/README.md`（版本 0.3.13 + 0.3.11/0.3.12/0.3.13 更新记录）、`README.md`、`qn-client/README.md`、`ci.yml`（64 项）、`NOTICE.md`（qrcode-generator MIT、zxing Apache-2.0）、`main.rs` / 手机 Manifest 注释；Web 登录页无障碍（`role=tabpanel` + tabs 方向键 / roving tabindex）。
- **回归**：Rust 单测 28 + 1、`qrlogin_test.py` 70、`social_test.py` 66、`accounts_test.py` 53、`network_test.py` 112、`external_access_test.py` 24、`smoke_test.py` 71 全绿；qn-client 单测 **64 项**（含 `QrLoginFlowTest` 2 项）；四端 + legacy release APK 构建通过并真机验证（手机 1.1.6 首页无「继续聆听」、我的页扫码图标 48dp；平板 1.0.12 设置页「账号 → 修改密码」弹窗与即时校验「还差 4 位」；TV 1.8.4 / 车机 0.9.33 升级后正常进首页）；`tools/web_qr_ui.mjs` 37/37。

**统一验收清单（三端逐项打勾）**

1. 手输局域网地址 `192.168.x.x:58300` 登录成功；外网 DDNS 地址 `https://域名:58300` 登录成功。
2. 登录后 `/api/v1/network` 返回的 LAN/WAN 端点自动进入候选；在家走 LAN、在外走 WAN；Wi-Fi 切换蜂窝后 2 秒内切到可用端点，播放不中断（≤1 次重试）。
3. 曲库 5000 首首屏 < 1.5s（有快照）/ 冷启动拉全量 < 3s；封面、歌词、专辑/艺术家分组正确。
4. 收藏/取消收藏、播放历史、推荐正确。
5. 直链播放 FLAC/MP3/AAC；ALAC/DSD 自动转码；拖动进度、切歌、单曲/列表/随机、播完续播。
6. 旧域名过期/被抢注：ping serverId 不匹配 → 不发送 token 并剔除端点。
7. 只支持青柠服务端：输入飞牛 NAS 地址（5667）明确提示「未找到青柠音乐服务端」；旧飞牛会话不再恢复。
8. 无新增崩溃；内存 PSS 不高于旧版 +10%。

### M3 Android 共享层收口（原「Rust 核心 + Kotlin 界面重做」已取消，2026-12-25 决定）

> **决策（2026-12-25）**：手机 / 平板 / TV / TV 兼容版 / 车机五端保留 **Kotlin + Jetpack Compose**，不再重写为 Rust 核心。原因：
> 1. 五端已通过 `clients/android/qn-client`（Kotlin 共享库：接口 / 选路 / 会话 / 流转 / 扫码，64 项单测）+ `qn-qr-ui`（共享扫码 UI）实现逻辑与扫码共享，换 Rust 的共享收益有限；
> 2. Windows 端最终走 **Rust + Tauri 2 + Web 前端**（不是 Compose Desktop），「一套 Rust core 同时服务 Android 与桌面」的前提已不成立；
> 3. 引入 UniFFI + `cargo ndk` 多 ABI、`.so` ≤ 6MB 包体预算、Android 5/6 与 armv7 老电视兼容、NDK 崩溃排查成本高，而现有 Kotlin 实现已真机验收并发布；
> 4. 用户确认五端已可正常使用，不重做。

**保留的轻量做法（按需，不设排期、不阻塞 1.0）**
- **逻辑共享**：继续以 `qn-client` 为唯一逻辑共享层（新能力优先加在这里，五端复用）；`qn-qr-ui` 继续共享扫码 UI。
- ~~**界面共享（可选）**：把重复的主题令牌 / 封面 / 歌词滚动 / 播放控制条等抽成 Kotlin `ui-core` 模块，各端渐进迁移，不强制。~~ **2026-12-27 决定：搁置**（各终端形态与需求不同）。
- **一致性兜底（可选）**：对选路、推荐打分、队列规则、歌词时间轴等「必须一致」的规则，用同一组 JSON 测试向量在 Kotlin 与 Rust（服务端 / Windows）各跑一遍，防止行为漂移。**2026-12-27 决定：后期再考虑，已列入 M7 backlog。**
- **何时再评估 Rust 核心**：仅当新增非 Android 平台（Linux / macOS / 车机 Linux 等）或 Android 与 Windows 逻辑漂移成为维护负担时，再抽 Rust `qn-core`（届时只服务桌面端，不强行下沉到 Android）。

**原方案存档**：M3 原「`core/qn-core` + `qn-core-ffi`（UniFFI）+ `ui-core` + TV/平板/车机 v2 灰度」详细设计见 git 历史（`docs/ROADMAP.md` 在提交 `e27df34` 时的版本）。

### 小爱音箱流转（跨端能力，2026-12-21 定）

> **用户决策：未来小爱音箱流转主要做平板端、手机端、Windows 桌面端**；TV 端与车机端不做（或后置）。

- **平板端**：✅ 已落地（HD 1.0.5 → 1.0.10）：左栏标签行 + 播放页选项胶囊行两个入口（只放图标）；流转弹窗按小米「音频输出」样式（白色柔光玻璃蒙皮）：封面/歌名/播放控制 + 进度条 + 胶囊音量条（本机控系统媒体音量，流转控小爱音量 `POST /api/v1/cast/volume`）+ 设备列表（本机 / 小爱，点即切换）；流转模式本机静音，播放控制与进度跟音箱同步、自动续播。
- **手机端（M4）**：竖屏播放页 / 迷你播放条入口 + 底部弹层，交互与平板一致；复用 `qn-client`（Android）`castStatus / castLive / castPlay / castPause / castResume / castStop`。
- **Windows 端（M5）**：播放页 / 迷你播放条 / 托盘菜单入口 + 弹层；`qn-core` 提供同一组 `cast_*` 封装（Rust），界面复用同一套交互。
- **服务端**：绑定小米账号与选择音箱仍在网页端「设置 → 小爱音箱」完成（管理操作仅管理员）；客户端只做推送与控制（占用锁 `/cast/status`、实时 `/cast/live`、`/cast/play|pause|resume|stop`）。

### M4 手机端（5–8 天）——已完成初版（2026-12-22，phone-app 1.0.0 → 1.1.5）

- [x] 竖屏 Compose 客户端 `phone-app`（包名 `com.qingning.phonemusic`，versionCode 1 / versionName 1.0.0，产物 `dist/FnMusicPhone-1.0.0-release.apk`）：底部导航（首页 / 音乐库 / 搜索 / 我的）+ 迷你播放条 + 全屏播放页（旋转光盘封面、滚动歌词预览、队列弹层、音质 / 音效 / 歌曲信息弹层）；独立歌词页、队列底部弹层。
- [x] 连接：手输地址 + 账号密码；**扫描局域网服务器**（`qn-client UdpDiscovery`，UDP 58309；结果有 IPv4 时只列 IPv4、局域网优先，点选填入）；预填上次保存的地址/账号。
- [x] 扫一扫授权登录（1.1.3，2026-12-23 深夜真机实测）：删掉「扫码连接」（连接页回归手输地址 + 「扫描局域网服务器」单胶囊；旧的 `qingning://connect` 地址码不再接受）。「我的」页账号卡新增「扫一扫」行（二维码图标 +「扫网页 / 电视登录页的二维码，授权它登录」+ 白色蒙皮胶囊）→ 全屏 `QrScanOverlay`（CameraX 1.3.4 后置预览 + ZXing 亮度帧解码 → `QrLoginCode.parse`，标题「扫一扫 / 对准网页或电视登录页上的登录二维码」，框下提示「把二维码放进框内，扫到后在手机上确认即可登录 / 二维码在电脑或电视上：打开青柠音乐登录页 → 手机扫码」，保留手电筒与相机权限被拒引导；扫到非登录码提示「这不是青柠音乐的登录二维码」）→ `vm.qrLoginScan(code)` 标记「已扫码」并拿回发起端信息 → `QrApproveDialog` 玻璃确认框（请求登录的设备「Chrome · Windows」/ 类型「网页版」/ 来源地址 / 还剩约 N 秒 + 「确认后，这台设备将以「admin」的身份登录你的音乐库。如果不是你本人在操作，请点「拒绝」。」+「拒绝」/「确认登录」）→ 确认调 `approve`（toast「已授权「Chrome · Windows」登录」）、拒绝或关闭弹层调 `deny`（toast「已拒绝这次登录」）。`qn-client`：`QrConnect.kt` 改为 `QrLoginCode`（encode / parse / normalize，只认 `qingning://login?code=<32 hex>`），新增 `QrLoginCreate / QrLoginScan / QrLoginAction / QrLoginPoll` 模型与 `QnBackend.qrLoginCreate / qrLoginPoll / qrLoginScan / qrLoginApprove / qrLoginDeny`；`QrLoginTest` 10 项 + 后端接口单测 1 项（总单测 61）。真机（Redmi Note 12 Turbo / Android 15，dev 服务端 0.3.12 + 整屏展示的网页登录页二维码）：我的 → 扫一扫 → 相机对显示器二维码瞬间识别 → 确认弹层（Chrome · Windows / 网页版 / 192.168.5.17 / 约 111 秒）→「确认登录」→ 网页自动登录进主界面（服务端日志「admin 确认授权登录（web / Chrome · Windows）」+「已交付会话」，浏览器拿到全新 token、刷新仍保持登录）；再扫一次点「拒绝」→ 网页立刻显示「手机上拒绝了这次登录」且浏览器未登录。测完已切回真实 NAS（donggua 3594 首）、暂停播放、恢复系统输入法。截图 `shots/phone-113-{scan-confirm,approved,denied}.png`、`shots/real-qrlogin-web-authenticated.png`。产物 `dist/FnMusicPhone-1.1.3-release.apk`（versionCode 13，同证书）。
- [x] 1.1.4 界面微调（2026-12-23 深夜真机实测）：「扫一扫」入口从「我的」账号卡整行（图标+标题+副标题+胶囊）挪到「我的」标题行右上角，只留一个与首页搜索按钮同款的玻璃圆形扫码图标（42dp，contentDescription「扫一扫」）；账号卡回归 admin / 服务器 / 修改密码三行。未连接服务端时不显示（扫码授权需已登录）。截图 `shots/phone-114-mine.png`、`phone-114-scan.png`。产物 `dist/FnMusicPhone-1.1.4-release.apk`（versionCode 14，同证书）。
- [x] 1.1.5 图标替换：右上角扫码图标改用用户提供的「扫码.svg」（1024 视口：四角括线 + 中间扫描横线，5 条 path）转成 VectorDrawable `res/drawable/ic_scan.xml`，`Icon(painterResource(R.drawable.ic_scan), 24dp, tint = FnColor.Fg)` 放进 42dp `GlassIcon`；替换掉 Material 的 `QrCodeScanner`。产物 `dist/FnMusicPhone-1.1.5-release.apk`（versionCode 15，同证书）。
- [x] 能力：曲库 / 专辑（推荐卡、收藏、最近添加）/ 歌手浏览 / 搜索（歌名+歌手本地即时）/ 收藏 / 历史 / 后台播放（MediaSession + 通知栏，`PlaybackService` 复用）/ 蓝牙耳机与系统媒体键（媒体键 85 实测暂停/继续）/ 离线缓存开关（自动缓存 + 清除缓存确认弹窗）/ 断开重连 / 冷启动快照 0ms 续播。
- [ ] 歌单：随 M1 P1 歌单接口一起做（跳过）。
- [x] 小爱音箱流转（重点端）：和平板同一套交互 —— 入口为播放页选项胶囊行（整行居中）+ 迷你播放条两处流转图标（只图标，流转中亮白）→ 底部流转弹层（当前曲目 + 上一首/播放暂停/下一首、进度只读、本机音量/小爱音量条、输出设备「本机 / 客厅小爱」点选切换）；mock 小米云端实测推送成功（本机静音、切歌推送、自动续播）。
- [x] 复用：`qn-client`（后端 / 选路 / 会话令牌 / 快照 / 转码策略 / 流转接口）+ 从 pad-app 复用的 data/playback/theme/通用组件；`MusicBackend` 仅 `QnBackend`；`qn-core + ui-core` 统一抽取留待 M3。
- [x] 实测（2026-12-22，平板 `fa705e3e` 模拟手机竖屏 `1080×2400 / 420dpi` + dev 服务端 + mock 小米云端）：连接页（手输 / 局域网扫描列出 2 个 IPv4 服务器并点选填入）→ 登录 → 首页（问候 / 三宫格 / 推荐 / 最近添加 / 迷你条）→ 音乐库（分类胶囊 / 歌手 / 排序 / 播放全部）→ 搜索（自动聚焦键盘、输入 `lem` 命中 Lemon Tree）→ 播放页（旋转光盘 / 歌词预览 / 胶囊行 / 进度条 / 传输键）→ 音效弹层 / 歌曲信息弹层 → 歌词页 → 队列弹层 → 小爱流转弹层（推送「客厅小爱」成功、顶栏显示小爱音箱、迷你条流转图标）→ 我的（账号 / 断开 / 重新扫描 / 自动缓存开关 / 清除缓存弹窗 / 版本）→ 断开回连接页（预填）→ 输密码重连 → 退后台继续播放（UI 不可见仍播放）→ 媒体键 85 暂停/继续 → 冷重启 `restore session + snapshot restore 0ms`。
- [x] 1.0.2 二轮真机反馈（2026-12-22 深夜，Redmi Note 12 Turbo 实测）：① 底栏去掉「搜索」tab（首页 / 音乐库 / 我的三格），首页右上角新增搜索圆钮（`vm.openSearch()` → `Dest.Search`，返回键先收键盘再回首页 / 点首页 tab 也可回）；② 播放页封面改回与 Web 端同款黑胶（`DiscArt`：黑色盘面半径 0.46×size + sweep 金属反光 24s/圈（暂停停住）+ 极细同心槽 + 中心封面 0.285×size；银白唱臂按 Web SVG 100×100 坐标（支点 91.5/11、杆宽 1.5、唱头 6.8×15.5、唱针 4×6.4、hub 2.3），随进度 0→19° 顺时针摆动、420ms 线性）；歌名/歌手整体上移（封面区 0.88 + 间距收紧），歌词预览改 4.5 行窗口（`viewportLines=4.5f`、去掉固定 84dp 高度）；③ 歌词页行数按机型可用高度自适应（`BoxWithConstraints`：`fit = maxHeight / 54dp` 取奇数、最少 5；1080×2400 机型实测 13 行，原 7 行）；④ 首页推荐改回一行 Bento：长卡固定不动、卡内 `HorizontalPager` 幻灯片（整卡封面 + 底部压暗 + 左下歌名/歌手 + 右下播放圆钮 + 右上圆点，4s/页）；长卡右侧两张半宽卡 =「TOP歌曲」（`PhoneViewModel.topPlayedTracks`：PlayLog 本地收听次数（≥30s 才计）降序 + 服务端历史补齐，点按列表顺序 `playAll`）与「漫游」（`playShuffled` 整库随机）。产物 `dist/FnMusicPhone-1.0.2-release.apk`（versionCode 3，同证书）。
- [x] 1.0.3 首页推荐布局回调（2026-12-23 凌晨真机实测）：回到 1.0.1 的尺寸——「每日推荐」恢复全宽大卡（`RecHero`，高 170dp、圆角 28dp，品牌红渐变底 + 左上固定「每日推荐」胶囊 + 左侧大号歌名/歌手/44dp 播放圆钮 + 右侧 134dp 顺时针倾斜 5° 带投影封面；卡片外框固定，内部 `HorizontalPager` 幻灯片 4s/页）；卡片下方居中圆点（当前页红色 22dp 长条、其余 6dp 圆点）；下方一行两张半宽卡（各占一半宽、高 94dp）：「TOP歌曲」（暖棕渐变，BarChart 图标）与「漫游」（冷蓝渐变，Shuffle 图标），横向图标 + 标题/副标题排布。产物 `dist/FnMusicPhone-1.0.3-release.apk`（versionCode 4，同证书）。    实测（真实 NAS 会话保留）：首页三 tab + 右上搜索、Bento 三卡（长卡内 Oh Father→小芳→红模仿 自动轮播、TOP/漫游固定）、点搜索进搜索页并可返回首页、点 TOP 播放最常听、点漫游随机开播、播放页黑胶 + 白唱臂 + 4.5 行歌词预览 + 收藏在音效旁、歌词页 13 行 + 右上暂停 + 点空白退出回播放页。
- [x] 1.0.4 首页推荐改横向滑动（2026-12-23 凌晨真机实测）：`RecSection` 改为 `LazyRow`（contentPadding 16dp、间距 10dp、顶部对齐）；「每日推荐」大卡宽 = 屏宽 87%（≈340dp，即原 170dp 的 2 倍）、高 170dp，卡内保留幻灯片与卡外圆点；「TOP歌曲」「漫游」各宽 = 屏宽 43.5%（≈170dp = 大卡一半）、同高 170dp（竖向居中：54dp 图标圆 + 17sp 标题 + 12sp 副标题），排在大卡右侧、首屏只露 26dp 边缘提示可滑，横滑一屏可达。产物 `dist/FnMusicPhone-1.0.4-release.apk`（versionCode 5，同证书）。
- [x] 1.0.1 真机反馈优化（2026-12-22 深夜，Redmi Note 12 Turbo / Android 15 实测）：① 连接页品牌标记改用青柠音乐正式 logo（`fn_logo`）；② 首页「每日推荐」整块移到问候下方顶上、去掉「为你推荐 / 换一批」文字，改成 5 张横向幻灯片自动轮播（4 秒/页、圆点指示、手动拖动时顺延）；③ 去掉首页右上角随机播放按钮；④ 播放页收藏从右上角移到「音效」胶囊旁（心形胶囊）；⑤ 歌词页右上角加播放/暂停键、点屏幕空白处退出歌词页回播放页、停留期间 `keepScreenOn` 常亮（离开即恢复）；⑥ 播放页封面改为暖白唱片机卡片（银色同心纹唱盘 + 中心旋转封面 + 右上角配重/支点银色唱臂，随播放进度从外圈 13.5° 摆向唱片中心 28.5°，切歌归零摆回；去掉参考图右下角角标）。产物 `dist/FnMusicPhone-1.0.1-release.apk`（versionCode 2，同证书）。
- [x] 1.0.6 半卡封面点缀（2026-12-23 凌晨真机实测）：新增 `MiniCover`（圆角 16dp + 细白边 + 柔投影）；「TOP歌曲」右上角出血倾斜一张最常播放歌曲封面（68dp、顺时针 12°）；「漫游」右上角扇形散开三张随机封面（54/54/58dp、-16°/14°/-4°，`remember(vm.tracks) { shuffled().take(3) }`），卡片保留图标圆 + 标题/副标题居中。产物 `dist/FnMusicPhone-1.0.6-release.apk`（versionCode 7，同证书）。
- [x] 真手机装包验收：Redmi Note 12 Turbo（Android 15）已装 1.0.1，真实 NAS（donggua 3594 首）实测首页/播放页/歌词页/流转均通过；USB 连接不稳、微信输入法偶发卡死（强停后可恢复）、密码框会切小米安全输入法（安全窗口截屏全黑属正常）。
- [x] 1.0.7 半卡改为整卡三封面扇形叠放（2026-12-23 凌晨真机实测）：`HalfTile` 去掉图标圆与副标题提示（「最常播放」「随机播放」），卡面由三张 `MiniCover` 铺满——左后/右后各 122dp 旋转 -16°/16° 出血，中间 128dp 旋转 -2° 压前；底部 78% 渐变压暗 + 左下白字标题（16sp）。TOP歌曲取最常播放前 3 首封面（不足用曲库补齐），漫游取随机 3 张。产物 `dist/FnMusicPhone-1.0.7-release.apk`（versionCode 8，同证书）。
- [x] 1.0.8 播放页/歌词页过渡动画（2026-12-23 凌晨真机实测）：`AppRoot` 的播放层由单个 `AnimatedContent`（淡入淡出 + 歌词/播放共用层）改为两层独立 `AnimatedVisibility` 纵向层叠——播放页在 `overlay ∈ {Player, PlayerQueue, Lyrics}` 时保持挂载（不销毁、不淡出），歌词页叠在其上；打开播放页/歌词页 = 自底部 `slideInVertically` 320ms `FnMotion.EaseEmphasized`，收起 = `slideOutVertically` 280/300ms `FnMotion.EaseEmphasizedIn`；全程不做透明度渐变、两层都是不透明整页，播放页↔歌词页切换不再透出主界面，返回时歌词页滑下露出底下的播放页。截图过渡中间帧 `shots/phone-108-lyrics-mid.png`、`phone-108-back-mid.png`。产物 `dist/FnMusicPhone-1.0.8-release.apk`（versionCode 9，同证书）。
- [x] 1.1.0 服务端 0.3.10 新能力接入（2026-12-23 晚真机实测，Redmi Note 12 Turbo / 真实 NAS donggua）：
  - `qn-client` 新增 `Playlist / PlaylistDetail / PlayProgressItem / ProgressEntry` 模型与 `QnBackend` 方法：`playlists / playlist / createPlaylist / updatePlaylist / deletePlaylist / addPlaylistTracks / removePlaylistTrack / reorderPlaylistTracks / progressList / putProgress / changePassword`（MockWebServer 单测 +1，共 50 项全过）。
  - 歌单：音乐库分类胶囊新增「歌单」→ `PlaylistsPane`（两列封面网格、我的歌单数、新建歌单网页内输入弹窗 `PhoneInputDialog`）；歌曲行（首页最近添加 / 音乐库 / 搜索）新增「＋」打开 `PlaylistPickerSheet` 底部弹层（我的歌单列表点即添加、底部「新建歌单并添加」）；`PlaylistDetailPane` 歌单详情（返回、封面/名称/曲目数/总时长、播放全部、删除歌单 `PhoneConfirmDialog` 确认、曲目行右侧 × 移出歌单）；返回键依次关弹层 → 关歌单详情 → 回首页。
  - 跨端续播：首页推荐区下方「继续聆听」卡（取服务端 `/progress` 最近一条 ≥5s 且离结尾 >8s、非正在播放曲；显示封面、上次听到 m:ss / 总时长、细进度条与播放圆钮），点按从记录位置接着播（`continuePlayback`，流转中先停音箱）；进度每 5s 落盘时 `PUT /progress/{trackId}`（节流）并在切歌 / 暂停 / 拖动时立即上报。
  - 自助改密：「我的」页账号卡新增「修改密码」行 → `PhoneChangePasswordDialog`（当前密码 / 新密码双玻璃输入框、自动聚焦、新密码 6–64 位即时校验「还差 N 位」与同旧密码校验、眼睛切换明文、错误显示在提示行、成功关闭并 toast 其他设备退出数）。
  - 搜索：纯空白 query 不再出现「找到 0 首」与空列表，按 `trim()` 后为空仍显示「按歌手浏览」；匹配与空态文案使用 trim 后的词。
  - 真机实测：新建歌单 → 加 2 首（封面自动取第一首）→ 详情（播放全部致迷你条切曲 / × 移出 1 首 / 删除歌单确认 → 空态）→「新建歌单并添加」→ 列表 1 首 → 删除清空；NAS 写入「想你」60s 进度 → 冷重启首页显示「继续聆听 · 上次听到 1:00 / 4:59」→ 点卡片后播放页 1:13 继续播；修改密码弹窗（旧密 abc / 新密 abc → 红字「新密码至少 6 位，还差 3 位」、保存禁用、眼睛切明文）；搜索两个空格仍显示「按歌手浏览」、「love」找到 72 首。截图 `shots/phone-110-*.png`。产物 `dist/FnMusicPhone-1.1.0-release.apk`（versionCode 10，同证书）。
- [x] 1.1.1 「继续聆听」卡限时 20 秒（2026-12-23 晚真机实测）：`HomeScreen` 新增 `resumeHidden` 状态 + `LaunchedEffect(Unit) { delay(20_000L); resumeHidden = true }`，首页进入即开始计时，到时卡片经 `AnimatedVisibility(fadeOut(tween(180)))` 淡出隐藏（离开首页再回来重新计时）；冷启动截屏 5.2s / 9.0s / 14.2s / 20.1s 卡片仍在、25.0s 已隐去（第二次冷启动 21.4s 已隐，取决于进首页耗时）；冷启动快照恢复为当前播放曲时按既有规则排除「正在播的那首」，卡片顺延显示下一条未听完进度（「突然好想你」1:00 / 4:25）。截图 `shots/phone-111-resume-show.png`、`phone-111-resume-hidden.png`。产物 `dist/FnMusicPhone-1.1.1-release.apk`（versionCode 11，同证书）。
- [x] （1.1.3 已移除，改由上方「扫一扫授权登录」替代）1.1.2 扫码连接 + 服务端 0.3.11 网页端「连接手机」二维码（2026-12-23 晚真机实测，Redmi Note 12 Turbo / 真实 NAS donggua + 本机 dev 服务端）：连接页新增「扫码连接」胶囊入口与全屏取景层 `QrScanOverlay`（CameraX 预览 + ZXing 亮度帧解码 + `QrConnect.parse`，含权限被拒引导与手电筒）；扫码成功自动填入服务器地址并可直接登录。`qn-client` 新增 `QrConnect` / `QrDecoder` 与 `QrConnectTest` 10 项（单测总数 50 → 60）；`androidx.camera:camera-{core,camera2,lifecycle,view}:1.3.4`、`com.google.zxing:core:3.5.3`；`AndroidManifest` 新增 `CAMERA` 权限与 `camera / camera.any / autofocus` 均为 `required=false`。详见上方 M1「0.3.11」与 M4 扫码连接条目。截图 `shots/phone-112-*.png`。产物 `dist/FnMusicPhone-1.1.2-release.apk`（versionCode 12，同证书）。

### M5 Windows 端
（8–12 天）

**方案对比（决策点）**

| 方案 | 核心 | 界面 | 优点 | 缺点 |
| --- | --- | --- | --- | --- |
| **A. Compose Multiplatform Desktop + qn-core（推荐）** | Rust `qn-core`（UniFFI C ABI + JNA） | Kotlin Compose 复用 `ui-core` | 与 Android 同构，核心/界面组件最大复用；一套设计系统 | Compose Desktop 打包体积较大（~80–120MB）；需处理 JNA 与线程模型 |
| B. Tauri 2 | Rust 后端（直接依赖 `qn-core`） | Web 前端（可复用 `web/` 思路） | 体积小、Rust 原生集成 | 与 Android 界面/组件不共享；WebView2 依赖系统版本 |
| C. 纯 Rust GUI（egui/Slint） | Rust | Rust | 单一语言、体积小 | 界面生态弱、与 Kotlin 设计系统脱节，不符合「Kotlin 界面」目标 |

**最终决策：采用 B（Tauri 2）**（2026-12-24）。原因：Web 端那套设计已经成熟，Tauri 直接复用 `web/` 的 HTML/CSS 版式与设计令牌，交互与网页端 100% 一致；Rust 核心（会话 / 请求 / 播放 / 歌词 / 缓存 / 队列）仍全部在 Rust 侧，界面只是 WebView2 里的视图层，无需额外 WebView 运行时（Win11 自带）。A 方案需要 Compose Desktop + JNA，界面要按 Kotlin 重写一遍，收益不足。

- **已落地（2026-12-24，Windows 0.1.0）**：`clients/windows` 为 Tauri 2 工程（`src-tauri/` Rust 核心 + `web/` 前端），界面沿用 Web 端设计令牌（左侧导航 / 中间 bento 首页与表格 / 全屏黑胶播放页 + 歌词 + 队列与歌曲信息面板 / 登录页密码 + 手机扫码 + 局域网发现）。**改造为无边框双栏布局**：无边框窗口（自绘最小化/最大化/关闭按钮；顶栏空白处与左栏 logo 可拖动，双击最大化/还原）、去掉右侧「正在播放」列改为两栏、底部播放条（位于主内容区下方，左侧栏占满窗口高度；底栏排版：左：封面 56/标题/歌手 + 下方 ♥ 收藏与「流转到小爱音箱」；中：上行 循环模式/上一首/播放暂停/下一首/音量滑杆+数值，下行 当前时间 + 进度条 + 总时长；右：三个图标——音质徽标（当前曲目格式 FLAC/MP3 等）、歌词（打开全屏播放页）、播放列表（队列）；左下角不再重复放「设置/退出登录」，统一走右上角用户菜单；首页「全部/最近添加/无损音质/收藏」分类胶囊与左上角「菜单」小标题已移除；底栏歌名与歌手同一行不显示专辑；首页仅保留两行 4 张卡片——为你推荐（取服务端 /api/v1/recommend）/ 漫游播放（右侧随机封面点缀）/ 继续聆听 / 全部歌曲；搜索改前端本地过滤（服务端搜索 2s+ → 即时）；歌词服务端无数据时回退公共 lrclib.net 并缓存）。播放引擎 `rodio`（默认 claxon/lewton + symphonia 的 mp3/aac/mp4；FLAC/Vorbis/WAV 额外启用 `symphonia-flac/vorbis/wav` 以取得更快的解码与 seek 基础），直放 FLAC/MP3/WAV/OGG/Vorbis，AAC/ALAC/APE 等走服务端转码，失败自动降级 MP3 320→128，解码 panic 兜底。**进度拖动**：`Sink::try_seek` 失败（rodio 的 `ReadSeekSource::byte_len()` 返回 None，symphonia FLAC demuxer 判为 Unseekable）时回退为「重开缓存文件 + 解码快进到目标位置」，`base_ms` 记录偏移，等待超时放宽到 15s；实测 FLAC 跳到 200s 在 debug 约 4.9s、release 约 1s 内完成。**高 DPI**：启动时调用 `SetProcessDpiAwarenessContext(PER_MONITOR_AWARE_V2)`（失败回退 `SetProcessDPIAware`），本机 4K + 150% 下窗口 1360×900 逻辑 = 2062×1363 物理，CSS 视口 1360×900、dpr 1.5，最大化后 CSS 2560×1392，三栏不再被响应式折成窄屏。会话持久化 `%APPDATA%/QingNingMusic/session.json`，音频缓存 `%LOCALAPPDATA%/QingNingMusic/cache/audio`。产品化：`tauri.conf.json`（无边框 `decorations: false`、`--no-sandbox` 适配 Administrator 账户）、应用图标、MSI 打包（`dist/QingNingMusic-Windows-0.1.0-x64.msi`，4.87 MiB，sha256 `c12e11f23087b27e9e05631ff2b2566ea8037c394ac9f73789b425057736ca7b`；Release exe 11 MB）；**2026-12-24 夜间八（Windows 0.1.1）**：① 更新检查改为服务端优先 + GitHub Release `versions.json` 兜底，按语义化版本比较（仅远端更高才提示更新）；设置页新增「下载并安装」自动更新（流式下载 + 进度事件 + SHA-256 校验 → `msiexec /passive /norestart AUTOLAUNCHAPP=1` → 应用退出并自动重启新版本）；② 单实例（命名互斥体 + 唤起已有主窗口）；③ 开机自启开关（注册表 `HKCU\...\Run`，带 `--autostart` 启动后直接隐藏到托盘）；④ 全局媒体键（`RegisterHotKey` 注册 播放暂停/上一首/下一首/停止 + SMTC 系统媒体卡片显示曲目/歌手/专辑/时间轴/播放状态）；⑤ 曲库多选（行勾选、全选、已选操作条：播放所选 / 批量添加到歌单 / 取消选择）；⑥ 播放队列拖拽排序（`queue_reorder`，保持当前曲不变，流转模式同步索引）；⑦ MSI 安装包：应用名/快捷方式/安装目录改为中文「青柠音乐」（包名、二进制与附件仍为 `QingNingMusic`），WiX 固定 UpgradeCode 支持覆盖升级，安装界面中文本地化（`wix/zh-CN.wxl`），升级时始终重建桌面快捷方式。**发布（2026-12-24）**：GitHub Release `v2026.12.24` 首发 Windows 0.1.0（附件 `QingNingMusic-Windows-0.1.0-x64.msi` + 全端合集 + `versions.json`），NAS `//192.168.5.6/软件/青柠音乐/` 已同步。**2026-12-24 夜间二轮**：① 修复播放页切歌假死——播放相关 Tauri 命令全部改为 `async`（阻塞线程池），移除 rodio `Sink::try_seek`（源停止时 SeekOrder 无人消费会永久阻塞音频线程），seek 统一「重开缓存文件 + 解码快进」；② 播放页去掉「收起」文字只留圆形箭头，胶囊行收藏旁新增一键流转小爱音箱开关（不弹设备选择，沿用已选音箱直接开/关）；③ 底栏右侧音质徽标与歌词/播放列表按钮统一 34px 高度，歌词图标改为圆角方框「词」；④ 首页改两行交错六卡：第一行 2:1:1（为你推荐：4 张封面扇形 + 前 3 首曲目列表 / 漫游播放 / 全部歌曲），第二行 1:2:2（继续聆听 / 我的歌单 / 艺术家），窄屏自动折 2 列/单列。**小爱流转对齐 Web 端**（2026-12-24 晚）：流转后本机不播放，播放器 UI（曲目/进度/歌词/播放状态/音量）跟随小爱音箱（`/cast/live` 约 1s 轮询 + 本地时钟平滑）；播放暂停（`/cast/pause|resume`）、音量/静音（`/cast/volume`，保留本机音量偏好）、上一首/下一首（>3s 重放、≤3s 上一曲）、点歌/播放全部/漫游/队列点选全部发给音箱，自然播完按列表/随机自动续播；取消流转或停止流转后本机从音箱当前进度接回（Rust `play_list_from` + `pending_seek_ms`）；重启应用自动接管仍在进行的流转。真机 Xiaomi Sound Pro 全链路验证。播放页顶栏加入窗口拖拽区（可拖动/双击最大化还原）。**2026-12-24 夜间四**：播放模式补全三态（列表循环/单曲循环/随机）；修复设置页「检查更新」「打开下载页」缺图标（补 `i-update`/`i-link`）；关闭按钮与 Alt+F4 隐藏到系统托盘继续播放，托盘菜单含 显示主界面/播放暂停/上一首/下一首/退出；最小化到任务栏后悬停缩略图工具栏提供 上一首/播放暂停/下一首（`ITaskbarList3::ThumbBarAddButtons` + 窗口子类化，资源管理器重启自动恢复）；右上角最小化左侧新增精简模式（320×64 无白边置顶迷你条，含封面/歌名/上一首/播放暂停/下一首/还原）。任务栏悬停缩略图改为当前曲封面（无曲目显示 256px 高清 logo，DWM iconic thumbnail）；修复流转中切换音箱不停旧音箱的问题（先 cast_stop 再选设备并重推当前曲）。**2026-12-24 夜间六**：新增桌面歌词浮窗（透明置顶歌词条 + 悬停控制条：配色/上一首/播放暂停/下一首/快退快进/锁定鼠标穿透/字号与 4 套配色设置/关闭，底栏「词」按钮与托盘「桌面歌词」为入口）；删除流转弹层多余提示。任务栏缩略图 logo 铺满（放大裁掉圆角+红底）；桌面歌词默认改为深色配色（rgba(24,22,30,.94) + 白字 + #FF4D6A 音符），修复设置面板配色色块全部显示为灰色的问题（补 `--sw-fg` 文字色预览点）。已真机验收：登录/自动登录、首页/全部歌曲/专辑/艺术家/歌单/收藏/最近播放/搜索（大库分页 200/120）、流转到小爱音箱（状态/设备列表/切换设备/推送并自动暂停本机/停止流转，真机 Xiaomi Sound Pro 验证）、播放/暂停/上下首/自动续播、底部进度条拖动 seek（01:43 生效）、音量、收藏、歌单增删改、歌词/队列抽屉、全屏播放页、设置（服务端 0.3.13 / 客户端 0.1.0 / 检查更新）、退出登录、手机扫码登录全链路（scan → approve → 自动进主界面）、无边框窗口拖动与最小化/最大化/还原/关闭、双击最大化/还原。
- **发布（2026-12-24 夜间）**：Windows 0.1.1 已提交（`42be892`）、推送 main、GitHub Release `v2026.12.24-2`（Latest，附件 `QingNingMusic-Windows-0.1.1-x64.msi` 4.92 MiB sha256 `e4a3e381fce0048b3ebfe128cd0a15853972622cf85e46d64f0989fa546dd3e0` + 服务端 0.3.13 fpk + 5 个 APK + `versions.json` 含 windows 0.1.1 与 sha256）；NAS `//192.168.5.6/软件/青柠音乐/` 已同步并清理旧 0.1.0 MSI。文档中已去掉第三方界面表述。
- **发布（2026-12-25 凌晨，Windows 0.1.2）**：修复播放页偶发整页上移的 bug —— 全屏播放页浮层 `.player` 虽为 `overflow:hidden`，但背景层 `.player__bg`（`inset:-64px` + `transform:scale(1.12)`）向四周溢出（纵向 126px / 横向 153px），使浮层实际成为可滚动容器（`scrollHeight 1026 > clientHeight 900`）；一旦被浏览器自动滚动（滚动锚定 / 聚焦 / 拖选等）就停在偏移位置（截图实测恰好为最大 126px），表现为顶栏与收起按钮被顶出窗口、底部空出 126px，直到重新打开播放页（`openPlayer` 会复位 `scrollTop`）才恢复。修复：`.player` 改为 `overflow:hidden; overflow:clip`（彻底不可滚动），`closePlayer` 同步复位滚动；无头 Chromium 1360×900 复现验证（强制 `scrollTop=9999` 仍为 0）。产物 `dist/QingNingMusic-Windows-0.1.2-x64.msi`（4.92 MiB，sha256 `3328d78b5e15091435d0a4d946531b4da57e94e01f7d51646d111e7e2be68008`），`versions.json` windows 通道 102 / 0.1.2。
- **Android 各端实拍截图补充（2026-12-25 凌晨）**：真机抓取并压缩入库 `docs/screenshots/`：手机端 1.1.8（`phone-home/player/lyrics/mine.jpg`，Redmi Note 12 Turbo，真实 NAS donggua 3594 首）、平板端 1.0.12（`pad-home/player/settings.jpg`，Xiaomi Pad 5 横屏双栏）、电视端 1.8.4（`tv-home/player.jpg`，HK1 Box 1920×1080 遥控器焦点 + 歌词页）、车机端 0.9.33（`car-home/player/driving.jpg`，平板以 `wm size 1920x1080 / density 320` 模拟车机屏，测完已 `wm size reset`/`wm density reset` 恢复 1600×2560/360）；README 新增「界面截图（Android 各端）」章节，Release `v2026.12.25` 说明同步补充。
- 播放引擎选型（M5 首先验证）：① Rust `symphonia` 解码 + `cpal` 输出（放进 `qn-core` 可选 feature）；② Kotlin 侧 `VLCJ`/`JavaFX Media`。目标：FLAC/MP3/AAC/ALAC/APE/DSD 兼容与 `Range` 流式；倾向 ①，与核心同语言、易测试。
- 系统集成：系统托盘、全局快捷键/媒体键（SMTC）、窗口最小化到托盘、单实例、开机自启（可选）、通知。
- 打包：`jpackage` 生成 MSI（用户要求：**一律 MSI 正式安装版，不要便携版**）；自动更新走 GitHub Release（下载 MSI 校验 SHA-256 后静默升级或提示）。
- 功能对齐 TV 端 + 桌面特性（大库表格视图、多选队列、拖拽排序队列、全局搜索）。
- **小爱音箱流转（重点端）**：播放页 / 迷你播放条 / 托盘菜单均可「流转到小爱音箱」；`qn-core` 暴露 `cast_*`，与平板端交互一致（推送、暂停/继续、上下首、自动续播、取消回到本机）。

### M6 收尾与 1.0（3–5 天，✅ 2026-12-25 完成 —— 1.0.0 已发布）

**6.1 更新统一** ✅ 2026-12-25 完成
- 服务端 `/api/v1/client/version`：新增 GitHub Release `versions.json` 兜底（`server/src/update.rs`：`clients.json` 缺失 / 损坏 / 无该平台时自动推导，多源并发竞速 GitHub 直连 + gh-proxy 镜像，成功缓存 10 分钟 / 失败 30 秒；`QN_VERSIONS_FALLBACK=off` 可关闭、`QN_VERSIONS_URLS` 可覆盖源）；响应新增 `asset / sha256 / source`。因此常规发版无需再手工维护 NAS `data/clients.json`（它保留作覆盖版本 / 强制更新 / 灰度渠道）。实测本地服务端对真实 GitHub `versions.json` 返回 windows 0.1.2 / 102 + sha256，pad / tv / tvLegacy / car / phone 全部正确。
- Windows `check_update`：使用服务端返回的 `sha256`；改为真正的「服务端优先」——服务端有可用条目就不再访问 GitHub，失败才回退 `versions.json`。
- Android 五端 `AppUpdater`：新增「先问已连接服务端 `/api/v1/client/version`（platform = CHANNEL 小写，会话地址读 `qn_session/currentUrl`，TV 兼容版回退 `fncar/host`）→ 失败再并发竞速 GitHub / gh-proxy」，下载仍走 GitHub / 镜像。五端 `compileReleaseKotlin` 通过。
- 测试：`network_test.py` 112 → **131 项**（新增 19 项兜底用例：平台映射、clients.json 优先、内存缓存、源全失败快速回落、关闭兜底）；服务端 Rust 单测 33 + 1 通过；Windows `cargo test` 3 项通过。
- 可选英文版 MSI：不做（2026-12-27 决定，只服务中文社区）。
- **Web 设置页「客户端下载」卡片（2026-12-25 晚）**：设置页「关于」卡片之前新增「客户端下载」卡片（用户选定方案 A 两列下载磁贴，设计稿 `design/web-settings-downloads.html`）：6 个客户端磁贴（Windows 桌面端 / Android 手机 / 平板 / TV / TV 兼容版（带「Android 5/6 老电视」标签）/ 车机）+ 底部「飞牛 NAS 服务端 fpk」胶囊 + 「全部版本与更新说明 ↗」链接 + 「链接始终指向最新版本」提示；整块磁贴为 `<a target="_blank">` 超链接，hover 珊瑚色描边 + 图标/下载圆钮变主题红，窄屏（≤560px）自动单列。数据来自新公开接口 `GET /api/v1/client/downloads`（复用 `clients.json` → GitHub `versions.json` 兜底；返回 6 项 `name/hint/tag/version/size/url/sha256/source` + `server` fpk + `releaseUrl`）；`client/version` 响应同步新增 `size`；`tools/make_versions_json.py` 生成 `versions.json` 时新增各通道 `size` 与 `server` 条目。`network_test` 131 → **142 项**（新增 downloads 11 项）；无头 Chromium 1440×900 与 390×844 实测：卡片位于「关于」之前、6 磁贴 6 链接、无横向溢出、窄屏单列；服务端单测 34 + 1 通过。注意：当前已发布的 `v2026.12.25` 的 `versions.json` 还没有 `size`/`server` 字段 —— 本地/升级前显示「类型 · 版本」不显示大小、服务端链接用本进程版本拼 fpk 名；1.0.0 发布（重新生成 versions.json）后大小与服务端版本自动显示。

**6.2 跨端一致性** ✅ 审计完成（2026-12-25）
- 接口层：Android 五端（`qn-client`）与 Windows 调用的账号数据接口一致（favorites / history / playlists / recommend / search / lyrics / cast / auth / qr / client/version），均以服务端账号数据为准；服务端回归 `social_test` 66、`accounts_test` 53、`qrlogin_test` 70、`external_access_test` 24 全过。
- 功能差异按产品决策保留并写入用户手册「功能对照表」：歌单管理仅 手机 / Windows / Web；小爱流转 手机 / 平板 / Windows / Web（TV、车机不做）；TV 兼容版无网络回调（`onNetworkChanged`）按老设备简化；跨端进度同步已下线不再恢复。
- 错误文案：Android 统一在 `qn-client/Errors.kt`（`ErrorKind` → 用户可读中文），Windows 在 `api.rs::ApiErr`；均为可读中文，不暴露原始异常。
- 多服务端切换界面：当前各端为「单会话单服务端」（`QnRouter` 负责同一服务端的多地址选路 / 回退，见 `docs/NETWORK.md`）；多服务端并存切换 UI 未做，列入 M7 backlog（不影响 1.0）。

**6.3 文档** ✅ 2026-12-25 完成
- 新增 `docs/USER_GUIDE.md`（用户手册：安装、连接与登录、更新机制、功能对照表、常见问题、数据与隐私）
- 新增 `docs/DEVELOPMENT.md`（开发与发布：仓库结构、各端构建（含 WiX 重链）、qn-client、测试清单、clients.json 与版本兜底、发布流程、约定）
- 新增 `docs/CHANGELOG.md`（服务端 0.2.x → 1.0.0 API 变更 + 客户端版本记录）
- 新增 `docs/RELEASE_CHECKLIST.md`（1.0.0 版本矩阵、发布前检查单、发布步骤、回滚预案）
- 同步更新 `README.md`、`docs/API.md`、`fnos/README.md` 的更新检查说明。

**6.4 1.0.0 发布矩阵与回滚** ✅ 2026-12-25 已发布（Release `v2026.12.25-2`）
- 版本矩阵：服务端 **1.0.0**（`QingNingMusic_1.0.0_x86.fpk`）、Windows **1.0.0**（versionCode 10000，`QingNingMusic-Windows-1.0.0-x64.msi`）、Android 各端 **2.0.0**（phone 19 / pad 14 / tv 45 / tvLegacy 42 / car 50：`QingNingMusic-Phone-2.0.0-release.apk` / `QingNingMusic-HD-2.0.0-release.apk` / `QingNingMusic-TV-2.0.0-release.apk` / `QingNingMusic-TV-2.0.0-legacy-release.apk` / `QingNingMusic-Car-2.0.0-release.apk`）；`versions.json` 含各通道 `size` 与 `server` 条目。
- 飞牛应用中心介绍更新：显示名改为「**青柠音乐**」，`manifest.desc` 改为提炼后的 5 条卖点（无损直放弱网转码 / 歌词封面补全 / 六端同听 / 小爱流转 / 数据在自己 NAS）；新增 8 张 1920×1080 宣传图（`docs/store/promo-01..08.jpg`，源文件 `design/promo/`，生成脚本 `design/make_promo.py`），按「应用介绍」卡片风格（深色底 + 大标题卖点 + 真实界面截图）制作。
- 发布步骤 / 检查单 / 回滚预案见 `docs/RELEASE_CHECKLIST.md`（已执行完毕）。

### M7 持续迭代（1.0 之后，无固定排期）

#### 2026-12-27 全代码审查修复计划

> 基于提交 `cd41a89` 的全仓只读审查，按轻重缓急排序。本轮在本地修改、构建与真机验证，经用户确认后提交推送（提交 `2b83744`、`4e9cbf5`）；2026-12-27 随服务端 1.0.4 / Android 2.0.4 / Windows 1.0.1 发布（Release `v2026.12.27-2`）并同步 NAS；浏览器补验 P2-3 时修复 Web 歌单行变量与排序按钮可见性，追加服务端补丁 1.0.5（Release `v2026.12.27-3`）。
**真机验收记录（2026-12-27）**：手机 fe1de91a（2.0.2）、平板 fa705e3e（2.0.3）、HK1 电视（TV 兼容版 2.0.1）安装最新 Release 构建，连本地生态版 dev 服务端（192.168.5.17:58300，8 首测试曲 + mock 小米云 59080）：TV 兼容版登录 / 曲库 / 收藏 / 播放 / 更新检查（已是最新）通过；手机 / 平板更新检查（clients.json 规范通道命中「已是最新版本」）通过；手机单曲循环自然播完退出、手动切歌不误退出、流转 + 1 分钟定时到点停音箱并退出通过；平板歌单新建 → 加 2 首 → 改名 → 上下移（服务端曲序一致）→ 移出 → 删除通过；平板自然播完退出通过；服务端内嵌 Web 新资源（`sw.js` `qn-shell-`、`app.js` `castSetPlaying`、`index.html` `i-up`）确认已随最新二进制生效。测后手机 / 平板 / 电视均切回真实 NAS（donggua 3621 首）。

| 编号 | 优先级 | 审查发现 | 影响 / 位置 | 处理计划 | 验收标准 | 状态 |
| --- | --- | --- | --- | --- | --- | --- |
| P0-1 | P0 | TV 兼容版仍调用旧 `/music/api/v1` 与 `user/password-login` | TV 兼容版；无法对接生态版服务端 | 保留 Android 5/6 UI，改接共享 `qn-client`；迁移会话、Bearer 媒体鉴权与服务端地址探测 | Release 构建通过；源码不再含旧 API 路径；真机连接生态版登录/曲库回归 | ✅ 本地迁移与构建通过；2026-12-27 真机验证通过（HK1 电视安装 2.0.1 连接生态版服务端：admin 登录、8 首曲库 / 推荐 / 收藏 / 播放正常；界面与扫码页文案同步改为「青柠音乐」服务端）；已随 Android 2.0.4 发布（`v2026.12.27-2`） |
| P1-1 | P1 | Android 五端分页把请求异常当作空页 | 手机 / 平板 / TV / TV 兼容版 / 车机；可能截断曲库并覆盖快照 | 让分页请求失败显式抛错；只有服务端成功返回空页才结束；失败保留旧快照 | 注入中途失败测试；成功分页仍全量；失败不得保存不完整结果 | ✅ 本地实现与构建通过（`qn-client` 分页单测 + 五端编译通过） |
| P1-2 | P1 | 服务端扫描部分读取错误可能被缺失对账误认为歌曲删除 | `server/src/library.rs`；权限 / I/O / 挂载异常有误判风险 | 追踪扫描错误传播与删除对账边界；扫描不完整时跳过破坏性对账 | 模拟权限 / I/O 错误测试，数据库既有歌曲不被误删 | ✅ 本地实现与单测通过（读取错误记录 + 不完整时跳过 missing，`cargo test` 37+1 通过） |
| P1-3 | P1 | 收藏 / 历史 / 歌单请求失败有空集合兜底 | Android 五端 + Windows；可能清空旧状态并写入快照 | 审计请求结果与快照写入；仅成功响应更新状态 | 请求失败保留旧状态；成功空列表仍可清空；回归通过 | ✅ 本地实现与构建通过（收藏/历史抛错保留旧状态；Windows `load_library` 失败不覆盖前端） |
| P1-4 | P1 | 大曲库存在硬上限 | Android 歌曲约 2 万 / 收藏约 1 万；Windows 歌曲约 3 万 / 专辑约 6 千；艺术家详情约 5 千 | 改为完整分页拉取或明确降级提示，去掉静默截断 | 超阈值模拟不丢数据、无静默截断 | ✅ 本地实现与单测通过（移除固定页数上限；收藏/Windows 分页测试 + 艺术家曲目合并翻页） |
| P2-1 | P2 | 定时关闭到点后 `castStop()` 仅等 3 秒，超时仍退出本机 | 手机 / 平板；音箱可能继续播放 | 新增 `qn-client` `stopCastWithTimeout` 明确区分 Stopped / Failed / Timeout（重抛 CancellationException，避免超时被 `runCatching` 吞成失败）；上限 5 秒；失败或超时在退出前 Toast 明确提示音箱可能仍在播放，不假装已停 | 延迟与失败模拟测试；状态和提示一致 | ✅ 本地实现与单测通过（`CastStopTest` 3 项 + 两端 Release 构建）；2026-12-27 真机验证通过（手机流转到 mock 客厅小爱 + 自定义 1 分钟定时 → 到点 `castStop` 下发 pause/stop、mock `status=0` 音箱已停，随后应用退出且无失败提示）；失败 / 超时提示分支由单测覆盖 |
| P2-2 | P2 | 「播完当前歌曲」依赖进度跳变，未区分手动切歌与自然结束 | 手机 / 平板定时关闭 | `PlaybackService` 内真实 ExoPlayer 监听 `onMediaItemTransition`（仅 AUTO / REPEAT 视为自然播完，SEEK / PLAYLIST_CHANGED 不算）→ `PlaybackBridge.dispatchTrackEnded`（MediaController 在单曲循环时收不到 transition，真机验证时发现并修正）；定时关闭改由自然结束回调触发，手动切歌只把跟踪目标改到新曲；流转模式由 `castDoEnded` 判定 `lc.trackId` | 手动切歌不触发；自然结束只触发一次 | ✅ 2026-12-27 真机验证通过（手机单曲循环「长曲测试 A」：手动切下一首不退出并显示红色「本曲后」胶囊，切歌后新曲 Lemon Tree 自然播完触发退出；平板「这些那些 → 长曲测试 B」自然播完退出并释放播放服务） |
| P2-3 | P2 | 歌单异步请求返回未校验目标 ID；改名 / 排序待补齐 | 平板 / Web 歌单 | 平板 `openPlaylist` 用请求代次 + 返回校验 id，关闭时作废在途请求；移出/加歌返回同样校验目标歌单。Web 歌单操作返回时校验 `currentPlaylistId`。两端补齐改名（`PUT /playlists/{id}`，输入弹窗支持明文与预填）与曲目排序（平板「调整顺序」↑↓、Web 行内 ↑↓，调用 `PUT /tracks/order`，失败回滚） | 快速切换不串数据；改名 / 排序可用 | ✅ 平板真机验证通过（2.0.4）；浏览器验证通过（2026-12-27 发现并修复 1.0.4 Web 端 `trackRowHtml` 未定义变量与排序按钮不可见，随服务端 1.0.5 发布） |
| P2-4 | P2 | Web 流转播放 / 暂停语义不明确 | `web/app.js` | 拆出幂等 `castSetPlaying(true/false)`，按钮切换继续走 `castTogglePlay`；媒体键 `play` / `pause` 各自走明确语义，并同步 `mediaSession.playbackState`（含本机播放） | 播放、暂停、状态一致 | ✅ 浏览器验证通过（2026-12-27：本机媒体键 `play` / `pause` 语义正确；流转模式暂停 / 恢复走 `castSetPlaying` 与 mock 小爱联调通过） |
| P2-5 | P2 | PWA 清理缓存可能波及非自有缓存 | `web/sw.js` | 统一 `CACHE_PREFIX = 'qn-shell-'`，activate 只删该前缀下的旧缓存；离线兜底只查自有缓存 | 非自有 Cache Storage 数据保留 | ✅ 本地实现与语法校验通过 |
| P3-1 | P3 | 各端更新渠道来源不统一 | 更新检查链路 | 服务端统一规范平台 / 渠道（`phone/pad/car/tv/windows` + `release/legacy`，兼容 `hd` / `tvlegacy` 参数与旧 `clients.json` 键）；Android 五端按规范名询问并优先用服务端 / `versions.json` 的下载地址、提供 `sha256` 时校验包；Windows 回退时优先用条目 `url`；`make_versions_json.py` 为 APK 补 `sha256` | 渠道 / 版本 / 下载链接一致 | ✅ 本地实现与测试通过（`update.rs` 单测 + `network_test.py` 172 项 + Windows `cargo test` 6 项 + Android 五端 Release 构建） |
| P3-2 | P3 | main 与 tag 同时推送可能重复触发构建 | `.github/workflows/ci.yml`、`docker.yml` | `ci.yml` 触发去掉 tag 并加 concurrency；飞牛 fpk 打包拆到 `fnos.yml`（`server-v*` tag / 手动触发）；`docker.yml` 去掉 `v*` / `server-v*` tag 触发（随 `main` 路径变更构建，保留 `workflow_dispatch`） | 单次发布只构建一次 | ✅ 已随 1.0.4 / 1.0.5 发布验证：CI / Docker 随 main 推送各构建一次，旧提交的排队运行被新提交并发取消 |
| P3-3 | P3 | TV 兼容版及部分文档与实际行为不一致 | 文档 | 同步 README / USER_GUIDE / API / DEVELOPMENT / RELEASE_CHECKLIST / CHANGELOG：TV 兼容版迁移生态接口、更新渠道规范化与 SHA-256、平板与 Web 歌单改名/排序、定时关闭新行为、CI/fnos/Docker 触发变化 | 文档与当前代码行为一致 | ✅ 已完成并随 1.0.4 / 2.0.4 发布 |

- **2026-12-27 歌词长行与歌词 / 封面服务端化（已发布：服务端 1.0.6 / Android 2.0.5 / Windows 1.0.2，Release `v2026.12.27-4`）**：
  - 问题：手机端英文歌词单行过长被省略号截断（其他 Android 端同样单行截断；Windows 桌面歌词条超长单行省略）。
  - 修复：手机 / 平板 / TV / TV 兼容版 `ScrollingLyric` 用 `TextMeasurer` 按可用宽度预量每行，超宽自动换行（默认最多 3 行，全屏歌词页 4 行、播放页 2–3 行），行高按换行数自适应，滚动目标按行高前缀和计算像素偏移；保留紧凑 / 沉浸形变与帧外推；车机 `ScrollingLyric` 同样支持换行，驾驶态单行槽位随当前行换行数平滑增高；Windows 桌面歌词条超宽改两行居中（20–24px）。
  - 统一来源：Android 五端 `OnlineAssets` 移除直连 QQ 音乐 / 网易云的搜索、歌词、封面下载（各端 463 行 → 约 230 行），歌词统一走 `/api/v1/lyrics/{id}`，缺封面曲目通过 `qn-client` 新增的 `enrichTrack`（`POST /api/v1/tracks/{id}/enrich`）由服务端匹配后下载封面并本地缓存（系统媒体通知仍需本地文件）；ViewModel `loadLyric` 只走「本机缓存 → 服务端」；Windows `lyric_get` 移除 lrclib 直连、新增 `enrich_track` 命令在播放缺封面曲目时请服务端补全；Web 端此前已全部走服务端。服务端 `online.rs` 为同曲目补全加异步锁，避免多端并发重复请求外部接口。
  - 验证：手机真机（fe1de91a，真实 NAS 1.0.5）播放 SZA《Love Language》——播放页与全屏歌词页 2–3 行长句完整显示、无截断无重叠；缺封面曲目播放时日志确认走服务端补全接口（`cover server miss` 表示服务端确认无匹配）；`qn-client` 单测（含 `enrichTrack`）、服务端 `cargo test` 39+1、Windows `cargo test` 6、Android 五端 Release 构建通过。
  - 发版前真机复验（2026-12-27，真实 NAS 1.0.5）：平板端 fa705e3e 播放《Love Language》——播放页 66 字长句单行完整、沉浸歌词页自动换 2 行无重叠，其它长句（如 "When you know the difference between me and chickens"）也自动换行；播放缺封面曲目《Is It Really Over》后服务端补全接口 0.02s 返回（已由客户端触发并写入 tried 标记），无匹配时显示渐变占位；车机端装在同一平板：左栏当前行 2 行完整、播放页长句完整、驾驶模式单行槽位自动增高显示 2 行；TV 兼容版（HK1 192.168.5.27）：播放《See You Again》播放页 61 字长句换 2 行、沉浸歌词页多处长句 2 行显示，封面 / 歌词均来自服务端。平板验证前后系统参数（自动旋转 / 旋转角 / 字体缩放 / 熄屏超时 / 输入法 / 分辨率密度）完全一致，无需还原。
- **2026-12-27 Windows 1.0.3（已发布，Release `v2026.12.27-5`）**：
  - 任务栏悬停预览播放控件（上一首 / 播放暂停 / 下一首）时有时无：`taskbar.rs` 在窗口 setup 阶段立即调用 `ITaskbarList3::ThumbBarAddButtons`，且窗口子类只处理了资源管理器重启广播 `TaskbarCreated`，没有处理任务栏按钮创建消息 `TaskbarButtonCreated`。按钮添加过早会失效，能否出现取决于任务栏按钮创建时机（开机自启 `--autostart` 先隐藏启动、稍后从托盘显示等场景易缺失）。修复：注册 `TaskbarButtonCreated`，收到后（首次显示 / 从托盘重新显示 / 资源管理器重启）再 `ThumbBarAddButtons`；`TaskbarCreated` 仅重置 `ADDED` 状态，初始化阶段保留一次兜底尝试。
  - 精简模式迷你条封面显示不全：`renderMiniBar` 直接把 `applyCover(art, t, 240)` 画在 40×40 的 `#miniArt`（`.minibar__art`）上，有真实封面时 `<img>` 没有 `.cv` 尺寸约束按原图居中溢出被裁切；生成式占位封面也因 `.minibar__art` 非定位容器导致 `.cv-initial` 错位。修复：在 `#miniArt` 内维护 `.cv` 子容器再对其 `applyCover`。
  - 验证：`cargo test` 6 项通过；真机启动新构建 exe，播放《Smoking on my Ex Pack》进入精简模式封面按 40×40 圆角完整显示，迷你条点下一首切《蒲公英的约定》封面正常更新；悬停任务栏图标预览显示歌曲封面 + 上一首 / 暂停 / 下一首三个按钮。产物 `dist/QingNingMusic-Windows-1.0.3-x64.msi`（5,156,864B，sha256 `34c7751411bf525a2cfc2a4ab61ef2a323f2899faa6cb3e06e59925f257f7661`），`msiexec /a` 解包 exe FileVersion/ProductVersion 1.0.3、哈希 `fb8fdfae…5511a` 与构建产物一致；WiX 重链桌面快捷方式条件已改 `1`。已提交推送 `f4976c2`；Release `v2026.12.27-5`（Latest，8 附件，含 5 APK 2.0.5 + MSI 1.0.3 + fpk 1.0.6 + versions.json，windows 条目 1.0.3 / 10003）；NAS 同步 MSI 1.0.3 与 versions.json 哈希一致，旧版 1.0.2 MSI 移入「旧版归档」。
- **2026-12-28 TV 兼容版 2.0.6（已发布，Release `v2026.12.28`）**：
  - 问题：用户反馈 TV 兼容版扫码提示「不是青柠音乐的二维码」。原因：`tv-app-legacy` 连接页仍沿用旧的局域网扫码方案（`QrLoginServer` 起本地 HTTP 服务，二维码内容为 `http://<电视IP>:<随机端口>/<token>` 手机网页登录页），而手机端扫码只接受服务端统一扫码登录的 `qingning://login?code=<32 位登录码>`（`QrLoginCode.parse`）。
  - 修复：`ConnectScreen` 对齐 TV 正式版的服务端统一扫码登录（上次保存地址 + 局域网 UDP 发现候选服务端 → `POST /api/v1/auth/qr`（kind=tv）→ `QrLoginFlow` 轮询 → 手机「我的 → 扫一扫」确认后服务端签发会话 token）；`FnMusicApi.loginWithToken` / `LibraryRepository.connectWithToken` / `TvViewModel.connectWithToken` 用 token 接管会话（密码不经过电视）；删除旧 `QrLoginServer.kt`；版本 2.0.6（versionCode tvLegacy 46）。
  - 验证：Android 6.0 TV 模拟器（tv6，1920×1080）装 2.0.6 APK 连真实 NAS `192.168.5.6:58300`：连接页显示新文案与二维码，logcat `qr login code=4c69bd9e… base=http://192.168.5.6:58300 kind=tv`，界面「等待手机扫码…」；服务端 `POST /api/v1/auth/qr` 返回 `qr=qingning://login?code=<32hex>` 与手机端解析规则一致。APK `app-release.apk` 16,493,837B sha256 `e63334f7bdbcbae575a9368a24a288675d1c12c9f43d62c92c49402a3f6f5595`（aapt versionCode 46 / versionName 2.0.6）。
  - 发布：提交 `4916800`；Release `v2026.12.28`（Latest，8 附件：5 APK 含 `QingNingMusic-TV-2.0.6-legacy-release.apk` 2.0.6 + MSI 1.0.3 + fpk 1.0.6 + versions.json）；`versions.json` tvLegacy 更新为 2.0.6 / versionCode 46 / sha256 `e63334f7…f5595` / 16,493,837；NAS `//192.168.5.6/软件/青柠音乐/` 已同步新 APK 与 versions.json（全部 sha256 与本地一致），旧版 `QingNingMusic-TV-2.0.5-legacy-release.apk` 移入「旧版归档」；公网 latest 链接 200，远程 versions.json tvLegacy 2.0.6 / 46 / `e63334f7…`。
- **2026-12-28 服务端 1.0.7 / 手机·平板 2.0.6 / Windows 1.0.4（已发布 `v2026.12.28-2`）**：
  - 问题：用户反馈《最长的电影》获取不到歌词。排查：NAS 真实曲库该曲目请求 `/api/v1/lyrics/{id}` 返回 `source: "local"`，内容为 264 字伴奏说明文字（`风格：嘻哈说唱 Hip Hop/Rap … Beat Maker : Chen_NoMoney`，无 `[mm:ss]` 时间轴），各端 `parseLrc` 解析为 0 行；`GET /api/v1/lyrics` 此前对本地同名 `.lrc` 不做任何校验（`local_lyric_text` 非空即返回），导致在线 QQ / 网易云匹配永远不会触发。
  - 修复：新增 `local_lyric_ok`（只认带时间轴的有效歌词）与 `local_lyric_state`；`get_lyrics`、`fetch_lyric_now`、`enrich_track`、`run_enrich` 全部改用有效本地歌词判定；本地 `.lrc` 无效时忽略旧的 `lyric_done` 再在线试一次，在线仍无歌词则记 `online_meta.source = "local-bad"` 防重复请求（`lyric_pending`）。
  - 验证：`cargo test` 41+1 通过（新增 `local_lyric_must_have_timestamps`、`lyric_pending_retries_bad_local_once`）；临时曲库（同名 `最长的电影.mp3` + 无效 `最长的电影.lrc`）启动调试版服务端，`GET /api/v1/lyrics/{id}` 返回 `source: qq`、945 字《最长的电影》歌词，二次请求命中缓存；模拟旧 `online_meta`（`lyric_done=1`、`source=qq`）同样能重新拉取并写回正确 `matched_id`。
  - **账号级「流转到小爱音箱」开关（同日实现，用户拍板：最高权限管理员始终允许不可关闭；关闭时该账号正在流转的自动停止并释放占用；各客户端入口一起隐藏）**：
    - 服务端：`users.cast_enabled`（迁移 v6，老账号默认 1）；`list_users` / `user_public_at` / 登录 / `me` 返回 `castEnabled`（最高权限管理员恒为 true）；新增 `POST /api/v1/users/{id}/cast`（`{ enabled }` → `{ user, castStopped }`；管理员，最高权限管理员不可改 400、不能改自己 400、后设管理员仅最高权限管理员可改 403）；关闭时若该账号为当前占用者则 `snapshot` 判定后 `stop_cast` 停流并释放占用；未开启账号调用 `cast_play / pause / resume / stop / volume / live` 返回 403 `当前账号未开启小爱流转，请联系管理员`；`cast_status` 新增 `castAllowed`。`db::tests::migration_adds_cast_enabled_default_on` 覆盖老库补列。
    - Web：设置 → 账号管理每行新增「流转到小爱」开关（仅可管理的账号显示，最高权限管理员/自己不显示）+ `bindSettingsEvents` 调用新接口并提示；`castAllowed=false` 隐藏 `#npcCast` / `#plCast`、`applyCastLockFrom` 收起气泡并在流转中退出接回本机、`cast_live` 403 立即退出、`tryRestoreCastMode` 不接管。
    - Android：`qn-client` `CastState` 新增 `castAllowed`（默认 true）；phone-app / pad-app 隐藏 `CastChip`、连接 / 恢复会话 / 回前台刷新权限、`openCastSheet` 再校验、`cast_live` 403 立即退出接回本机；手机 2.0.6（versionCode 24）/ 平板 2.0.6（versionCode 20）。
    - Windows：`updateCastUi` 按 `castAllowed` 隐藏 `#npcCast` / `#plCastBtn`；`restoreCastIfAny` / `toggleCastPop` / `toggleCastQuick` 防护；`refreshCastStatus` 与 `cast_live` 403 立即退出；1.0.4。
    - 验证：`cargo test` 42+1 通过；`scripts/accounts_test.py` PASS 71 / FAIL 0（新增开关 / 角色限制 / 403 拦截 / castAllowed 等 18 项断言）；puppeteer 浏览器实测（临时实例 + testdata 曲库）：管理员行无开关、bob 行有开关默认开 → 关闭后 toast「已关闭「bob」的小爱流转」、bob 页两个流转入口 `display:none`、`/cast/status` `castAllowed:false`、`/cast/play` 403 `当前账号未开启小爱流转，请联系管理员` → 重新打开后入口恢复；页面无 JS 错误。
    - 全量验证（2026-12-28 夜）：`cargo test` 42+1、`accounts_test.py` 71/0 通过；歌词端到端（同名无效 `.lrc`）：`/api/v1/lyrics/{id}` 返回 `source: qq` 945 字《最长的电影》、二次命中缓存、`online_meta: source=qq / matched_id=003ZrdgZ0UnjDl`。dev 1.0.7（0.0.0.0:58300 + mock 小米云 59080，testdata 曲库，普通账号 bob）真机：手机 fe1de91a（2.0.6）、平板 fa705e3e（2.0.6）允许时迷你条 / 播放页显示流转胶囊，管理员关闭后回前台隐藏、重开恢复，流转中关闭自动停流（`castStopped:true`、占用锁释放、`cast_live` 403）且客户端退出流转接回本机；Windows 1.0.4「底部条 `#npcCast` + 播放页 `#plCastBtn`」允许显示、关闭后（打开播放页触发刷新）隐藏、重开恢复，流转中关闭提示「当前账号未开启小爱流转，已切回本机播放」并续播本机。测后手机 / 平板 / Windows 已切回真实 NAS（3621 首）、dev 与 mock 已停、devdata 还原；本轮验证未改代码。
    - 已发布产物：服务端 1.0.7 fpk `dist/QingNingMusic_1.0.7_x86.fpk`（7,480,267B，sha256 `1d323728ab4f02f9bbbc2b855d6f183e7138445f0fce4f892d1bafc4d6e3f3bc`）；手机 `QingNingMusic-Phone-2.0.6` APK（17,604,730B，sha256 `6f78032153427d23240df68ea8706dbd3272cbc0d11f6ba68b23d247c0c90443`）；平板 `QingNingMusic-HD-2.0.6` APK（16,140,457B，sha256 `482f71241c2f842af354f35d0a9ead8c4dc7c66fca1efa8b674fd231a9ad5795`）；Windows 1.0.4 MSI `dist/QingNingMusic-Windows-1.0.4-x64.msi`（5,156,864B，sha256 `5523051a40135f197b602235186393a7674d79a09c1ca46f2fd5923d58a22f33`，解包 exe FileVersion/ProductVersion 1.0.4、哈希 `16e50b6998f8a7a9cfdaad4819aee17bf90b013a765c9d28703e2b7520b5ca27` 与构建产物一致）。**发布**：提交 `0d75fa5` push main；Release `v2026.12.28-2`（Latest）「青柠音乐 · 服务端 1.0.7 / 手机·平板 2.0.6 / Windows 1.0.4（2026-12-28 · 歌词修复与小爱流转开关）」8 附件（`QingNingMusic_1.0.7_x86.fpk`、`QingNingMusic-Windows-1.0.4-x64.msi`、`QingNingMusic-Phone-2.0.6-release.apk`、`QingNingMusic-HD-2.0.6-release.apk` + 沿用 TV 2.0.5 / TV 兼容版 2.0.6 / Car 2.0.5 + `versions.json`），公网附件全部 200、远程 MSI / Phone sha256 与本地一致；NAS `//192.168.5.6/软件/青柠音乐/` 已同步 fpk 1.0.7、MSI 1.0.4、Phone 2.0.6、HD 2.0.6、versions.json（sha256 一致），旧版 fpk 1.0.6 / MSI 1.0.3 / Phone 2.0.5 / HD 2.0.5 移入「旧版归档」。
- **2026-12-29 Android 手机·平板 2.0.7（小爱流转媒体控件 / 后台续播 / 状态栏封面修复，已发布 `v2026.12.29`）**：
  - 修复①：流转到小爱音箱时状态栏媒体控件只显示「暂停」、没有进度。根因：流转时本机 ExoPlayer 被暂停静音，而系统媒体会话（状态栏 / 锁屏 / 通知卡片）绑在 ExoPlayer 上，读到「已暂停、位置不动」。修复：新增 `CastAwarePlayer`（`ForwardingPlayer` 包装的「影子播放器」），流转期间把 MediaSession 状态改报为音箱真实状态（播放中/暂停、实时进度、时长、当前流转曲目与封面）；未流转原样转发本机 ExoPlayer；`PlaybackBridge.castShadow` / `onCastControl` 由 VM 提供，流转进出、切歌、暂停、进度校准后 `notifyCastChanged()` 刷新；媒体控件 播放/暂停、上一首、下一首、停止 转发给流转控制（不再误操作本机静音播放器，避免手机和音箱同时出声），拖动进度拦截并提示「小爱音箱播放时暂不支持拖动进度」。
  - 修复②：流转时手机在后台/息屏，一首播完不会自动切下一首。根因：流转时本机不播放，`MediaSessionService` 退出前台服务，进程在后台被冻结，VM 流转轮询停摆。修复：流转播放期间 `MediaSessionService` 保持前台服务（mediaPlayback）+ 持有 `PARTIAL_WAKE_LOCK`（`PlaybackBridge.setCastAwake`，12 小时兜底），息屏后 CPU 不休眠；退出流转 / 服务销毁时释放。
  - 修复③：播放歌曲时状态栏偶现不显示封面。根因：系统媒体卡片只认本地 `file://` 封面，而 `cover_cache` 只有「没有服务端封面地址」的曲目才会落盘；队列 MediaItem 的 `artworkUri` 是建队列时快照，封面异步落盘后不刷新。修复：`OnlineAssets.ensureLocalCover()` 把当前曲封面（`coverUri` 或服务端补全结果）下载落盘并在完成后回调（`onCoverReady`），`CastAwarePlayer` 的 `getCurrentMediaItem()` / `getMediaMetadata()` 按当前曲目 id 实时补上已落盘封面，落盘后 `notifyMetadataChanged()` 让通知栏 / 锁屏重取图（不重建队列）；清缓存后重新确保。
  - 附带修正：清缓存时若正在流转，不再重建本机播放器队列；`PlaybackBridge.pause()` 改为 `pauseLocal()`（进入流转时只暂停本机，绕过影子拦截）。
  - 改动：手机 `phone-app`、平板 `pad-app` 各新增 `playback/CastAwarePlayer.kt`，修改 `data/OnlineAssets.kt`、`playback/PlaybackBridge.kt`、`playback/PlaybackService.kt`、`ui/PhoneViewModel.kt` / `ui/HdViewModel.kt`；版本 2.0.7（versionCode phone 25 / pad 21）。
  - 真机验证（用户，Redmi Note 12 Turbo / Android 15，服务端 1.0.7，Xiaomi Sound Pro，音量 5）：流转时通知栏媒体卡片显示播放中 + 进度推进（state=PLAYING, speed=1.0）+ 当前流转曲目，服务 `isForeground=true (mediaPlayback)`；后台 + 熄屏（Dozing）播完自动推下一首（track ended → next index=1 年少有为，服务端 lastCast 同步切换）；媒体控件 暂停/播放/下一首 与会话、服务端状态一致；取消流转回本机正常；清空 `cover_cache` 后本机播放、切歌、流转均能显示封面（落盘后通知自动刷新）；手机端、平板端均验证通过，无崩溃。
  - 发布：提交 `93f62e0`；APK `QingNingMusic-Phone-2.0.7-release.apk` 17,621,128B sha256 `5809b161fdd69bdd44724aee01f1224f8ed2d92f670ef22cc7ae2b538876a385`（versionCode 25）、`QingNingMusic-HD-2.0.7-release.apk` 16,140,475B sha256 `e713339daf63c5640b24f9888f774d028d2f539465a3e87afc67e19704070ec1`（versionCode 21）；Release `v2026.12.29`（Latest，8 附件：Phone 2.0.7 / HD 2.0.7 + 沿用 TV 2.0.5 / TV 兼容版 2.0.6 / Car 2.0.5 + MSI 1.0.4 + fpk 1.0.7 + versions.json），公网附件全部 200、远程 Phone/HD sha256 与本地一致；NAS `//192.168.5.6/软件/青柠音乐/` 已同步 Phone 2.0.7 / HD 2.0.7 / versions.json（sha256 一致），旧版 Phone 2.0.6 / HD 2.0.6 移入「旧版归档」。
- **2026-12-29 服务端 1.0.8（飞牛应用上架审核安全修复：音乐目录与文件读取限制在平台授权存储目录内，已发布 `v2026.12.29-2`）**：
  - 审核问题：飞牛应用上架审核不通过——应用设置里的音乐目录接口未将可访问范围限制在平台授权的存储目录内，管理员登录后可将 `/etc`、`/tmp`、`/proc`、`/var/log` 等系统目录添加为音乐扫描根并实际递归扫描、读取其中的音频文件（越权访问宿主系统文件）。要求服务端统一校验并限制目录配置与文件读取路径在已授权的存储池目录内，拒绝系统路径后重新提交。
  - 修复（新增 `server/src/fspolicy.rs`）：所有用户路径先 `canonicalize`（解析 `..` 与符号链接）再按完整目录边界判断；`add_music_dir`（`POST /api/v1/library/dirs`）在飞牛环境（检测 `TRIM_*` 环境变量 / 平台 socket）只允许 `TRIM_DATA_ACCESSIBLE_PATHS`（应用中心「应用设置 → 可访问文件」授权目录，`/vol…`）及其子目录，未授权目录 / 系统目录 / 根目录 / 穿越 / 符号链接逃逸一律 400，未授权任何目录时拒绝并提示去应用设置授权；非飞牛部署（Docker / 手动 / 开发）统一拒绝 `/etc`、`/proc`、`/sys`、`/dev`、`/tmp`、`/var/log` 等系统目录与根目录（Windows 拒 `SystemRoot` / `Program Files` / `ProgramData` / `LOCALAPPDATA`）。`resolve_dirs` 启动与重载时对初始目录（飞牛模式）与 `settings.json` 中 `extra` 同策略过滤（防手改配置 / 历史遗留）。文件读取统一校验：`/stream/{id}`、`/transcode/{id}`、流转 `/cast/audio/{token}`（`xiaomi::ensure_media_ready` / `audio_path`）、本地 `.lrc` 歌词读取（`local_lyric_ok_in_music` / `local_lyric_state_in_music`）都要求实际文件位于当前音乐目录（或 `data_dir/cast_cache`）内；目录封面与 `.lrc` 不跟随符号链接；Web 设置页曲库说明补充授权提示。
  - 验证：`cargo test` 46+1（新增 `fspolicy` 4 项单测：目录边界、`/vol` 伪装路径、系统目录拒绝、飞牛授权根 / 未授权 / `..` 穿越 / 符号链接逃逸）；`accounts_test.py` 71/0、`smoke_test.py` 71/0；端到端 `_verify/fspolicy_e2e.py` 20/0：普通模式拒绝 `C://Windows`、`System32`、`Program Files`、相对路径、不存在目录，允许正常目录并正常播放 / 移除；飞牛模拟模式（`TRIM_APPDEST` / `TRIM_PKGVAR` + `TRIM_DATA_ACCESSIBLE_PATHS`）拒绝 `C://Windows` / 未授权目录 / `..` 穿越，允许授权目录子目录并正常播放 / 歌词；篡改 `settings.json` 写入非法 `extra` 重启后被过滤；未授权任何目录时 `/library/dirs` 为空且添加被拒。
  - 发布：提交 `84cd1f3`；fpk `QingNingMusic_1.0.8_x86.fpk` 7,476,075B sha256 `842aaef10dcae17ca46efd615651e3b87178a2c9a92a2d8c6ec6cf480bcc9c3f`；Release `v2026.12.29-2`（Latest，8 附件：fpk 1.0.8 + Phone 2.0.7 / HD 2.0.7 + TV 2.0.5 / TV 兼容版 2.0.6 / Car 2.0.5 + MSI 1.0.4 + `versions.json`），公网附件全部 200、远程 versions.json `server 1.0.8`、远程 fpk sha256 一致；NAS `//192.168.5.6/软件/青柠音乐/` 已同步 fpk 1.0.8 与 versions.json（sha256 一致），旧 fpk 1.0.7 移入「旧版归档」。待用户用新 fpk 重新提交飞牛应用审核。
- **2026-12-29 服务端 1.0.10：飞牛「可访问文件」授权热生效修复（已打包 fpk，未发布）**：用户反馈在应用中心「可访问文件」添加 `存储空间 1/ziyang89 的文件/音乐` 后，网页添加音乐目录仍报「不在已授权的存储目录内」，手动重启飞牛应用后恢复。根因：Linux 进程环境变量为启动时快照，飞牛保存设置不会改运行进程的 `environ`，而包内 `cmd/config_callback` 是空脚本（1.0.8 起 `fspolicy` 强制按 `TRIM_DATA_ACCESSIBLE_PATHS` 校验，故此前「无需重启直接加目录」不再成立）。修复：`cmd/config_callback` 检测应用运行中则用 `bash cmd/main stop` + `bash cmd/main start` 自动重启（不依赖 666 权限下的可执行位；已停止则不启动），日志记入 `info.log`；`fspolicy` 报错文案补充重启兜底提示。同时修复引导第 2 步「小米账号已登录」卡片图标：`i-speaker` 改为双喇叭圆造型（Web/Windows `index.html` 同步），`web/style.css` 的 `.setup-cast__ok span` 收窄为 `.setup-cast__ok > div > span`（原规则覆盖 `.setup-cast__ico` 的 grid 居中与主题色），图标 20px 居中；已用 Edge 无头渲染对比确认。本地模拟回调（运行中/已停止两种场景 + 模拟 666 权限）通过，`cargo test fspolicy` 4/4 通过。已 bump 服务端 `1.0.10` 并打包开发者证书签名 fpk：`orange-music/dist/QingNingMusic_1.0.10_x86.fpk`（7,488,556B，sha256 `735629bb3d79735e9eedee64ae51c7ac43fd22d7014c316bfc94c82b74c3f6f1`，包内 manifest 1.0.10、内嵌二进制 sha256 `28dfb26d…e916` 与编译产物一致且含新图标/新 CSS、`cmd/config_callback` 包内为纯 LF；未 commit / 未发 Release / 未传 NAS）。
- **2026-12-29 发布（`v2026.12.29-3`）：流转播完判定重做 + 进度同步 + 手机·平板息屏切歌修复**（服务端 1.0.9 / Android 手机·平板 2.0.8 / Windows 1.0.5）：
  - 反馈：流转小爱音箱时「有时候播到一半就切歌」；息屏状态下流转不会切歌。排查出判定以墙钟（推流时刻 + 时长 + 6s）为主，语音打断/暂停/缓冲/设备时钟偏差/曲库时长偏短都会提前触发；另参考 hanxi/xiaomusic（对话轮询延长计时）与 madrays/trackferry（可冻结歌曲时钟 + 尾部判定 + 中断当暂停续播）的做法。
  - 服务端（`xiaomi.rs`/`api.rs`）：`LastCast.fetchedAt` + 媒体表按 token 记取流时刻（推流/重推清零，`/cast/audio/{token}` 首次请求写入；推流指令在途时来取也不漏记）；`/cast/live` 返回 `serverNow`；**进度回写**：新流已取流且 `isOurs` 时每次 `live` 把实测位置写回 `pausedMs`（播放中同步 `startedAt = now - pos`，暂停/停流保留最后位置），`/cast/resume` 按真实位置续播；**起播门控**：`fetchedAt==0` 时 15s 宽限期内 `live` 回报「未起播」占位（`status=0/playing=false/isOurs=false/positionMs=0`），不把上一首播放状态/旧曲尾位置当新曲进度，超时回报 `playing=true,isOurs=false` 让客户端回退本机；`status_is_ours` 按机型区分（URL 推流型号不按 `audio_id` 判；Music API 维持哨兵/空 id）；单测 `ours_detection_by_model`、`progress_sync_and_fetch_gate`。
  - 客户端（`web/app.js`、`clients/windows/web/app.js`、`PhoneViewModel.kt`、`HdViewModel.kt` 同构）：`castSync` 字段 `posBase/srvAt/anchored/playing/dur/lastRepPos/lastRepAt/posMoved/frozen`；`castApplyLive` 用相邻 `serverNow` 差值推进时钟（缺 `serverNow` 的旧服务端退回本机时间）；确认 `ours && !frozen` 才走；**音箱实测位置为权威进度**（>0 且 ≤ 时长+5s 一变就重新锚定 `posBase`，不夹到时长——越过 `dur+1500` 即判播完；异常大读数按 0 忽略）；位置冻结按时间 4s 判暂停（原「连续两次」改为时间阈值，不受轮询间隔/回报粒度影响）；`dur` 采用 `status.durationMs`；尾部判定只在 `posBase >= dur+1500` 或停止时 `posBase/reportedPos >= dur-1500` 时 `castDoEnded`；中途停止/冻结一律暂停不切歌；`castPosMs` 仅做界面显示。Web 流转期间播放极低音量循环音频防后台标签页深度节流 + 回前台立即补探测。
  - 息屏（Android）：`PlaybackBridge.setCastAwake` 同时持有 CPU 唤醒锁 + `WifiLock(HIGH_PERF)`，`CastAwarePlayer` 按整个流转期间（`s != null`）持有；manifest 加 `ACCESS_WIFI_STATE` / `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`；进入流转未授权时拉起系统省电策略页（`castBgAskTick` 12h 一次）；「我的 → 播放与缓存」/平板设置页新增「息屏流转保护 · 已允许/去设置」，回前台（ON_RESUME/ON_START + 延迟 800ms）刷新状态。
  - 验证：`cargo test` 48+1；`accounts_test.py` 71/0；服务端流转同步 E2E（mock 小米云）45/0：起播门控（旧曲尾位置不污染新曲/宽限期未起播/15s 超时回退）、取流后真实播放、播放中 `pausedMs`+`startedAt` 回写、音箱侧暂停/停流位置保留、`resume` 按 `from=61234` 续播与片段位置换算、旧流残留位置估算、play 生效不重推、URL 型号（S12）自带 audio_id 仍判 ours；Web+Windows `castApplyLive` 源码 Node 仿真各 33 项（共 66/0：起播前不锚定、打断 60s 不切、冻结按 4s、缓冲 20s、时长校准、本机时钟快 1h、粗粒度位置不误判、位置越过曲尾即切、暂停/恢复/其它内容回退等）；手机（Redmi Note 12 Turbo，2.0.8）与平板（Xiaomi Pad 5，2.0.8）连 dev 1.0.9 + mock 实测：设置页「去设置」把后台配置设为「无限制」（`dumpsys deviceidle whitelist` 含包名）、`mWakefulness=Dozing/Asleep` 下 `PARTIAL_WAKE_LOCK`+`WifiLock` 持有，亮屏切歌与 `dur+1500` 同步（偏差 ≤0.3s），息屏播完自动切下一首（偏差 ≤0.9s，未见提前/延后），息屏中语音打断 9s 不切歌、恢复后按要求时点切歌（手机 14.37s vs 13.5s+轮询、平板 16.74s vs 16.7s）；测后手机/平板均已切回真实 NAS（192.168.5.6，3621 首，admin）并加入系统省电白名单。提交 `1ef9c78`；发布：`v2026.12.29-3`（8 附件 + versions.json）——fpk 1.0.9（7,488,819B sha256 `46d33d23d131a8f2569cfbbf4b996f92a9a7f4530c4bdcbe8d08c268ae4a6e7b`）、MSI 1.0.5（5,156,864B sha256 `54274a84a416254298c76e9bd34d86d3575f3638f76639297cf929db7ef2d97c`，解包 exe 哈希 `ab5783da…` 一致、版本 1.0.5）、Phone 2.0.8（17,621,193B `7356bf83…d9fd`）、HD 2.0.8（16,156,924B `a6bf9208…f829`）；TV 2.0.5 / TV 兼容版 2.0.6 / 车机 2.0.5 沿用；NAS 已同步并归档旧版。
- 体验优化与 bug 修复：按用户反馈滚动进 backlog；各端大库性能、歌词 / 封面补全、小爱流转稳定性。
- **M7 Backlog 决策（2026-12-27）**：
  - ❌ **不做**：Windows 英文版 MSI —— 明确只服务中文社区。
  - ⏸ **搁置**：Kotlin `ui-core` 渐进抽取 —— 各终端形态与需求不同（TV 遥控焦点 / 车机驾驶模式 / 平板双栏 / 手机竖屏），不追求统一 UI 抽取。
  - 📋 **后期再考虑**：跨语言一致性测试向量 —— 同一组 JSON「输入 → 期望输出」在 Kotlin `qn-client`、Rust 服务端、Rust Windows、Python 回归中各跑一遍，防止同一规则多端实现漂移；届时优先覆盖更新渠道映射、分页合并、LRC / 时长格式化。
  - ❌ **不做**：NAS `clients.json` 自动同步 —— GitHub `versions.json` 自动兜底已覆盖常规发版，`clients.json` 保留给管理员按需手动覆盖（离线源 / 强制更新 / 灰度）。
- 架构评估：若新增非 Android 平台或跨端逻辑漂移明显，再评估抽 Rust `qn-core`。
- **2026-12-26 迭代（1.0.1）**：
  - 飞牛应用 1.0.1：`wizard/uninstall` 卸载向导（保留数据（推荐）/ 删除全部数据）+ `cmd/uninstall_init`（停服务）+ `cmd/uninstall_callback`（按选择清理应用自有目录，校验目录名，不动授权音乐目录）；服务端 1.0.1；`/api/v1/client/downloads` 增 `backupUrl`（百度网盘备用下载，`QN_BACKUP_URL` 可覆盖）与 `siteUrl`；Web「客户端下载」卡片底部新增「备用下载 · 百度网盘」，「关于」新增「项目介绍」链接。
  - Android（手机 / 平板 / 车机）移除「音效」功能：删除 `SoundEffects.kt` / `FxAudioProcessor.kt`、PlaybackService 的 `setAudioProcessors` 与 renderer 工厂、播放页音效胶囊与音效面板、`Equalizer` 图标及相关注释/未用 import。
  - 手机 / 平板播放页新增「定时关闭」：图标仅放播放页收藏图标左侧（手机在胶囊行、平板在顶栏）；面板选项「播完当前歌曲 / 15 / 30 / 60 分钟 / 关闭定时」，轮询里检查到点或切歌（含单曲循环重播）→ 自动暂停并复位，断开连接时复位；开启中图标为品牌红、面板显示剩余分钟。
  - 代码冗余清理：Android 五端 + qn-client/qn-qr-ui 移除 124 个未使用 import；Web 移除 2 个未使用 sprite 图标（`i-tape`/`i-copy`）与 6 个未使用 CSS 类；Windows 删除死代码 `is_lossless`/`_keep_lossless` 与 `destroy_icons`。
  - **1.0.2 首次安装引导（2026-12-26）**：服务端 `setup.rs` + `/api/v1/setup/{status,account,complete}`：无账号且未显式给 `--admin-password` 时不再自动建号 / 不再内置默认密码，Web 端首次打开进入两步引导 —— ① 设置管理员用户名与密码（`POST /setup/account` 创建最高权限管理员并直接登录）② 绑定小爱音箱（复用 `cast/*` 与设置页同款米家扫码 / 密码登录 / 设备选择，可点「跳过，稍后设置」→ `POST /setup/complete`）；引导状态存 `data_dir/setup.json`（`pendingCast` / `completedAt`），完成前刷新续停在步骤 2；显式 `--admin-password` 与已有账号的老安装不受影响。Web 新增 `#setupView`（步骤条 + 账号表单 + 小爱绑定卡片，桌面 / 390px 窄屏均无横向溢出）；`fnos cmd/main` 去掉默认密码 `qingning1234`、`wizard/install` 新增使用提示；`network_test` 168 项（新增 24 项 setup 用例）。**已发布（2026-12-26）**：Release `v2026.12.26-2`（Latest，提交 `ebc0f27` + 截图提交 `3c8a6ae`），fpk `QingNingMusic_1.0.2_x86.fpk`（7,256,543B sha256 `8db972b4…706503b`），NAS 已同步（替换旧 fpk 1.0.1，sha256 一致）；引导截图 `docs/screenshots/setup-step{1,2}.jpg`。
  - 宣传站 `promo/`（GitHub Pages）修订：品牌名统一「青柠音乐」（title/meta/页头/页脚）；修正「收藏和播放进度在每个场景继续」→「收藏和播放记录」；示例歌手「黄渤志」→「黄明志」；FEATURES 改为 2×2 四卡（无损直放/桌面歌词/小爱流转/客户端下载，新增 `assets/web-downloads.jpg`，文案含定时关闭与网盘备用下载）；hero 终端串与流转节点补平板 / TV 兼容版 / 飞牛 fnOS 应用；步骤 01 补飞牛应用中心一键安装；页脚改「青柠音乐 · ziyang89/QingningMusicEcosystem」；补 `og:` / `twitter:` 分享元标签。
  - **发布（2026-12-26）**：Release `v2026.12.26`（Latest）：服务端 1.0.1（fpk 7,262,307B sha256 `a1369856…`）、Android 2.0.1（Phone 17,588,359 / HD 16,074,927 / TV 16,482,899 / TV-legacy 16,221,622 / Car 16,025,886；versionCode 20/15/46/43/51）、Windows 1.0.0 沿用、`versions.json`（server 1.0.1、各端 2.0.1）；NAS 已同步并清理旧包；宣传站随 push 自动部署。

---

## 4. 横切工程规范

| 项 | 约定 |
| --- | --- |
| 版本号 | 服务端 `server/Cargo.toml` + `fnos/qingningmusic/manifest` 同步；Android 各端 `versionCode` 递增；Windows 语义化版本 |
| 分支/提交 | `main` 始终可构建；功能分支合并前跑全量测试；提交信息「版本：摘要」 |
| CI | GitHub Actions：`ci.yml`（`cargo test` + Python 回归 + `qn-client` 单测 + Windows `cargo test`）、`fnos.yml`（`server-v*` tag / 手动打包 fpk）、`docker.yml`（`main` 改动构建双架构镜像并冒烟）、`pages.yml`（部署 `promo/`）；Release 附件本地构建后手动上传 |
| 测试矩阵 | 服务端：Rust 单测 39 + 1 + 6 个 Python 回归（network / accounts / social / qrlogin / external_access / smoke）；Android：`qn-client` JVM 单测 74 项 + 真机（手机 Redmi Note 12 Turbo、平板 Xiaomi Pad 5、HK1 Box TV 兼容版、平板兼作车机端）；Windows：`cargo test` 6 项 + Win11 x64 |
| 性能预算 | 首屏 < 1.5s（快照）/ 冷启动 < 3s；内存 PSS ≤ 旧版 +10%；选路切换 < 1s；APK 增量 ≤ 5MB |
| 安全 | 密码不落盘；token 进 Keystore；仅信任用户输入的地址（自签容忍）；serverId 校验前不发 token；日志脱敏 |
| 许可 | 代码 **CC BY-SA 4.0**（署名「青柠音乐生态版 / ziyang89」，注明与「青柠音乐」的关系）；`xiaomi.rs` 协议实现参考 `ziyang89/xiaoai-jukebox`（CC BY-SA 4.0）保留署名；衍生作品同协议 |
| 品牌 | 仓库名 `QingningMusicEcosystem`（青柠音乐生态版）；包名服务端 `com.qingning.music` 不变；Android 客户端包名沿用 `com.qingning.*` 或新 `com.qingning.eco.*`（M3 决策） |

---

## 5. 风险与应对

> 下表为项目初期评估记录（含已取消的 Rust 核心方案），保留备查。

| 风险 | 影响 | 概率 | 应对 |
| --- | --- | --- | --- |
| Rust 核心跨 Android 多 ABI 构建/崩溃排查成本 | 中 | 中 | 先做 TV 单端；CI 固化 NDK 版本；panic hook + 本地崩溃日志；保留旧 Kotlin 实现可回滚 |
| FFI 边界设计不当导致频繁跨语言调用 | 中 | 中 | 粗粒度批量接口；性能基线测试；核心内部完成分页/合并 |
| 车机/老电视硬件碎片化（Android 5/6、armv7） | 中 | 高 | `minSdk 21`；armeabi-v7a 单独包；HK1/小米电视实测；功能降级开关 |
| 转码 progressive 无法拖动（`Accept-Ranges: none`） | 低 | 中 | 仅降级曲目走转码；转码流从当前进度 `start=` 重启；无损直连不受影响 |
| 外网访问依赖用户 DDNS/端口映射 | 中 | 中 | 已有自动学习公网地址 + 换域名对策；客户端选路失败给出可操作提示 |
| Windows 播放引擎格式兼容（APE/DSD） | 低 | 中 | 服务端转码兜底（progressive）+ 播放引擎选型先做 PoC |
| 范围膨胀（每端都要新功能） | 中 | 高 | 以「验收清单」为准；非清单需求进 backlog，不阻塞里程碑 |

---

## 6. 执行记录（按时间顺序，均已完成）

1. ✅ 建仓库 `ziyang89/QingningMusicEcosystem`，推送 0.3.5 源码，打 Release `server-v0.3.5`（附 `.fpk`）。
2. ✅ 服务端 0.3.6：拼音/首字母搜索 + `client/version` + 搜索 type/分页/total + 错误码文档（M1 的 P0）。
3. ✅ 共享 Kotlin 模块 `qn-client` 骨架（`clients/android/qn-client`，55 项单测，CI 已接入）。
4. ✅ GitHub Actions 基础工作流（cargo test + Python 回归 + fnOS 打包）。
5. ✅ M2.2 TV 端接入（TV 1.8.0 → **1.8.1**：`includeBuild` + `PrefsSessionStore`/`PrefsEndpointStore` + `LibraryRepository` 切到 `QnBackend`/`QnRouter` + 快照走 `LibraryCacheCodec`；按用户决定**移除飞牛 NAS 双后端**，单后端 HK1 全流程实测通过；1.8.1 补「断开清队列」修复）。
6. ✅ M2.3 平板端接入（HD 1.0.4：同一套做法，`pad-app/_archive_m2/` 备份旧数据层；平板全流程实测通过）。
7. ✅ 平板端 1.0.5：**小爱音箱流转**（左栏 + 播放页两处入口，播放页胶囊行居中）；`qn-client` 新增 `cast*` 接口（49 项单测）；顺带修复断开清队列、重建队列误报第 0 首、本地缓存文件数据源三处问题（TV 1.8.1 同步前两处）。**下一步：M2.4 车机端接入（`car-app`，额外回归方向盘媒体键与驾驶模式）**。
8. ✅ 平板端 1.0.6–1.0.10（2026-12-22 凌晨）：流转弹窗内小爱音量滑块（`qn-client.castVolume`，`/api/v1/cast/volume` 0–100 钳制）；流转胶囊只放图标；弹窗重做（小米音频输出样式 + 柔光白玻璃蒙皮、本机/小爱设备项点即切换、本机/小爱音量条、进度与播放控制、去底部提示）；设置页胶囊与流转选中蒙皮去薄荷改白色蒙皮（`ChipTone.White`）。**下一步不变：M2.4 车机端接入**。
9. ✅ M2.4 车机端接入（2026-12-22 晚，车机 0.9.31 release）：`car-app` 照 tv-app/pad-app 同一套接入 `qn-client`（`_archive_m2/` 备份旧数据层 12 kt + 2 gradle）；progressive 转码（去 HLS 心跳）、白色蒙皮胶囊；**实测（平板 `fa705e3e` 模拟车机屏 1920×1080 / 320dpi + dev server 0.0.0.0:58300 devdata 6 首）**：连接页新文案 → 登录成功首页「DONGGUA 已连接 · 6 首」自动播放 → ALAC Sample 自动转码播放 → 播放页 → 方向盘媒体键 `input keyevent 85/87/88`（暂停 / 下一首 / 上一首）→ 驾驶模式（光盘、歌词、音量条、控制键、× 退出）→ 设置页「青柠音乐服务端 · 192.168.5.17:58300 · admin · 已连接 · 局域网直连」+ 白蒙皮胶囊 → 断开回连接页（预填地址/账号）→ 输密码重连 → 冷重启 `restore session: 这些那些 · pos=5683 · playing=true` + `snapshot restore: 6 首 · queue=6 · 0ms`；系统媒体面板/Avrcp 收到曲目元数据；测完 `wm size/density reset` 还原平板、停测试服务端。**三端 M2 接入全部完成。下一步：M2 验收收尾 → M3（Rust `qn-core` + Compose 重做三端）或 M4 手机端 / M5 Windows。**
10. ✅ **2026-12-25 计划调整**：Windows 0.1.2 修复发布（Release `v2026.12.25`）+ Android 各端截图补充；用户决定 **取消 M3 Rust 核心重做**（五端保留 Kotlin + Compose，`qn-client` 继续共享逻辑），主线切换到 **M6 收尾 1.0**，之后进入 M7 持续迭代。
11. ✅ **M6 进度（2026-12-25）**：6.1 更新统一完成（服务端 `client/version` GitHub `versions.json` 兜底 + `asset/sha256/source` 字段；Windows 真正服务端优先并使用服务端 sha256；Android 五端 AppUpdater 服务端优先 → GitHub/gh-proxy 竞速回落；`network_test` 131 项 / Rust 33+1 / Windows 3 项全过）；6.2 跨端一致性审计完成（接口一致、功能差异入用户手册对照表、错误文案统一、多服务端切换 UI 列 M7 backlog）；6.3 文档完成（`USER_GUIDE.md` / `DEVELOPMENT.md` / `CHANGELOG.md` / `RELEASE_CHECKLIST.md`）；6.4 1.0.0 发布矩阵与回滚预案已就绪，等用户指令发布。
12. ✅ **Web 设置页「客户端下载」卡片（2026-12-25 晚）**：按用户选定方案 A 实现（`web/index.html` 新图标 sprite + `web/style.css` `.dl-*` + `web/app.js` `downloadsCardHtml` / `loadSettings` 并行取 `/api/v1/client/downloads`）；服务端新增 `GET /api/v1/client/downloads`（`api.rs::client_downloads`、`client_entry` 抽取复用、`update.rs` 支持 `size` 与 `server` 条目）；`tools/make_versions_json.py` 增加 `size`/`server`；`network_test.py` 142 项通过；设计稿 `design/web-settings-downloads.html`。未提交未发布（等用户指令）。
13. ✅ **1.0.0 发布（2026-12-25 晚）**：服务端 1.0.0 / Windows 1.0.0 / Android 五端 2.0.0 构建并发布 Release `v2026.12.25-2`（7 个安装包 + `versions.json` + 宣传图合集），NAS 已同步；飞牛应用显示名改为「青柠音乐」并重写卖点介绍；新增 8 张 1920×1080 宣传图（`docs/store/`）；`docs/store/README.md` 记录应用中心上架文案与宣传图清单。
14. ✅ **1.0.1 迭代（2026-12-26）**：飞牛应用 1.0.1 重新打包（卸载提醒向导 + 数据保留/删除选择；Web 客户端下载「备用下载 · 百度网盘」、关于「项目介绍」链接；`backupUrl`/`siteUrl` 接口字段）；手机/平板播放页新增定时关闭；手机/平板/车机移除音效功能与图标；全仓代码冗余清理（124 未使用 import、2 个未用图标、6 个未用 CSS 类、2 处 Windows 死代码）。
15. ✅ **1.0.1 发布 + 宣传站修订（2026-12-26）**：Android 五端 2.0.1 打包（定时关闭 / 去音效 / import 清理），与 fpk 1.0.1、versions.json 一起发布 Release `v2026.12.26` 并同步 NAS；宣传站 `promo/` 按审查意见全部修订（品牌名、事实、错字、新卖点、og 标签、新截图）。
16. ✅ **1.0.2 首次安装引导（2026-12-26）**：首次安装打开 Web 端先引导设置管理员账号密码（不再内置默认密码），第二步绑定小爱音箱可跳过；飞牛启动脚本与安装向导同步更新；`network_test` 168 项通过。
17. ✅ **定时关闭重做（Android 2.0.2，2026-12-26）**：手机 / 平板播放页定时图标（收藏图标左侧）改为打开居中玻璃弹窗（`SleepTimerDialog`，独立 `Dialog` 窗口；平板 452dp 居中）——状态卡（未开启 / 倒计时大字 mm:ss + 结束时刻 + 进度条 / 播完当前歌曲模式 + 歌曲进度）、快捷时长 15 / 30 / 45 / 60 / 90 / 120 点一下即生效、「播完当前歌曲后退出」整行单选、自定义 1–720 分钟（−/+ 每次 5 分钟，可直接输入，「开始 / 使用中」）、底部「取消定时」（仅开启时）+「完成」；**到点改为停止播放并退出应用**（流转小爱音箱时先 `castStop` 停音箱释放占用再退出；`PlaybackBridge.shutdown()` 释放控制器并停服务与通知，`AppRoot` 观察 `exitAppTick` 调 `finishAndRemoveTask`；落盘暂停状态，下次打开断点暂停续播）；独立 Dialog + 48dp 命中区修复冷启动点不了；开启中图标变红并显示剩余时间（mm:ss / 本曲后；平板顶栏红色倒计时胶囊）；「播完当前歌曲」重播判定要求跳变前接近曲尾，避免拖进度条误触发。**真机验证**：手机 fe1de91a（dev 服务端 + mock 小米云）：冷启动首点即开弹窗、快捷 30 分钟 / 步进 / 直接输入 / 取消 / 播完当前歌曲、切歌触发退出（任务移除、无播放服务与媒体通知、同进程重开断点暂停续播）、1 分钟倒计时到点退出、流转小爱 1 分钟到点先 `player_play_operation pause+stop` 停音箱并释放占用再退出；平板 fa705e3e（真实 NAS 3630 首）：弹窗 452dp、快捷 30 分钟、自定义步进、播完当前歌曲状态、1 分钟到点退出（pos=231163 落盘）并重开暂停续播。**发布**：Release `v2026.12.26-3`（Latest）：Phone 2.0.2（17,604,746B）/ HD 2.0.2（16,091,321B）+ 其余 2.0.1 APK + MSI 1.0.0 + fpk 1.0.2 + `versions.json`（phone 21 / hd 16）；NAS 已同步并清理旧包。
18. ✅ **Docker 版服务端（2026-12-26）**：补齐 Docker 部署方式——`Dockerfile`（多阶段：`rust:1.89-slim-bookworm` 编译 → `debian:bookworm-slim` 运行，内置 ffmpeg / curl / tzdata，数据卷 `/data`，健康检查 `/api/v1/ping`，不锁平台）、`.dockerignore`（只放行 `server/` + `web/`）、`docker-compose.yml`（`ghcr.io/ziyang89/qingning-music:latest`，可注释 image 改本地 `build: .`；58300 + 58309/udp；`./data:/data` + 音乐目录只读挂 `/music`；`network_mode: host` 注释说明局域网发现）、`.github/workflows/docker.yml`（push main 改 `server/`、`web/`、`Dockerfile`、`docker-compose.yml` 或 tag `v*` / `server-v*` 触发 → amd64（`ubuntu-latest`）+ arm64（`ubuntu-24.04-arm`）原生矩阵构建、按 digest 推送后合并清单，推送 `ghcr.io/ziyang89/qingning-music:latest` 与 `:<Cargo.toml 版本>`（linux/amd64 + linux/arm64，GHA 缓存）→ runner 上容器冒烟测试 ping / health / setup/status / Web 首页 / ffmpeg）；README 新增「Docker 部署」+ 下载表 Docker 行 + 目录树 + 服务端「部署方式」；USER_GUIDE / DEVELOPMENT（2.5 Docker 镜像）/ CHANGELOG / RELEASE_CHECKLIST（§9）同步。**验证（2026-12-26）**：`Docker 镜像（服务端）` run `51950533412` 成功（总耗时约 5.5 分钟：arm64 3m41s / amd64 4m51s / 合并清单 19s）；容器冒烟（直接运行刚推送的镜像）：`/api/v1/ping` ok、`/api/v1/health` version 1.0.2 / transcode=true、`/api/v1/setup/status` needsAccount=true、Web 首页 HTTP 200、容器内 `ffmpeg 5.1.9`；`ghcr.io/ziyang89/qingning-music` 已有标签 `latest` 与 `1.0.2`（索引 digest `sha256:f309ed75…`，含 linux/amd64 + linux/arm64，amd64 压缩后约 202 MB），匿名拉取 manifest HTTP 200（公开包）。注：首次用 QEMU 模拟 arm64 编译 35 分钟仍未完成已取消，改为原生 `ubuntu-24.04-arm` runner（提交 `ff74cc1`）。
19. ✅ **Web 端 PWA + 平板歌单管理 + ARM 部署注明（2026-12-27 发布，服务端 1.0.3 / 平板 2.0.3，Release `v2026.12.27`，提交 `f8fded5`）**：① Web PWA：`web/manifest.webmanifest`（青柠音乐 / standalone / `#0A090B` / 192·512 any + 512 maskable）、`web/sw.js`（应用外壳 network-first 缓存，`/api/*` 与 Range 请求不走缓存，离线回退外壳）、`web/icons/{icon-192,icon-512,icon-maskable-512,apple-touch-icon}.png`；`web/index.html` 加 manifest / theme-color / apple-mobile-web-app-* / apple-touch-icon；`web/app.js` 注册 SW；`server/src/main.rs` 新增 `/manifest.webmanifest`（application/manifest+json）、`/sw.js`、`/icons/{name}`（image/png）全部编译期嵌入。**验证**（无头 Edge CDP，127.0.0.1）：`Page.getAppManifest` 无错误、`Page.getInstallabilityErrors` 为空、SW active 且缓存 16 个外壳资源、断网刷新仍能打开登录页；`tools/web_qr_ui.mjs` 37/37；`cargo test` 35+1。② 平板歌单管理（pad-app 2.0.3，versionCode 17）：`LibraryRepository` 加歌单 6 个包装；`HdViewModel` 加 `playlists / playlistDetail / playlistBusy / playlistPickerTrack` 与 `loadPlaylists / openPlaylist / closePlaylist / createPlaylist / deletePlaylist / openPlaylistPicker / closePlaylistPicker / addToPlaylist / createPlaylistWithTrack / removeFromPlaylist / playPlaylist / toast`（`finishLoadingLibrary` 预载、`disconnect` 重置、`select / openLibrary` 收起详情）；新增 `ui/screens/PlaylistsScreen.kt`（歌单网格 + 新建歌单、详情：播放全部 / 删除歌单 / 曲目 × 移出）与 `ui/components/PlaylistPicker.kt`（`PlaylistCover`、`HdConfirmDialog`、`HdInputDialog`、`PlaylistPickerDialog`）；`LibraryScreen` 左列加「歌单」分类、右侧按 filter 切换、歌曲行加「＋」；`SearchScreen` 结果行与 `HomeScreen` SongCard 加「＋」；`AppRoot` 挂 `PlaylistPickerDialog`、返回键先收起歌单详情。**验证**（Android 14 模拟器 1920×1080 连本地 dev 服务端 1.0.3）：歌单分类 / 空状态 / 新建歌单 / 歌曲行「＋」→ 添加到歌单弹窗 → 选择歌单（API trackCount 1）/ 新建歌单并添加（Road Trip 1 首）/ 歌单详情播放全部（左栏切到 untagged track）/ 移出曲目 / 删除歌单确认 → 删除成功 / 返回键收起详情 / 搜索页「＋」弹窗；截图 `shots/pad-203-*.png`；**真机 fa705e3e 复测**（2.0.3 覆盖安装 2.0.2，真实 NAS 3621 首，账号 donggua）：音乐库左列「歌单」分类 / 新建「Test Pad」/ 歌曲行「＋」→ 添加到歌单弹窗 → 添加（卡片 1 首）/ 详情（封面·1 首·4:20·播放全部·删除歌单·曲目 ×）/ 播放全部（左栏切到「不必在乎我是谁」并播放）/ 移出曲目（空状态）/ 删除歌单确认弹窗 → 删除（0 个 · 空状态）；测完已暂停并清理测试歌单。入库 `docs/screenshots/pad-{playlists,playlist-detail,playlist-picker}.jpg`（真机截图，1600×1000）。③ 文档：README 下载表 / Docker 段 / 飞牛安装步骤注明「fpk 仅 x86，ARM 架构 NAS 请用 Docker 镜像（arm64 fpk 暂不提供、未在 ARM 真机验证）」；USER_GUIDE 功能对照表歌单管理平板 ✅、新增 PWA 行、注明定时关闭仅手机 / 平板（Windows 端不做）；CHANGELOG 1.0.3 / 2.0.3；**明确不做**：Windows 端定时关闭、arm64 fpk。**发布**：提交 `f8fded5` push main，CI success、Docker 镜像工作流 success（`ghcr.io/ziyang89/qingning-music` 标签 `latest` / `1.0.3`，amd64 + arm64）；Release `v2026.12.27`（Latest）「青柠音乐 · 全端合集（2026-12-27 · 1.0.3）」8 附件：`QingNingMusic_1.0.3_x86.fpk`（7,447,152B sha256 `2de62f81…e4bc`）/ `QingNingMusic-HD-2.0.3-release.apk`（16,140,464B sha256 `806c8a2b…e58a`）+ Phone 2.0.2 / TV·TV 兼容版·Car 2.0.1 + MSI 1.0.0 + `versions.json`（hd 17/2.0.3、server 1.0.3）；公网 `releases/latest/download/versions.json` 校验通过；NAS `//192.168.5.6/软件/青柠音乐/` 同步 HD 2.0.3、fpk 1.0.3、versions.json 并删除旧 HD 2.0.2 / fpk 1.0.2（sha256 一致）。
20. ✅ **服务端托管流转队列「方案 A」+ 飞牛授权回调与引导图标（2026-12-29 发布：服务端 1.0.11 / 手机·平板 2.0.9 / Windows 1.0.6，Release `v2026.12.29-4`）**：① **托管队列**：服务端 `CastQueue`（持久化 `cast-queue.json` 0600、重启恢复）+ `POST/GET/DELETE /api/v1/cast/queue`（`playNow=false` 仅同步队列与循环模式不推流）+ 1.2s 后台监督循环（无活跃队列 2s 纯内存检查、持 `CAST_OP` 串行推流、占用者心跳自动续期、可冻结歌曲时钟判尾、音箱被占只置 `active=false` 绝不抢音箱、`/cast/stop` 清空队列）；边界明确「非流转本机队列仍归客户端」。② **四端接入**：Web / Windows 1.0.6 / Android 手机 2.0.9(27) 与平板 2.0.9(23)；托管生效关闭本地自动切歌、Android 释放唤醒锁（无需电池优化无限制）、Android 冷启动 / 回前台自动接回服务端活跃托管队列；旧服务端 404 仅 `playNow=true` 回退 `/cast/play`，`playNow=false` 不重推。③ **近尾防误切**：位置卡在近尾时墙上时钟最多领先实测位置 1.5s（服务端与四端 5 处同构 + 回归单测）。④ **顺带修复（1.0.10 包已单独打，NAS 已装）**：`config_callback` 修改「可访问文件」后自动重启运行中的后端；`i-speaker` 图标改双喇叭圆造型并修正居中 CSS。⑤ **验证**：`cargo test` 53+1 全过；服务端托管 E2E 27/0（含重启恢复、冻结 8s 不切、占用不抢）；Web/Windows 源码 Node 仿真 16/0；`CastQueueTest` 4/4；Windows Tauri `cargo check --offline` 通过（须把 WinLibs MinGW `bin` 放 PATH 最前避开 `.cargo/bin/dlltool`）；平板 2.0.9 真机 19/0（移出电池白名单、息屏 Asleep + Doze 连切 ≥2 首且零唤醒锁、`force-stop` 后继续连播、重开自动接回 UI 与左栏曲目、UI 取消清空队列停音箱），测后平板已恢复正式 Release 包并连回真实 NAS（手机听歌中未动）。按用户「打包发布」「同步」指令打包 1.0.11 签名 fpk 与 1.0.6 MSI，提交并发布 Release `v2026.12.29-4`，NAS 共享目录已同步并归档旧版（NAS 运行中的服务端待用户在应用中心升级 1.0.11）。

21. ✅ **全量审查修复发布（2026-12-29：服务端 1.0.12 / 手机·平板 2.1.0 / Windows 1.0.7，Release `v2026.12.29-5`）**：修复权限 fail-closed、普通点播清理旧托管队列、队列写盘错误/回滚、revision 防旧任务覆盖；Android 断线保持静音防双播、停止确认后才切本机、唤醒锁边沿与刷新 generation、旧服务端回退提示；发布并同步 NAS，真机验收详见 RELEASE_CHECKLIST §22。
22. ✅ **小爱流转暂停/恢复必现故障修复（2026-12-30 发布：服务端 1.0.13 / Windows 1.0.8，Release `v2026.12.30`）**：根因为 L17A（Xiaomi Sound Pro）等机型按 `player_play_music(audio_type="")` 或 `player_play_url` 推流进入匿名循环播放态——云端原始只回 `{"status":1,...}` 无 `play_song_detail` → 位置恒解析为 0 → 暂停走兜底停流 `halted=true`（~6.6s）→ 恢复按 `?from=` 重推片段，`normalize_status` 用 `offsetMs` 合成位置并经 `live_status` 回写锁死进度 → Windows 前端 4s 冻结判暂停 → 再点播放实为二次 `play` 致音箱停止。① 服务端 `xiaomi.rs`：**不限型号的按设备自适应推流学习** `play_api_map`（`xiaomi.json` `playApiMap`）：Music API 候选 `music`→`music_type`→`url`（非 Music API 仅 `url`），未学习时下发后 1.1s 检查 `play_song_detail` + `status==1`，健康则记忆落盘，否则自动换候选重推；已学习/`url` 零额外等待快路径；均未健康确认但有下发成功保底返回 Ok。`should_sync_last_cast_progress`（`raw_pos > 0` 才回写）+ `soft_paused` 收紧 + `value_i64` 兼容字符串数值 + 单测。② Windows 前端：幂等 `castSetPlaying(target)`（`castTogglePlay` `return` 委托）、恢复后 4.5s `resumeGraceUntil` 宽限期、`otherCnt` 连续 3 次确认被占用；`media.rs` SMTC `Play`/`Pause` 分开派发 `play`/`pause` 事件。③ Web 端 `web/app.js` 同步宽限期、幂等与 3 次确认。④ 合入 Windows 断线/停止 fail-closed 防双播保护。验证：服务端 `cargo test` 54+1 全过；真实 L17A 音箱 E2E（硬编码验证两轮暂停 0.86~0.90s 恢复无 `?from=` 重推进度连续增长；改自适应后首次自动学习 `music_type` 3.88s 写入 `playApiMap`、第二次快路径 0.31s）；Windows 前端 Node 仿真 13/13；Windows Tauri `cargo check --offline` 通过。按用户「打包 提交 发布 同步」指令完成打包发布并同步 NAS（详见 RELEASE_CHECKLIST §23）。
23. ⏪ **整体回退发布（2026-12-30：服务端 1.0.14 / Windows 1.0.9 / 手机·平板 2.1.1，Release `v2026.12.30-2`，代码回退至 `v2026.12.29-3`）**：1.0.13/Windows 1.0.8 修复电脑端小爱暂停恢复后，手机端出现新问题，用户指令「直接回退 v2026.12.29-3 到这个版本，回退完打包提交发布同步」。将 `server/`、`web/`、`clients/`、`fnos/` 完整恢复为 tag `v2026.12.29-3`（`1ef9c78`）代码（撤销 1.0.11 托管队列、1.0.12 队列/手机防双播、1.0.13 自适应推流全部改动；删除后加的 `CastQueueTest.kt`）；版本号向上递增（服务端 1.0.14、Windows 1.0.9/10009、手机 2.1.1/29、平板 2.1.1/25），TV/兼容版/车机不变沿用原包，保证应用中心与客户端可覆盖升级。README 徽章/下载表、CHANGELOG、manifest changelog 同步回退说明。
