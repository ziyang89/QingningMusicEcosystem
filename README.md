# 青柠音乐（代号）

> 独立音乐服务端：自建曲库 + Web 端 + **小爱音箱流转（0.2.0 起）** + 青柠音乐客户端迁移（下一阶段）。
> **在正式切换前与「青柠音乐」完全隔离**：不改动 `car-app / tv-app / tv-app-legacy / pad-app / github-publish` 任何文件，不共用版本号、数据库、端口与发布包。

- 立项日期：2026-12-20
- 当前状态：**P1 核心后端 + P2 Web 端 + 飞牛 .fpk 应用包 已完成**（见下「进度」）；工程目录仍叫 `orange-music/`，产品名、二进制、环境变量已统一为**青柠音乐 / `qingning-music` / `QN_*`**，飞牛应用包名为 **`com.qingning.music`**（2026-12-20 起）（2026-12-20 起不再使用旧代号）
- 技术栈：**Rust**（Axum + Tokio + rusqlite/SQLite WAL + Lofty + ffmpeg 子进程）+ 原生 JS Web 端（嵌入二进制，视觉语言沿用青柠音乐客户端：深梅夜色 + 品牌猩红 + 柔光玻璃）

## 目录

```
orange-music/
├─ server/                 Rust 服务端（单二进制 qingning-music）
│  ├─ Cargo.toml
│  ├─ src/                 main / config / db / models / auth / library / cover / api / error / state
│  └─ tests/lofty_probe.rs
├─ web/                    Web 端（index.html / style.css / app.js + fonts/ 自托管 Poppins（400–700）、JetBrains Mono（400/500）woff2 与 OFL 许可；编译时嵌入二进制）
├─ scripts/
│  ├─ env.sh               开发环境（cargo + 便携 mingw gcc 的 PATH/CC/AR）
│  ├─ make-covers.mjs      渲染 5 张渐变测试封面（与网页/客户端占位封面同款样式）
│  ├─ make-fixtures.sh     生成测试音频（FLAC/MP3/OGG/ALAC/AAC，含标签/内嵌封面/目录封面/无标签）
│  ├─ smoke_test.py        端到端冒烟测试（51 项断言：鉴权/扫描/搜索/收藏/历史/封面/Range/转码/幂等/搬家/缺失对账）
│  ├─ shoot.mjs            Chrome headless 多视口截图自检（puppeteer-core，截图落 .hallmark/review/）
│  ├─ dev-run.sh           一键启动开发实例（测试数据目录 devdata）
│  ├─ build-fnos.sh        交叉编译 Linux 静态服务端 + 生成图标 + fnpack 打包 .fpk
│  └─ make-fnos-icons.mjs  渲染飞牛应用图标（64 / 256 PNG）
├─ fnos/                   飞牛 fnOS 应用包工程（qingningmusic/ + README.md 部署说明）
├─ docs/API.md             API v1 契约（给客户端适配用）
├─ reports/                可行性调研报告（feasibility-2026-12-20.md）
├─ dist/                   打包产物（com.qingning.music_<ver>_x86.fpk，已 gitignore）
├─ testdata/               测试曲库（由 make-fixtures.sh 生成，已 gitignore）
├─ devdata/                开发运行数据（SQLite、封面缓存、日志，已 gitignore）
└─ .toolchain/             便携 mingw-w64 gcc + zig 0.14.1 + fnpack（仅 Windows 编译/打包用，已 gitignore）
```

## 进度

