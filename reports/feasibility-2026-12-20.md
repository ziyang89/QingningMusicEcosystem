# 青柠音乐 · 独立音乐服务端可行性调研报告

- 日期：2026-12-20
- 代号：**青柠音乐**（正式切换前与「青柠音乐」完全隔离，本报告只读调研，未改动青柠任何工程/安装包/仓库）
- 结论范围：自建服务端替代飞牛（fnOS）音乐 + Web 端 + 接入既有 4 个 Android 客户端 + 复用「小爱点歌台」实现小爱音箱点播

---

## 1. 结论摘要

**可行，但不是「把飞牛换掉」这么简单，而是一次独立服务端产品的重建。** 建议分三步走：先做青柠核心（曲库/播放/API），再接小爱，最后才改青柠客户端。

| 问题 | 结论 |
| --- | --- |
| 难度 | **中高**。核心逻辑不复杂，但覆盖面广：扫描入库、标签/封面、流媒体+转码、认证、Web 端、音箱适配、4 个客户端迁移 |
| 语言 | **Rust 可行且推荐作为首选**（Axum + Tokio + SQLx/SQLite + Lofty + ffmpeg 子进程），也能用 Go 更快交付；不建议 Zig/Elixir 等 |
| 能不能直接复用现成的 | **可以先用 Navidrome 之类做基线对照**，但你要「自研 + 接小爱 + 自定推荐」，最终仍要自己写核心 |
| 小爱点歌台 | **不用重写**。现有 `xiaoai-jukebox` 已直连小米官方接口，作为独立「音箱适配服务」接入青柠即可 |
| 关键非技术风险 | 小米云接口非公开、会变；飞牛数据库/接口非公开；4 个客户端代码重复需要同步改 |
| 隔离 | 独立目录 `orange-music/`、独立端口、独立数据库；青柠现有工程一行不动，直到切换 |

---

## 2. 现象与边界（现状核查）

**用户目标**：彻底摆脱飞牛音乐服务端依赖 → 写一个自己的 Web 服务端（代号青柠音乐）→ 加上小爱点歌台能力（流转到小爱音箱播放）→ 青柠音乐 4 个客户端全部接入 → 验证无问题后从「青柠音乐」改回「青柠音乐」。

**现状事实（已核对仓库/本地源码）**：

| 对象 | 现状 | 依据 |
| --- | --- | --- |
| 4 个 Android 客户端 | 车机 `0.9.30` / TV `1.7.3` / TV 兼容版 `1.7.3` / 平板 HD `1.0.3`，均直接连飞牛私有 API | 各工程 `data/FnMusicApi.kt`、`LibraryRepository.kt` |
| 私有接口面 | 登录 `password-login`(sha256 密码 + deviceId → userToken)，`Cookie: music-token`；`track/list`、`album/list`、`lyric/list`、`favorite-track/*`、`play-history/list`、`track/stream`(Range)、`track/transcode`+HLS+heartbeat/quit、`static/cover` | `FnMusicApi.kt` 注释与实现；飞牛论坛用户帖也确认其为自研私有 API、不兼容 Subsonic |
| 曲目模型 | `Track(title, artist, album, albumId, durationMs, coverUri, streamUri, format, genre, codec, bitrate, sampleRate, channels, bitDepth, sizeBytes…)` | `data/model/Models.kt` |
| 本地缓存 | 手写二进制快照 `library_snapshot.bin`，带 `host` 字段，**换服务器地址会自动作废** | `LibraryCache.kt` |
| 小爱点歌台 | 独立仓库 `ziyang89/xiaoai-jukebox` v2.3.14，Node.js 22、**零 npm 依赖**、单端口 `58092`；进程内直连小米官方 `account.xiaomi.com` / MIoT / UBus；**2026-12-08 起已去掉 Songloft/xiaomusic 依赖** | GitHub README |
| 音箱能力 | 音箱自己来拉 `http://<内网IP>:58092/audio/<file>`；Sound Pro（L17A）实测最稳：FLAC 可直通、ALAC 不认（自动转码）、AAC 直通；其它型号接口/行为不同；播放状态用「设备状态+挂钟+音频传输记录」校验 | README 已知限制 |
| 点歌台已有功能 | 曲库扫描/搜索/入队、投票切歌、点赞前移、热歌榜、随机电台、定时关闭、聊天室、手机页/大屏页/TV APK、格式自适应转码 | README |

