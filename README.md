# 小橙音乐（代号）

> 独立音乐服务端：自建曲库 + Web 端 + 小爱音箱点播（下一阶段）+ 青柠音乐客户端迁移（下一阶段）。
> **在正式切换前与「青柠音乐」完全隔离**：不改动 `car-app / tv-app / tv-app-legacy / pad-app / github-publish` 任何文件，不共用版本号、数据库、端口与发布包。

- 立项日期：2026-12-20
- 当前状态：**P1 核心后端 + P2 Web 端 已完成**（见下「进度」）
- 技术栈：**Rust**（Axum + Tokio + rusqlite/SQLite WAL + Lofty + ffmpeg 子进程）+ 原生 JS Web 端（嵌入二进制，视觉语言沿用青柠音乐客户端：深梅夜色 + 品牌猩红 + 柔光玻璃）

## 目录

```
orange-music/
├─ server/                 Rust 服务端（单二进制 xiaocheng-music）
│  ├─ Cargo.toml
│  ├─ src/                 main / config / db / models / auth / library / cover / api / error / state
│  └─ tests/lofty_probe.rs
├─ web/                    Web 端（index.html / style.css / app.js + fonts/ 自托管 Instrument Sans、Figtree 400–700 woff2 与 OFL 许可；编译时嵌入二进制）
├─ scripts/
│  ├─ env.sh               开发环境（cargo + 便携 mingw gcc 的 PATH/CC/AR）
│  ├─ make-covers.mjs      渲染 5 张渐变测试封面（与网页/客户端占位封面同款样式）
│  ├─ make-fixtures.sh     生成测试音频（FLAC/MP3/OGG/ALAC/AAC，含标签/内嵌封面/目录封面/无标签）
│  ├─ smoke_test.py        端到端冒烟测试（50 项断言：鉴权/扫描/搜索/收藏/历史/封面/Range/转码/幂等/搬家/缺失对账）
│  ├─ shoot.mjs            Chrome headless 多视口截图自检（puppeteer-core，截图落 .hallmark/review/）
│  └─ dev-run.sh           一键启动开发实例（测试数据目录 devdata）
├─ docs/API.md             API v1 契约（给客户端适配用）
├─ reports/                可行性调研报告（feasibility-2026-12-20.md）
├─ testdata/               测试曲库（由 make-fixtures.sh 生成，已 gitignore）
├─ devdata/                开发运行数据（SQLite、封面缓存、日志，已 gitignore）
└─ .toolchain/             便携 mingw-w64 gcc（仅 Windows 编译 C 依赖用，已 gitignore）
```

## 进度

| 阶段 | 内容 | 状态 |
| --- | --- | --- |
| P0 | 立项、隔离目录、接口契约、测试曲库 | ✅ 完成 |
| P1 | 核心后端：扫描入库 / 标签与封面 / 稳定 ID / 搜索 / 登录 / 曲库 API / Range 流 / ffmpeg 转码 / 歌词 / 收藏 / 历史 / 扫描任务 | ✅ 完成（冒烟 50/50） |
| P2 | Web 端：登录、**三栏仪表盘首页（Bento 卡片 / 筛选胶囊 / 右侧正在播放与最近播放）**、歌曲/专辑/歌手/收藏、搜索、底部聆听台、播放页（滚动歌词 / 队列 / 歌曲信息 / 播放模式）、进度/音量、扫描曲库、登录态持久化 | ✅ 完成（浏览器实测） |
| P3 | 小爱点歌台接入（独立适配服务 + L17A 真机联调） | ⏳ 下一步 |
| P4 | 青柠 4 端客户端加 `MusicBackend` + 小橙 provider（保留飞牛可切回） | ⏳ |
| P5 | 飞牛收藏/历史/歌单迁移与回滚预案 | ⏳ |
| P6 | 切换、观察期、恢复「青柠音乐」名称 | ⏳ |

## Web 端设计（2026-12-20 二次重做 · 对齐青柠音乐客户端）