| 阶段 | 内容 | 状态 |
| --- | --- | --- |
| P0 | 立项、隔离目录、接口契约、测试曲库 | ✅ 完成 |
| P1 | 核心后端：扫描入库 / 标签与封面 / 稳定 ID / 搜索 / 登录 / 曲库 API / Range 流 / ffmpeg 转码 / 歌词 / 收藏 / 历史 / 扫描任务 | ✅ 完成（冒烟 50/50） |
| P2 | Web 端：登录、**三栏工作区（左导航 + 主舞台 + 右栏正在播放/最近播放/音质分布/占用）**、Bento 首页（推荐歌曲轮播 / 我的收藏 / 漫游播放 / 继续聆听 / 专辑全览 / 全部歌曲）+ 筛选胶囊 + 曲目表、全部歌曲、专辑、艺术家、收藏、最近播放、搜索、播放页（**左侧旋转黑胶唱片 + 随进度摆动唱臂、右侧滚动歌词** / 队列 / 歌曲信息 / 播放模式 / 音量 / 小爱流转占位）、`Ctrl K` 搜索、扫描曲库、登录态持久化、**设置页（账号 / 播放偏好 / 曲库 / 歌词与封面 / 小爱占位 / 关于）**、右栏音量滑杆与流转小爱音箱占位入口、**歌词与封面在线自动获取（QQ 音乐 / 网易云公开接口）**、**歌曲信息整理（ROOMusic 规则）** | ✅ 完成（浏览器实测） |
| P2.5 | 飞牛 fnOS 应用包 `.fpk`（x86_64 musl 静态二进制交叉编译 + fnpack 打包，桌面 iframe 入口 / data-share / 可访问文件授权音乐目录 / 启停脚本） | ✅ 已出包 0.1.0（待 NAS 实测） |
| P3 | **小爱音箱流转（0.2.0）**：小米账号登录（图形验证码 / 二次验证 / passToken 续期，会话持久化）+ Mina UBus 推流控制（触屏型号 `player_play_music`、其余 `player_play_url`）+ 短效拉流地址（`/api/v1/cast/audio/<token>`，mp3/flac/m4a(AAC) 直通、ALAC/APE/WAV 转 FLAC、其余转 MP3 192k 并缓存）+ Web 端流转弹层与设置卡片；参考 `ziyang89/xiaoai-jukebox` 的协议实现 | ✅ 0.2.0 完成（模拟小米云端 55 项服务端测试 + 34 项浏览器测试通过；真机 L17A 待实测） |
| P4 | 青柠 4 端客户端加 `MusicBackend` + 青柠 provider（保留飞牛可切回） | ⏳ |
| P5 | 飞牛收藏/历史/歌单迁移与回滚预案 | ⏳ |
| P6 | 切换、观察期、恢复「青柠音乐」名称 | ⏳ |

## Web 端设计（2026-12-20 按「黑胶库」界面规范 v1.0 重做）

参考稿：`F:/workbuddy/2026-12-20-15-21-34/styleguide.html`（界面规范 9 章）与同目录 `index.html`（主界面），色板与青柠车机设计同源。

- 视觉体系：暖黑 `#0A090B / #0E0B0E / #100D11`、卡片 `#171318 / #1D1820`、描边 `#2A242B`、文字 `#F1E9EC / #D6C5CA / #B9AEB3 / #9C888D`、珊瑚玫红 `#FF4D6A`；**玫红=状态**（播放/进度/焦点/收藏）、**薄荷 `#A9D8C7`=无损数据**、**沙色 `#F0C6A8`=分类**。字体自托管 **Poppins**（400–700）+ **JetBrains Mono**（400/500，数字/等宽标签），中文回退 PingFang / 微软雅黑；`/fonts/{name}` 内嵌字节，离线可用。
- 三栏常驻：**左导航 224px**（品牌标 + 菜单：首页/全部歌曲/专辑/艺术家/收藏/最近播放 + 「我的专辑」圆形封面快捷列表与扫描按钮 + 底部同步状态与退出登录）· **中间主舞台**（胶囊搜索框带 `Ctrl K`、右上用户菜单（播放页从右栏「正在播放」卡片的展开按钮进入，顶栏不再重复放入口）、分类胶囊、滚动内容区）· **右栏 320px**（「正在播放」卡片：136px 圆环进度 + 磁带图标 + `00:00 / 00:00` + 歌名/歌手 + 上一首/玫红圆形播放/下一首 + 随机/循环/收藏/静音；「最近播放」4 条；「音质分布」无损/MP3/其他占比条；「本地曲库占用」条与统计）。
- 首页 Bento（3 列，首行 180px、后两行 148px，共 3 行：`推荐(2×1) + 收藏(1×1)` / `漫游(1×1) + 继续聆听(2×1)` / `专辑全览(2×1) + 全部歌曲(1×1)`，彩色渐变 + 几何底纹 + 封面/数字内容层，整块约 508px 高，首屏即可看到曲目表；轮播幻灯片自动铺满整卡、内容底部对齐）：
  1. **推荐歌曲**（2×2 深红·叠放封面）：收藏优先→无损→其余取 6 首，6 秒自动轮播（淡入淡出），右上圆点切换，悬停/聚焦暂停，点击即播，`prefers-reduced-motion` 不自动播；
  2. **我的收藏**（1×2 暖棕·弧光）：大号已收藏数量（`n 首`）+ 心形装饰，数量实时随收藏变化 → 收藏视图；
  3. **漫游播放**（1×1 玫红·斜纹）：随机图标徽标 + 「随机播放整库 · n 首」，分页拉整库打乱成队列、切随机模式开播；
  4. **继续聆听**（2×1 琥珀·同心圆）：最近播放第一首的真实封面 + 歌名/歌手·专辑 + 「接着听」；无历史时回退「全部歌曲」；
  5. **专辑全览**（2×1 紫·波形）：3 张专辑封面拼贴 + 专辑/艺术家数量 → 专辑视图；
  6. **全部歌曲**（1×1 藏蓝·唱片）：大号曲目数（`n 首`）+ 总时长 → 全部歌曲视图。