**证据局限**：
- 本轮为**只读调研**，未搭原型、未改任何代码、未接触真实 NAS 写操作。
- 飞牛内部数据库 schema、收藏/历史迁移可行性：未实测（需停机导出验证）。
- 小米账号/设备：点歌台仓库有真机实测记录（L17A），但青柠接入后重新联调仍需真机验证。
- 调研协作中：`playback-transcode`、`protocol-compat` 两位成员初版任务因上游网络错误（HTTP 502 / HTTP2 stream failed）失败，已重派精简任务完成；结论不受影响但覆盖面略窄。

---

## 3. 判定路径（专家团 Workflow）

- **Workflow C（接外部服务）+ Workflow D（部署/数据/容量）** 混合。
- 成员结论一句话：
  - `library-ingest`（曲库/数据）：Rust（Lofty + SQLite/sqlx + FTS5）可行；扫描解析并行、SQLite 单写者、NAS 用定期幂等增量扫描，不依赖 inotify；稳定 ID 与路径分离（借鉴 Navidrome PID 思路）。
  - `protocol-compat`（协议/客户端）：**不能只换地址**——客户端用的是飞牛私有协议，OpenSubsonic/Navidrome 不是它的替代品；推荐「最小自有 API（或最小 OpenSubsonic 子集）+ 客户端加协议适配层」。
  - `playback-transcode`（播放/小爱）：音箱必须能 HTTP 反向拉流；**点歌台作为独立适配服务**，核心只管媒体与授权，不让小米账号/设备逻辑污染曲库核心。

---

## 4. 关键发现（为什么不能简单替换）

1. **飞牛音乐没有公开 API，也没有 Subsonic 兼容层**。现成第三方客户端都是逆向的私有 `/music/api/v1`。自建服务端要么复刻这套私有协议（兼容旧客户端零改动，但等于锁死在别人的接口上），要么定义自己的协议并改客户端。
2. **4 个客户端是 4 份重复代码**（`car-app / tv-app / tv-app-legacy / pad-app` 各自带一份 `FnMusicApi.kt`、`LibraryRepository.kt`、`LibraryCache.kt`）。协议一改，四处都要改、四处都要回归，这是工时大头之一。
3. **转码链路不是普通 Range 流那么简单**。客户端期望：`track/transcode` 建任务 → HLS（fMP4, 2s 分片）→ 每 10s heartbeat → quit。新服务端要么实现同等 HLS+会话，要么简化成「直链 + progressive 转码 + Range」并同步改客户端播放分支。
4. **播放历史/收藏目前分别存在各客户端本地 + 飞牛服务端**（`/favorite-track/*`、`/play-history/list`）。新服务端需要自己的用户/收藏/历史/歌单模型，且迁移时要用稳定 ID 对齐，否则收藏会错绑。
5. **小爱点歌台已经脱离对第三方音乐服务的依赖**，这是最大的「省事项」：它的核心价值（小米登录、设备控制、拉流判定、转码）可以直接用；缺的是「和曲库统一」——即让青柠的曲库成为它的曲库来源、青柠的 Web 端能点歌。
6. **Rust 生态够用**：Lofty 支持 MP3/FLAC/MP4/Ogg/Opus/WAV/AIFF/AAC/APE/WavPack 等标签与内嵌封面；Symphonia 可做纯 Rust 解码/时长探测（部分格式状态一般）；SQLite WAL + sqlx；FTS5 做搜索（中文需分词/ngram 设计）；ffmpeg 做转码与兜底探测。

---

## 5. 推荐总体架构