- 视觉语言直接取自青柠音乐（车机 / TV / HD）的设计令牌：深梅夜色 `#0A090B / #100D11 / #1C1B21`、品牌猩红 `#FF4D6A / #FFB1B9 / #E8263F`、薄荷 `#A9D8C7` 仅用于状态；标题用 700 字重紧字距，按钮为粉色胶囊，卡片与浮层为柔光玻璃（顶部内高光 + 白 10% 描边）。
- 背景氛围光跟着正在播放的封面走：`sampleCover()` 用 Canvas 取封面主色（按饱和度平方加权、明度压到 0.36，与客户端 `CoverSeed.kt` 同算法），实时更新 CSS 变量 `--ambient`。
- 无封面曲目自动生成程序化封面：沿用客户端 8 组占位色板 + 斜向渐变 + 两枚半透明圆 + 细环（`.art--gen`）；歌手头像用同色板渐变 + 首字。
- 首页：最近入库 Hero 大卡（按专辑色板着色的径向渐变 + 叠放封面）+ 我的收藏 / 最近播放玻璃侧卡 + 「全部专辑」网格 + 「最近入库」歌曲列表。
- 版式（三栏仪表盘）：**左侧菜单栏**（品牌标 + 菜单：首页/搜索/全部歌曲/专辑/歌手 + 「我的专辑」圆形封面快捷入口与扫描按钮 + 底部收藏/最近播放/退出登录）+ **顶栏**（搜索胶囊 + 圆形搜索按钮 + 播放页入口 + 用户头像）+ **主内容区** + **右侧栏**（「正在播放」卡片 + 「最近播放」列表）；≥1280px 显示右栏并隐藏底部聆听台，≤1279px 自动隐藏右栏恢复底部「聆听台」。
- 首页仪表盘：顶部**筛选胶囊**（全部 / 无损音质 / 我的收藏 / 取材自曲库的流派标签）联动下方「最近入库」歌曲列表；中间 **Bento 六宫格卡片**：① **推荐歌曲**大卡（轮播幻灯片：收藏优先、其次无损，最多 6 首，每 6 秒自动淡入淡出切换，底部圆点可手动切换，悬停或键盘聚焦时暂停，点击即播当前这首；`prefers-reduced-motion` 下不自动播放）② **我的收藏**数量卡 ③ **漫游播放**卡（点击把整库打乱成播放队列并切到随机模式开播）④ 继续聆听 ⑤ 专辑全览·封面拼贴 ⑥ 全部歌曲；卡片配色取自青柠色板，右侧配封面渐隐图。
- 右侧「正在播放」卡片：圆形封面（播放时缓慢旋转）+ SVG 进度环（跟随进度）、`0:01 / 0:06` 时间区间、歌名/歌手、上一首 / 圆形粉色播放键 / 下一首、随机与循环两个模式键（与播放页三态模式同步）；点击封面/歌名区打开播放页。下方「最近播放」显示最近 4 首（圆形封面，点击即播，查看全部）。
- 其它视图（全部歌曲 / 专辑 / 歌手 / 收藏 / 最近播放 / 搜索 / 专辑与歌手详情）沿用统一外壳：页头大标题 + 数量说明 + 播放全部，内容区与底部固定布局不变；专辑/歌手详情页左侧粘性封面列 + 右侧曲目列表。
- 播放页（点底栏曲目区域展开）：全屏浮层，背景为封面模糊底 + 随封面变化的氛围光；左侧标题/歌手 + 滚动 LRC 歌词（当前行放大加粗、上下渐隐遮罩、支持同时间戳译文与行内 `\u2009` 译文）+ 格式/收藏/歌曲信息胶囊 + 进度推子 + 播放模式（列表循环 / 单曲循环 / 随机）/ 上一首 / 播放 / 下一首 / 队列；右侧大封面；右上角抽屉展示「播放队列」（点选跳播）与「歌曲信息」（格式、编码、采样率、位深、码率、声道、大小、年份、流派等）；「收起」按钮或 Esc 关闭。浏览器不能直放的格式（如 ALAC）在 `audio` 报错时自动回退到 `/api/v1/transcode/{id}?codec=mp3` 转码播放。
- 字体自托管：`Instrument Sans`（标题/数字，400–700）+ `Figtree`（正文，400–700），中文回退 PingFang / HarmonyOS Sans / MiSans / 微软雅黑；服务端 `/fonts/{name}` 内嵌字节，离线可用。
- 可用性：全部图标为内联 SVG（无 emoji）；`:focus-visible` 粉色描边；`prefers-reduced-motion` 降级；悬停样式只在 `(hover: hover) and (pointer: fine)` 生效；`overflow-x: clip`，390 / 768 / 1280 / 1440 / 1920 实测无横向溢出（≤640px 索引栏变顶部横条、底栏固定并留出底部内边距）。
- 规范检查：`sloplint`（Hallmark，`--genre atmospheric --scope app`）静态与 `--render` 渲染均为 **0 FAIL / 0 REFLEX / 0 WARN**（颜色/间距全部收进 `:root` 令牌，间距落在 4px 网格）。截图在 `.hallmark/review/`（本地产物，不入库）。
- 重新截图：`node scripts/shoot.mjs http://127.0.0.1:58300`；重做测试封面：`node scripts/make-covers.mjs`（均依赖工作区根 `node_modules` 的 puppeteer-core 与本机 Chrome）。

## 运行（开发）

环境：Windows + Git Bash；Rust（GNU 工具链，`~/.cargo/bin`）+ `orange-music/.toolchain/mingw64`（便携 gcc，编译 SQLite 等 C 依赖）；`ffmpeg`/`ffprobe` 在 PATH；Python 3（仅冒烟测试用）。

```bash
source orange-music/scripts/env.sh          # 配好 PATH/CC/AR
bash orange-music/scripts/make-fixtures.sh  # 生成测试曲库 testdata/music
cd orange-music/server && cargo build --release
```

启动：