- 曲目表：`# / 标题（封面+歌名+艺术家）/ 专辑 / 格式（无损薄荷色 + `位深/采样率` 或 `码率`）/ 时长 / 收藏`；正在播放行 = 玫红标题 + 行底色 + 左侧跳动柱三重编码；悬停出现播放图标与收藏按钮。
- 封面语言（规范 §06）：有封面用 `<img>`；缺图时「16 组暖调渐变 + 装饰（ring/bars/dot/wave/无）+ 首字」三层合成，不出现灰块。
- 视图：全部歌曲（分页加载更多）、专辑网格（悬停播放角标）、艺术家圆形网格、专辑/艺术家详情（左封面右曲目表 + 播放全部）、收藏、最近播放、搜索（歌曲/专辑/艺术家分组）；播放页为全屏浮层：封面模糊底；**左侧黑胶唱片机**（唱片中心显示封面，播放时 24s/圈旋转、暂停停在当前角度；唱臂随进度 0°→17° 缓慢摆向唱片中心，切歌回到原点），下方曲名/歌手/专辑；**右侧滚动歌词**（左对齐逐行高亮、译文）+ 格式胶囊（只保留 FLAC/MP3 等格式标签）+ 收藏 + 歌曲信息 + 小爱流转占位 + 进度条 + 播放模式/上一首/播放/下一首/队列 + 音量；队列/歌曲信息抽屉。
- 交互与可访问性：`:focus-visible` 2px 玫红描边；全部按钮/面板有 `:active` 态；悬停效果只在 `(hover: hover) and (pointer: fine)` 生效；`prefers-reduced-motion` 降级；`Ctrl/⌘ + K` 聚焦搜索、`Esc` 逐层收起；图标为内联 SVG sprite（无 emoji）；`overflow-x: clip`，390/768/1280/1440/1920 无横向溢出。
- 右栏「正在播放」卡：圆环进度 + 圆环中心为**封面唱片**（96px 圆盘显示当前曲目封面/程序化封面，播放时 18s 一圈缓慢旋转、暂停停在当前角度，未播放显示音符占位，中心留唱片孔）+ 曲目信息 + 上一首/播放/下一首；辅助控件一排 **循环 → 收藏 → 静音 → 流转到小爱音箱（占位，右上角小红点，点击提示「即将上线」）**（随机播放仍可在播放页「播放模式」里切换）；下方 **音量滑杆 + 数值**，与播放页、设置页三处联动并持久化（`localStorage.qn_prefs`）。
- 设置页（左栏底部「设置」/ 用户菜单「设置」进入，`data-view="settings"`）：**账号**（自定义头像与昵称、@用户名/角色/收藏数、退出登录；**管理员额外看到「账号管理」**：账号列表 + 新增账号表单 + 设为/取消管理员 / 重置密码 / 删除）· **播放**（音量滑杆；自动转码回退开关；转码码率 128/192/256/320 kbps 分段选择）· **曲库**（音乐目录列表 + **输入路径添加文件夹 / 逐项移除**，运行中立即生效并自动重扫，无需重启；持久化在 `data_dir/settings.json`；统计磁贴：曲目/专辑/艺术家/总时长/占用；同步状态与「扫描曲库 / 停止扫描」按钮）· **歌词与封面**（「自动获取」开关：扫描完成后 / 服务启动时 / 播放时自动联网补全缺失歌词与封面；补全状态 + 进度条 +「立即补全 / 停止补全」）· **小爱音箱**（占位：流转到小爱音箱，即将上线）· **关于**（服务端名称/版本、接口 `/api/v1`、转码是否可用、字体授权）。偏好项存 `qn_prefs`：`volume`、`autoTranscode`、`bitrate`；关闭自动转码回退后浏览器不支持的格式只提示不转码，转码请求按 `bitrate` 传参。
- 断点：≥1240 右栏 278–320px、Bento 三列；≤1240 左栏 206 / 右栏 278、Bento 两列（推荐占满、收藏+漫游并列、继续聆听占满、专辑+全部并列）、隐藏专辑列与格式列；≤980 右栏收成底部播放条（歌名 + 上一首/播放/下一首）；≤720 左栏收成顶部横向导航；≤560 Bento 单列（轮播卡固定 224px 高）；手机端播放页单列（黑胶唱片置顶）。
- 规范检查：`sloplint`（Hallmark，`--genre atmospheric --scope app`）静态与 `--render` 渲染均为 **0 FAIL / 0 REFLEX / 0 WARN**（颜色/间距全部收进 `:root` 令牌，间距吸附 4px 网格，最小字号 11px，输入框边框对比度 ≥3:1）。截图在 `.hallmark/review/`（本地产物，不入库）。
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
./target/release/qingning-music.exe \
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
| `--bind` | `QN_BIND` | `0.0.0.0:58300` | 监听地址 |
| `--data-dir` | `QN_DATA_DIR` | `./data` | 数据目录：`qingning.db`、`covers/`（原图+缩略图） |
| `--music-dirs` | `QN_MUSIC_DIRS` | 空 | 音乐目录，逗号分隔；**只读访问，不会改动文件** |
| `--admin-user` | `QN_ADMIN_USER` | `admin` | 首次启动创建的管理员用户名 |
| `--admin-password` | `QN_ADMIN_PASSWORD` | 随机生成 | 首次启动管理员密码（已存在用户时不覆盖；飞牛包默认 `qingning1234`） |
| `--scan-on-start` | `QN_SCAN_ON_START` | `false` | 启动后立即扫描一次 |
| `--ffmpeg` / `--ffprobe` | `QN_FFMPEG` / `QN_FFPROBE` | `ffmpeg` / `ffprobe` | 外部工具路径 |
| `--transcode` | `QN_TRANSCODE` | `true` | 是否启用 `/api/v1/transcode` |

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
- **鉴权**：Argon2 密码哈希；登录返回 token 并种 `qn_token` HttpOnly Cookie；`Authorization: Bearer` / Cookie / `?token=` 三选一（`<audio>` 用 query）。
- **删除/修改音乐文件**：服务端只读音乐目录；v0 不提供删歌/写标签接口。
- **单曲队列自动随机（0.1.18）**：播放列表只有一首歌且没有设置单曲循环时，这首歌放完（或点下一首）不再原地循环，而是自动切到随机播放——拉取整库打乱成新队列（避开当前这首作为第一首）接着随机放，右栏与播放页的模式按钮同步显示随机播放，并提示「播放列表只有一首歌，已自动切换为随机播放」；开了单曲循环则照旧单曲重复。
- **小爱音箱流转（0.2.0）**：① 服务端新增 `server/src/xiaomi.rs`（参考 `ziyang89/xiaoai-jukebox` v2.3.14 的 MinaEngine，CC BY-SA 4.0）——直连 `account.xiaomi.com` 三步密码登录（MD5 密码、图形验证码、短信/邮箱二次验证）、`serviceToken` 12h 有效期 + `passToken` 静默续期 + 账号密码重登兜底、`admin/v2/device_list` 设备发现与自动挑选（在线 L17A → 在线 → 第一台）、`api2.mina.mi.com/remote/ubus` 推流（触屏型号 `player_play_music`，失败回退 `player_play_url`）/ `player_get_play_status` / `player_play_operation`（pause/play/stop）/ `player_set_volume`；会话与配置存 `data_dir/xiaomi.json`、`xiaomi-session.json`（0600，密码不下发浏览器）；凭据失效自动续期重试一次。② 流转媒体：`POST /api/v1/cast/play` 先 `plan_playback`（同点歌台规则：mp3 恒直通、flac 直通、m4a+aac 直通、alac/ape/wav 等无损转 FLAC、其余转 MP3 192k，ffmpeg 转码缓存在 `data_dir/cast_cache/`，上限 1.5GB/400 首按旧删），签发随机令牌 `/api/v1/cast/audio/<token>`（12h 有效、无需登录、支持 Range，纯 ASCII 地址）；`dryRun: true` 只准备地址与缓存便于自测。③ Web 端：右栏与播放页的流转按钮（`#npcCast`/`#plCast`）不再占位，打开「流转到小爱音箱」弹层——设备/当前曲目/状态行（4s 轮询 `/cast/live`，正在播我们的流时按钮亮红点）、把当前歌曲推送到小爱（成功后自动暂停本机播放）、暂停/继续/停止、音箱音量滑杆；设置页「小爱音箱」卡片（管理员）：小米账号登录 / 图形验证码（含换一张）/ 二次验证、目标音箱下拉（设备多时切换）、解除绑定、音箱访问地址（可选，留空自动取当前访问 Host 或本机局域网 IP）。④ 新增环境变量 `QN_XIAOMI_ACCOUNT_BASE` / `QN_XIAOMI_API_BASE` 便于用模拟云端做离线联调。
- **第二轮梳理（0.1.22）**：① 视图代次守卫——快速连续切菜单/搜索/打开专辑与艺术家时，先发出的慢请求返回后若已过期直接丢弃，不再把新页面盖回去；② 取消在线补全改为独立状态 `cancelled`（显示「已取消在线补全」并提示），不再误报「补全失败」；③ 扫描状态轮询只保留一条定时器链；④ 封面回收只清理入库超过 1 小时的孤儿封面，避免与在线补全并发时误删刚存入的封面；⑤ 合并重复的 visibilitychange 监听。\n- **全面优化（0.1.21）**：① 队列/当前曲/播放模式/进度按账号存 localStorage，刷新或重新登录自动恢复（不自动播放）；② 队列抽屉虚拟滚动（几千首也只渲染可视窗口）；③ 搜索艺术家同时匹配原始联合署名（搜「张学友/周慧敏」能出拆分后的艺术家），搜索结果与艺术家详情页会在后台补到头像后自动刷新；④ 单个艺术家曲目上限 500→5000；⑤ 播放次数改独立计数表 `track_plays`（排序更快），播放历史每账号只留最近 500 条；⑥ 数据库改用多连接池（WAL 读并发）；⑦ 只读接口加 ETag/304（已有 gzip 压缩）；⑧ 登录失败 5 分钟 8 次限流；未登录不再从 `/health` 读音乐目录；⑨ 扫描后回收孤立封面/缩略图；⑩ 下一首预加载、mediaSession 快进快退/定位/进度、空格/←→ 快捷键；⑪ 删除未使用的 `--public-base`/`QN_PUBLIC_BASE`/`publicBase`。
- **查缺补漏（0.1.20）**：① 专辑页由只读前 300 张改为分页「加载更多」（每页 300，显示已加载/总数，切回时按已加载页数静默刷新）；② 非管理员隐藏左上「扫描曲库」小按钮与头像菜单里的「扫描曲库」（之前点会 403 报错）；③ 关闭「自动获取歌词、封面与头像」后，单曲按需补全与后台补全循环都不再发在线请求；④ 搜索命中艺术家时也会触发缺头像艺术家的后台补全；⑤ 在线补全完成提示与刷新条件把艺术家头像计入。
- **飞牛包名改为 com.qingning.music（0.1.19）**：`manifest.appname` = `com.qingning.music`，桌面入口 ID `com.qingning.music.Application`，产物 `com.qingning.music_<ver>_x86.fpk`；运行用户/组与 data-share 名保持 `qingningmusic`，重装后曲库数据沿用。旧包名不能覆盖升级，需先卸载旧包（保留数据）再装新包并重新授权音乐目录。
- **播放模式三态同步（0.1.17）**：右栏「正在播放」卡的播放模式按钮从两态（列表循环/单曲循环）改为与播放页一致的三态循环：列表循环 → 单曲循环 → 随机播放（图标随模式切换为循环/单曲循环/交叉箭头）；点首页「漫游播放」自动切到随机播放并同步到右栏与播放页按钮。登录页副文案改为「飞牛 NAS 专属个人音乐平台，你的私人曲库，打开就能听。」
- **合唱艺术家拆分（0.1.16）**：多歌手署名的歌不再生成「张学友/周慧敏」这种联合艺术家——拆成独立艺术家（默认拆 `/ ／ × ✕ & ＆ 、 ; ； , ，` 与 `feat./ft./featuring/with`，白名单保护 `AC/DC`、`Tyler, The Creator`、`Bob Marley & The Wailers` 等名字自带分隔符的乐队/艺人，`群星/Various Artists` 保留为群星、`未知歌手` 原样）；新增 `track_artists` 曲目↔艺术家多对多表，同一首合唱同时出现在每位参与者名下；歌曲列表/播放页/队列/专辑仍显示原始署名。老库启动时按 `PRAGMA user_version` 自动一次性重建关联。
- **登录页文案（0.1.15）**：主标题改为按浏览器本地时段自动换词——清晨（5–11 点）/ 午后（11–18 点）/ 晚上（18–23 点）/ 深夜（23–5 点），如「自己的曲库，深夜慢慢听。」；副文案重写为「把存在 NAS 里的歌收进一个曲库——无损原声、专辑封面、滚动歌词和你的收藏，打开浏览器就能接着听。」
- **小交互修整（0.1.14）**：右栏「正在播放」的圆形封面/进度环可点击（含键盘 Enter/空格）进入播放页，悬停轻微放大；修复播放队列抽屉里正在播放那首歌左侧跳动条不显示（`.q-item .bars` 缺 `display:flex` 导致内部的条不可见）。
- **菜单切换提速（0.1.13）**：① 前端给首页 / 全部歌曲 / 专辑 / 艺术家 / 收藏 / 最近播放加「视图快照缓存」——切回看过的菜单立即显示上次画面（不再出现「正在读取…」干等），随后后台静默拉新数据无感替换，失败时保留缓存画面；② 后端重写慢查询：`library/stats` 改为单次扫描 `tracks` 同时算曲目/时长/占用/专辑数/艺术家数；`/albums`、`/artists` 改为先在 `tracks` 上按 album_id / artist_id 聚合一次再连接，去掉逐个相关子查询与 EXISTS 探测（3594 首 / 2033 专辑 / 1261 艺术家实测显著提速）；③ 艺术家头像下载校验改用 `ImageReader::into_dimensions` 只读图片头，不再整图解码，避免后台补全上千头像时占满 NAS CPU。
- **艺术家头像自动获取（0.1.12）**：艺术家页/搜索里的歌手头像不再只有首字占位——后端从公开接口（QQ 音乐 `smartbox_new.fcg` 歌手 `pic`、网易云 `cloudsearch/pc?type=100` 的 `picUrl`）按歌手名精确匹配获取头像，下载后存进本地 covers 表并缓存（`artists.avatar_id`，`avatar_done` 记已尝试）；打开「艺术家」页或点「立即补全」时后台自动补全，页面几秒后自动刷新出头像；艺术家详情页显示圆形头像。
- **首页「全部歌曲」按播放次数（0.1.11）**：首页曲库列表默认视图由「最近添加」改为「全部歌曲」，按全库播放次数倒序排列（`/api/v1/tracks?sort=plays,desc`，同次数按入库时间倒序）；「全部歌曲」页同步改为按播放次数排序；「最近添加 / 无损音质 / 收藏 / 流派」等筛选保持原逻辑。
- **「我的专辑」改为最近听过（0.1.10）**：左侧「我的专辑」不再是最近入库的前 5 张（批量扫描同秒入库会退化成按名称取前 5），改为按当前账号播放历史去重专辑取最近听过的 5 张，切歌即更新；新账号还没听过歌时回退到最近入库的 5 张；点击「我的专辑」标题进入全部专辑页。
- **图标与队列交互（0.1.9）**：飞牛应用图标按官方规范改为圆角矩形风格（红色渐变圆角方底 + 居中白色音符，圆角/留白对齐系统图标，四角透明）；首页右栏「正在播放」卡的播放列表按钮改为在首页直接拉出队列抽屉（可点歌切换、点遮罩/Esc 关闭），不再强制跳转播放页。
- **设置页按角色精简（0.1.8）**：非管理员进入「设置」只显示「账号」（自己的头像、昵称、退出登录）与「关于」；播放偏好、曲库管理、歌词与封面补全、小爱音箱仅管理员可见，非管理员不请求这些接口。
- **播放页细节（0.1.7）**：唱臂枢轴外移到 91.5% / 11%（更靠唱片外侧），摆幅 0°→19° 从歌曲开始时的外圈一路缓慢摆到结束时的贴纸边缘（`setProgress` 按 `currentTime / duration` 线性映射），切歌 `resetTonearm()` 回到 0°；封面区与歌词区栅格间距 40px→64px（`--s-16`）；右栏「正在播放」卡片控件依次为 循环 → 收藏 → 静音 → **播放列表（`#npcQueue`，点开播放页并拉出队列抽屉）** → 流转小爱音箱；右栏唱片与播放页黑胶封面中心均无打孔。
- **多账号系统（2026-12-20）**：`users` 表新增 `display_name` / `avatar`（老库自动 `ALTER TABLE` 迁移）。
  - **权限层级：最高权限管理员（`users.is_owner`，最早创建的那个账号，即首次启动创建的 admin）> 后设置的管理员（`is_admin`）> 普通用户**。老库升级时自动把最早创建的账号标为 owner。
    - 只有管理员能新增账号：设置页「账号 → 账号管理」列出所有账号（最高权限管理员排第一，带「最高权限管理员 / 管理员 / 普通用户」标签；头像、昵称、@用户名、收藏数、播放次数、最近活跃），可新增账号（用户名 2–24 位、初始密码 ≥6 位、可选昵称）；**「设为管理员」勾选与角色切换只有最高权限管理员能看到**。
    - 最高权限管理员：不能被任何人更改/删除/注销（其他管理员重置其密码、改其角色、删除都 403/400），自己也**不能注销或降级自己**（400）；只能改自己的昵称头像。可管理所有其他账号（新增/设取消管理员/重置密码/删除）。
    - 后设置的管理员：**不能更改或删除其他管理员（含最高权限管理员）**，也不能新增管理员；只能新增普通账号、重置密码、删除普通用户。要调整后设置的管理员，只能由最高权限管理员操作。任何人都不能删除当前登录的自己。
    - 删除账号时一并清掉该账号的登录会话、收藏与播放记录。服务端 `/api/v1/users*` 全部要求 `AdminUser`（非管理员 403），前端对非管理员根本不渲染账号管理区。
  - 所有登录用户都可以在设置页「账号」里修改自己的**昵称**与**头像**（选图片 → 浏览器居中裁成 160×160 JPEG data URL → `POST /api/v1/me/profile`；可移除头像）。右上角用户胶囊与设置页显示自定义头像/昵称，未设置时用昵称首字渐变圆。
  - 隔离规则：曲库（曲目/专辑/艺术家/歌词封面）全员共享；**收藏、播放记录、首页「为你推荐」按账号分开**（`favorites` / `play_history` 原本就带 `user_id`；`pickRecSlides` 改为按当前账号的收藏 → 最近常听歌手 → 其余无损 → 其余挑选，退出登录时清空上一个账号的前端缓存状态）。新账号登录默认无收藏、无最近播放。
  - 回归测试：`python scripts/accounts_test.py`（53 项：创建校验、权限 403、资料校验、收藏/历史隔离、曲库共享、最高权限管理员/后设置管理员层级、重置密码吊销会话、删除/注销保护等）。