```
┌──────────────────────────── 青柠音乐（独立项目） ────────────────────────────┐
│                                                                              │
│  Web 端（浏览器 SPA）          青柠 4 客户端（改协议适配后）                   │
│        │                              │                                      │
│        └──────────────┬───────────────┘                                      │
│                       ▼  HTTPS/HTTP  青柠 API v1（JSON，Bearer/Token）        │
│           ┌───────────────────────────┐     （二期可选：OpenSubsonic 子集 /rest）│
│           │       青柠核心服务 (Rust)   │                                      │
│           │  auth / library / search  │◄──── 扫描器：Lofty 标签 + 封面      │
│           │  playlist / favorite      │◄──── SQLite(WAL, 本地盘) + FTS5     │
│           │  stream(Range) / transcode │◄──── ffmpeg 子进程 + 缓存          │
│           │  jukebox 内部适配 API      │                                      │
│           └───────────┬───────────────┘                                      │
│                       │ 内部 HTTP（短效签名 URL / trackId / 目标格式）        │
│           ┌───────────▼───────────────┐                                      │
│           │ 小爱点歌台（沿用 xiaoai-   │── MIoT/UBus ──► 小爱音箱（L17A 等）  │
│           │ jukebox，Node 22，58092）  │◄── 音箱来拉 /audio/<token>           │
│           └───────────────────────────┘                                      │
│                                                                              │
│  存储：只读挂载 NAS 音乐目录 │ 本机盘：SQLite、封面缓存、转码缓存、用户数据     │
└──────────────────────────────────────────────────────────────────────────────┘
```

**架构裁定（定下来再动手）**：

| 决策点 | 结论 | 理由 |
| --- | --- | --- |
| 语言 | Rust 后端（Axum + Tokio + SQLx SQLite + Lofty + ffmpeg CLI） | 单二进制、内存占用低（适合 i3-7100 / N150 类 NAS）、类型安全、生态够；Go 作为备选（更快交付） |
| Web 前端 | TypeScript + Vite（React 或 Svelte 均可），只做自己的界面 | 不依赖飞牛前端；可复用青柠主题；点歌台现有页面可作参考 |
| 对外协议 | **青柠 API v1（自有 JSON）为主**；`/rest` OpenSubsonic 子集做二期可选 | 4 个客户端适配成本一样，但自有 API 字段直接对应现有 `Track` 模型，省掉 Subsonic 信封/字段映射；标准协议留给生态 |
| 小爱接入 | **独立点歌台服务**，核心只暴露内部 API（`POST /internal/jukebox/play-request` 等） | 小米接口会变、型号差异大，隔离后可单独升级/停用；凭据不进入核心 |
| 转码 | ffmpeg 子进程；首版先做「直通 Range + mp3/flac 转码（可选 HLS 或 progressive）」 | 对齐现有客户端 HLS 分支还是改客户端，进阶段 1 先定 |
| ID | 曲目/专辑/歌手用**稳定 ID**（内部生成 UUID/ULID），另存 PID（路径/指纹/MBID）做搬家匹配 | 收藏/历史/歌单不因重扫或改名丢失 |
| 存储 | 音乐文件只读挂载；SQLite/WAL/缓存放本机盘 | SQLite 不能放网络盘；NAS 定期幂等增量扫描 |

---

## 6. 实施步骤与预估（单人 + AI 辅助，人日按 6h 有效工作估算）

| 阶段 | 内容 | 交付/验收 | 人日（估） |
| --- | --- | --- | --- |
| **P0 立项与基线** | 建独立目录/仓库 `orange-music`；采集真实样本曲库（30–50 首覆盖 MP3/FLAC/M4A/ALAC/APE/DSF/Opus/无标签/中文长曲名）；写接口契约 v1；决定 HLS vs progressive；确认 NAS 存储协议（SMB/NFS/本地盘） | 契约文档 + 样本集 + 基线指标（扫描耗时、内存） | 2–4 |
| **P1 核心 MVP（后端）** | 配置/日志/启动；扫描入库（并行解析、单写 SQLite、增量+missing 对账）；Lofty 标签/封面；稳定 ID/PID；FTS5 搜索（中文分词方案）；登录与 token；曲库/专辑/歌手/搜索 API；`stream`(Range/206/416)；`cover`；歌词读取；可选 ffmpeg 转码 | curl/脚本跑通：扫描 N 千首无漏无重、Range 拖动、重扫零重复、断挂载不误删 | 20–32 |
| **P2 Web 端** | 登录页、曲库浏览（全部/歌手/专辑/最近添加）、搜索、播放条、歌单/收藏、设置（音乐目录、转码、用户管理）、任务进度 | 浏览器可完成日常听歌与库管理 | 10–16 |
| **P3 小爱接入** | 核心内部适配 API（鉴权/媒体 URL/目标格式）；点歌台接入青柠曲库；L17A 真机联调（点歌→出声→进度→停止/切歌/定时）；错误归一与重试 | 青柠 Web 里点一首 → 小爱音箱播放；状态正确 | 7–12 |
| **P4 客户端适配** | 4 个工程统一抽 `MusicBackend`/Provider 层，新增青柠 provider（登录、曲库、封面、歌词、播放/转码、收藏、历史）；保留飞牛 provider 可切换；回归车机/TV/平板/老电视 | 4 端均可连青柠；关键路径回归通过；可切回飞牛 | 8–14 |
| **P5 数据迁移与灰度** | 停机导出 fnOS 收藏/历史/歌单（schema 未知，先做只读解析脚本）；按指纹/路径映射到青柠稳定 ID；双跑对比；回滚预案 | 迁移报告（成功/失败清单）；旧数据无损 | 3–6 |
| **P6 切换与更名** | 默认服务器指向青柠；旧飞牛下线观察期；无问题后恢复「青柠音乐」名称与品牌 | 全端切换完成 | 1–3 |
| **合计** | **MVP（P0–P3，不含客户端与迁移）≈ 39–64 人日；全量（含 P4–P6）≈ 51–87 人日** | | |