```bash
# 最小启动（首次启动会创建管理员并打印随机密码；也可 --admin-password 指定）
./target/release/xiaocheng-music.exe \
  --bind 0.0.0.0:58300 \
  --data-dir ../devdata \
  --music-dirs ../testdata/music \
  --admin-user admin --admin-password <你的密码> \
  --scan-on-start
```

浏览器打开 `http://127.0.0.1:58300`，用上面账号登录。

### 配置项（命令行参数 / 环境变量）

| 参数 | 环境变量 | 默认 | 说明 |
| --- | --- | --- | --- |
| `--bind` | `XC_BIND` | `0.0.0.0:58300` | 监听地址 |
| `--data-dir` | `XC_DATA_DIR` | `./data` | 数据目录：`xiaocheng.db`、`covers/`（原图+缩略图） |
| `--music-dirs` | `XC_MUSIC_DIRS` | 空 | 音乐目录，逗号分隔；**只读访问，不会改动文件** |
| `--admin-user` | `XC_ADMIN_USER` | `admin` | 首次启动创建的管理员用户名 |
| `--admin-password` | `XC_ADMIN_PASSWORD` | 随机生成 | 首次启动管理员密码（已存在用户时不覆盖） |
| `--public-base` | `XC_PUBLIC_BASE` | 空 | 对外基础地址（给外部/音箱访问留的，当前 API 返回相对路径） |
| `--scan-on-start` | `XC_SCAN_ON_START` | `false` | 启动后立即扫描一次 |
| `--ffmpeg` / `--ffprobe` | `XC_FFMPEG` / `XC_FFPROBE` | `ffmpeg` / `ffprobe` | 外部工具路径 |
| `--transcode` | `XC_TRANSCODE` | `true` | 是否启用 `/api/v1/transcode` |

## 测试

```bash
# 服务端启动后（端口一致）
python orange-music/scripts/smoke_test.py --base http://127.0.0.1:58300 \
  --music orange-music/testdata/music --user admin --password <你的密码>
```

冒烟覆盖：健康检查、未登录 401、错密码 401、登录 Cookie/Token、曲库元数据（FLAC/MP3/OGG/ALAC/AAC、内嵌封面、目录封面、无标签兜底）、专辑/歌手/统计、中文与英文搜索、歌词 sidecar、收藏增删查、播放历史去重排序、封面原图与缩略图、Range（0-99 / 100- / -50 / 越界 416 / `?token=`）、ffmpeg 转码（ALAC→MP3、FLAC 重封装、非法格式 400）、重复扫描幂等（新增 0/跳过 6）、改名搬家保留稳定 ID、移走缺失与放回恢复。

## 已实现的设计要点

- **扫描**：`walkdir` 遍历 → `rayon` 并行用 Lofty 解析标签/封面（失败用 ffprobe 兜底）→ 单事务写库；`mtime+size` 未变直接跳过；MP4/M4A 用 `Mp4Properties` 精确区分 AAC/ALAC；无内嵌封面时用同目录 `cover.jpg/folder.jpg/front.jpg…` 兜底。
- **稳定 ID / 搬家**：曲目主键为随机 UUID；另存 `pid`（歌名|歌手|专辑|时长秒|轨号 的哈希）；路径消失的曲目若在别处出现同 `pid` 文件，直接复用原 ID（收藏/历史不断）；全量对账只对「本次实际扫到的根目录」标 `missing=1`，未挂载目录不动。
- **封面**：按内容 sha256 去重存原图；请求带 `size` 时懒生成 JPEG 缩略图缓存（Lanczos3）。
- **流媒体**：`GET /api/v1/stream/{id}` 支持 `Range`（206 / 416 / 后缀区间 / `Accept-Ranges: bytes`）。
- **转码**：`GET /api/v1/transcode/{id}?codec=mp3|flac|aac|opus&bitrate=320&start=0`，ffmpeg 管道输出、客户端断开即杀掉进程；当前为 progressive 流（`Accept-Ranges: none`），HLS 会话留待后续按客户端需要再加。
- **鉴权**：Argon2 密码哈希；登录返回 token 并种 `xc_token` HttpOnly Cookie；`Authorization: Bearer` / Cookie / `?token=` 三选一（`<audio>` 用 query）。
- **删除/修改音乐文件**：服务端只读音乐目录；v0 不提供删歌/写标签接口。

## 下一步（P3）

1. 小爱点歌台（`ziyang89/xiaoai-jukebox`，Node 22，端口 58092）作为独立「音箱适配服务」接入：小橙核心提供内部 API（取曲库/签发短效媒体 URL/目标格式），点歌台负责 MIoT/UBus 下发、拉流判定、队列与页面；
2. 真机（Sound Pro / L17A）联调：小橙 Web 点歌 → 小爱出声；ALAC 自动转码；
3. 之后再做 P4 客户端适配与 P5 迁移。

## 许可 / 隔离

- 本目录为独立项目（代号小橙音乐），尚未决定开源方式；如需复用 `xiaoai-jukebox`（CC BY-SA 4.0）代码需保留署名并以同协议共享。
- 严禁在本项目完成前修改青柠音乐的任何工程/发布物。