- **歌词与封面在线自动获取（2026-12-20）**：参考小爱点歌台（`ziyang89/xiaoai-jukebox`）的公开接口，无需登录/无 Key：
  - QQ 音乐：`c.y.qq.com/splcloud/fcgi-bin/smartbox_new.fcg`（搜索建议）→ `v8/fcg-bin/fcg_play_single_song.fcg`（专辑 mid / 时长）→ `lyric/fcgi-bin/fcg_query_lyric_new.fcg?songmid=..&nobase64=1`（LRC）；封面 `y.gtimg.cn/music/photo_new/T002R500x500M000<albummid>.jpg`。
  - 网易云音乐（回退）：`music.163.com/api/cloudsearch/pc`（含专辑封面 `al.picUrl`、时长 `dt`）→ `api/song/lyric?id=..`。
  - 匹配：按「歌手 + 歌名」搜索（多歌手退化到首位歌手 / 纯歌名），候选打分：歌名精确 52 / 包含 26 + 歌手命中 40（不命中 −20）+ 时长接近 15/6（差太多 −20）+ 专辑一致 8，翻唱/伴奏/钢琴版/铃声等版本噪声 −38；未知歌手阈值 46、已知歌手阈值 58，宁缺毋滥；QQ 命中 ≥86 分时不再查网易云。
  - 触发：① 扫描完成后自动后台补全（每次请求间隔 180ms 限速）；② 服务启动（未开 `scan_on_start`）时检查一遍；③ 播放时 `POST /api/v1/tracks/{id}/enrich` 按需补封面、`GET /api/v1/lyrics/{id}` 按需取歌词；④ 设置页「立即补全」。
  - 缓存：歌词写 `data_dir/lyrics/<trackId>.lrc`（歌曲 ID 跨搬家/重扫保持，不随路径变化）；封面走 `store_cover` 写入 `covers` 表并回填 `tracks.cover_id` / 空白的 `albums.cover_id`（复用 `?size=` 缩略图）；`online_meta` 表记录 `source/matched_id/cover_done/lyric_done`，已确认没有的不会反复请求，网络失败不写标记下次可重试；曲库里 `cover_id` 指向的文件丢失时按缺封面重新补。
  - 开关：`data_dir/settings.json` 的 `onlineMeta`（默认 `true`），接口 `POST /api/v1/library/enrich/config`；关闭后不再自动请求，本地 `.lrc` 与已有缓存照常可用。