**换算**：全职 1 人约 2.5–4 个月；业余（每周约 10–15 小时，折算 0.3–0.4 人/周）约 4–8 个月。数字是工程判断，误差 ±30%。

**若想更快验证（可选的 1–2 周前置实验）**：
- 先不上自研：用 **Navidrome** 跑起来 + 一个薄适配层（或 Subsonic 客户端）验证「曲库扫描 + 网页 + 手机播放」是否满足日常，积累需求清单，再决定哪些自己做。代价：Navidrome 不兼容飞牛私有 API，青柠客户端仍要改，最终仍要自研核心。

---

## 7. Rust / 语言选型讨论

| 语言 | 优势 | 劣势 | 结论 |
| --- | --- | --- | --- |
| **Rust** | 单二进制、低内存、无 GC、类型安全；Lofty/Symphonia/sqlx/Axum 生态齐；适合写长期跑的 NAS 服务 | 编译慢、异步流式/生命周期门槛高、AI 辅助时返工略多、转码仍需 ffmpeg 子进程 | **推荐**：青柠核心生命周期长、资源敏感（NAS），值得 |
| **Go** | 交付最快；Navidrome 已验证同路线；goroutine 写流式简单；交叉编译容易 | 运行内存略高、泛型/错误处理略繁、标签解析多依赖 CGO/第三方 | 若要「尽快能用」可作备选；与 Rust 比差 20–30% 工期 |
| **TypeScript（Node/Bun）** | 与点歌台同栈、Web 全栈统一 | 扫描大库 CPU/内存弱、重转码调度弱 | 只适合做 Web 前端/点歌台适配，不做核心 |
| **Zig / Elixir / Kotlin** | — | 生态/招人/资料少，音乐标签/音频库支持弱 | 不建议（除非你个人偏好） |

**Rust 技术栈建议**：
- Web：`axum` + `tower-http`（Range/静态/压缩）+ `tokio`
- DB：`sqlx`（SQLite，本地盘 WAL）+ `rusqlite` 备选
- 标签/封面：`lofty`；解码/时长兜底：`symphonia` 或 `ffprobe`
- 转码：`tokio::process` 调 `ffmpeg`（软编 libmp3lame/flac/aac；可选 `libsoxr` 重采样），任务队列 + 缓存目录 + 并发上限
- 搜索：SQLite `FTS5`（中文用 bigram/自定义分词，短词 `LIKE` 兜底）；规模大再考虑 `tantivy`
- 认证：`argon2` 密码哈希 + 随机 token（`rand`），HTTPS 反代（Caddy/Nginx）或内网 HTTP
- 前端：`Vite + (React|Svelte) + TypeScript`（与 Phase 2 对应）

---

## 8. 小爱点歌台接入边界（复用范围）

**直接复用（不重写）**：小米账号登录与验证码流程、设备枚举/选择、MIoT/UBus 下发、音箱拉流的播放状态判定、格式能力表（L17A：MP3/FLAC/AAC 直通，ALAC 转码）、队列/投票/点赞/定时关闭/聊天等玩法页面。