- **歌曲信息整理（参考 ROOMusic，`server/src/tidy.rs`）**：扫描解析标签后统一整理再入库——空白/全角归一；旧编码修复（UTF-8、GBK、Big5、Shift-JIS 被当 Latin-1 读的乱码，含 CJK 且可无损回写才采纳）；格式噪声清理（`[FLAC 24bit 96kHz]`、`(320kbps)`、`- FLAC` 等，保留 Live/Remix/版 等版本说明）；曲名编号前缀（`01. ` / `01 - `）与常见括号噪声；曲名里的嘉宾 `(feat. A & B)` / `ft.` 拆出并补进艺人（`base feat. A / B`）；艺人署名括号外按 `; ； / feat. ft. with 、` 切分去重并用 ` / ` 连接，`Various Artists`/`V.A.`/`群星` 等合辑占位统一为「群星」；专辑剥离 `CD1 / Disc 2 / Disc 1 of 2 / [Disc II]` 碟号写入 `disc_no`；文件名五级推断（`01 歌名`、`1-03 歌名`、`0103 歌名`、`Track 07`、`歌名 01`，纯数字 1–2 位，排除 `24K Magic` 这类数字+字母）；无标签时从 `歌手 - 歌名` 拆标题/歌手；目录名推断专辑/歌手/年份（`歌手 - 专辑 (年份)`、`[年份] 专辑`、`[EAC][日期][编号][歌手][专辑]`、`WEB-DL` 等），泛用目录名（未命名、音乐、下载、含「测试/test/sample」等）不当作专辑。单元测试 7 项（`cargo test tidy`）。
- **运行中目录管理**：`GET/POST /api/v1/library/dirs`、`POST /api/v1/library/dirs/remove`（管理员）；生效目录 = `--music-dirs/QN_MUSIC_DIRS` 初始目录 + 添加的 `extra` − 移除的 `disabled`（去重、规范化），保存到 `data_dir/settings.json`（原子写），增删后自动取消旧扫描并重启扫描；移除目录下的曲目标记 missing，加回后扫描自动恢复。
- **扫描进度与取消**：`ScanStatus` 带 `stage`(walk/parse/write) + `totalFound`/`toParse`/`processed`/`current` 实时更新；`POST /api/v1/library/scan/cancel` 可中止（状态 `cancelled`）；扫描整体 `catch_unwind` 防卡死；ffprobe 兜底 15s 超时。设置页显示进度条 + 停止按钮。

## 飞牛 fnOS 应用包（.fpk）

- **品牌（2026-12-20 用户要求）**：Web 端可见品牌改为「青柠音乐 / QingNing Music」，侧栏与登录页 logo 换成青柠车机同款（红色圆形徽章 + 白色音符，矢量读自 `car-app/.../ic_launcher_foreground.xml`），favicon 同款；fpk 的 `display_name`、桌面入口 `title`、图标也用青柠音乐 logo；飞牛应用包名（`appname`）为 `com.qingning.music`（0.1.19 起）；运行用户与 data-share 名仍沿用 `qingningmusic` 以保留旧数据。
- 打包工程在 `fnos/qingningmusic/`，部署与排查详见 [`fnos/README.md`](fnos/README.md)；打包：`bash orange-music/scripts/build-fnos.sh` → `orange-music/dist/com.qingning.music_0.2.0_x86.fpk`（已同步到 NAS `软件/青柠音乐/`；appname `com.qingning.music`；桌面入口 `type: url` 新标签页打开）。
- 要点（含 0.1.0 真机修复：未授权音乐目录时 `QN_MUSIC_DIRS` 空值导致启动失败，已在脚本与服务端双端兜底；启动失败弹窗附带日志尾行）：`x86_64-unknown-linux-musl` 静态二进制（rust 1.89.0 + zig cc，无 glibc 依赖）；端口 58300；桌面入口 `type: url` + `protocol: http` + 端口 58300（官方文档语义：在浏览器标签页打开，不用 iframe；入口配置安装时固化，改后需卸载重装）；数据目录用 data-share `qingningmusic`；音乐目录通过「应用设置 → 可访问文件」授权后由 `cmd/main` 转给 `QN_MUSIC_DIRS`；默认账号 `admin / qingning1234`；启动日志 `/vol1/@appdata/com.qingning.music/info.log`。