**需要新建的桥**：
1. 青柠核心 → 点歌台：提供「曲库/搜索」数据源（或让点歌台通过内部 API 搜索青柠曲库）；
2. 青柠核心 → 点歌台：为每个播放请求签发**短效媒体 URL**（带 token、过期时间、目标格式），音箱只拿到这个 URL；
3. 点歌台 → 青柠核心：回报播放状态/结束（可选，用于「正在播放」展示统一）；
4. Web 端统一：点歌台页面可嵌入/反代到青柠 Web（同域），或用青柠自己的「点歌台」页调用其 API。

**风险约束**：
- 音箱必须能访问到 `publicBase`（同局域网或可路由；固定 IP/DHCP 保留；防火墙放行端口）；**不要把点歌台裸暴露公网**。
- 小米账号密码/登录态属敏感凭据：独立数据目录、权限最小化、日志脱敏、备份加密；不要写进 `.env`/代码/镜像。
- 小米非公开接口可能变更；不同型号行为不同，先只承诺 L17A，其它型号按真机逐个适配。
- 许可：点歌台为 CC BY-SA 4.0，复用/修改需保留署名并以同协议共享（青柠若复用其代码要注意协议兼容）。

---

## 9. 验证口径（怎样算「成了」）

| 阶段 | 验收标准 |
| --- | --- |
| P1 | 样本库扫描：文件数=入库数、重复扫描零新增、移动文件后稳定 ID 不变且收藏/历史仍指向同一曲；中文/英文/生僻字搜索命中；`stream` 支持 Range 拖动；NAS 断连不误删；内存/CPU 在 NAS 上可接受 |
| P2 | 浏览器完成：登录、浏览、搜索、播放整首、切歌、收藏、建歌单、改设置 |
| P3 | 青柠 Web 点歌 → 小爱音箱 5–20s 内出声；进度/暂停/切歌/停止正确；ALAC 自动转码；断网/重启服务后恢复；日志无凭据泄漏 |
| P4 | 4 个客户端各自：登录青柠、首页/音乐库/搜索/播放页/歌词/收藏/队列/Jukebox 入口正常；车机媒体键、TV 遥控、平板沉浸歌词回归；可一键切回飞牛 |
| P5 | 迁移报告：收藏/历史/歌单逐条映射；未匹配项清晰列出可人工处理；回滚脚本可用 |
| P6 | 观察期 2 周无 P0/P1 问题后，才把「青柠」改回「青柠」品牌名 |

---

## 10. 未决与风险

- **最大的不确定**：飞牛内部数据库能否导出收藏/历史/歌单；以及 4 个客户端改造的真实工作量（取决于是否要保留 HLS 会话与降级链）。
- **小米云依赖**：非公开接口无 SLA；账号风控/验证码/设备固件升级都可能影响。
- **版权合规**：服务端只处理用户自有 NAS 音乐；在线封面/歌词补全接口不稳定，必须可关闭/可降级。
- **性能**：`i3-7100` 足够；若将来换 N150 类低功耗机，ffmpeg 软解并发要限流。
- **隔离纪律**：青柠完成前，青柠 4 端与 GitHub 仓库、Release、版本号保持冻结不动；青柠使用独立目录 `orange-music/`、独立数据库与端口。

---

## 11. 参考来源

- 飞牛音乐私有 API 与不支持 Subsonic（飞牛社区用户帖）: https://club.fnnas.com/forum.php?mod=viewthread&tid=74725
- OpenSubsonic 官方文档: https://opensubsonic.netlify.app/docs/ ； https://opensubsonic.netlify.app/docs/api-reference/
- Navidrome Subsonic/OpenSubsonic 兼容说明: https://www.navidrome.org/docs/developers/subsonic-api/
- Navidrome Persistent IDs: https://www.navidrome.org/docs/usage/configuration/persistent-ids/
- 小爱点歌台仓库（用户自有）: https://github.com/ziyang89/xiaoai-jukebox
- Lofty 文档: https://docs.rs/lofty/latest/lofty/
- Symphonia 文档: https://docs.rs/symphonia/0.5.5/x86_64-apple-darwin/symphonia/
- SQLite WAL: https://www.sqlite.org/wal.html ；FTS5: https://www.sqlite.org/fts5.html
- 本项目本地源码只读证据：`pad-app/.../data/FnMusicApi.kt`、`LibraryRepository.kt`、`LibraryCache.kt`、`data/model/Models.kt`