## 小爱音箱流转（0.2.x）

- 参考小爱点歌台（`ziyang89/xiaoai-jukebox` v2.3.14，CC BY-SA 4.0）的 Mina UBus 协议实现，**直接内置在青柠服务端**（不依赖 Node / 点歌台进程）：登录、设备发现、推流、状态查询、暂停/继续/停止、音量全部由 `/api/v1/cast/*` 提供。
- 使用：管理员在「设置 → 小爱音箱」里用米家账号登录（手机号/邮箱 + 密码，可能遇到图形验证码或短信/邮箱二次验证）→ 自动选中在线的小爱音箱（可下拉切换）→ 在右栏或播放页点「流转到小爱音箱」→ 「把当前歌曲推送到小爱」。推送成功后本机暂停，由音箱来 `http://<NAS IP>:58300/api/v1/cast/audio/<随机令牌>` 拉流。若通过域名/反代访问网页，请在卡片里填写「音箱访问地址」（如 `http://192.168.5.6:58300`）。
- 格式：mp3 恒直通；flac 直通（Sound Pro / L17A 实测支持）；m4a 里是 AAC 直通、是 ALAC 则转 FLAC；APE/WAV 等无损转 FLAC；其余有损转 MP3 192k（需要服务端 ffmpeg）。转码结果缓存在 `data_dir/cast_cache/`。
- 0.2.x 待做：① 真机（L17A）联调与直通失败自动降级（当前按格式规则规划）；② 队列续播——小爱把当前曲目放完后自动推下一首（列表/单曲/随机）；③ 多房间/设备热切换体验打磨。之后再做 P4 客户端适配与 P5 迁移。

## 许可 / 隔离

- 本目录为独立项目（代号青柠音乐），尚未决定开源方式；如需复用 `xiaoai-jukebox`（CC BY-SA 4.0）代码需保留署名并以同协议共享。
- 严禁在本项目完成前修改青柠音乐的任何工程/发布物。
