# 青柠音乐 · Windows 桌面端

Rust 核心 + Tauri 2（WebView2）实现的 Windows 客户端。界面沿用 Web 端（`orange-music/web`）的设计系统：暖黑背景 + 珊瑚玫红强调色；版式为**无边框窗口 + 左侧全高导航 / 中间舞台 / 底部播放条（仅在主内容区下方）**，另有全屏黑胶播放页（唱片 + 唱臂 + 滚动歌词 + 队列 / 歌曲信息面板）。

## 技术栈

- **Rust 核心**：`reqwest`（HTTP，容忍自签 HTTPS）、`rodio` + `symphonia`（本地播放）、`serde`（模型）、`qrcode`（登录二维码 SVG）、`uuid`（deviceId）。
- **界面**：静态 HTML/CSS/JS（WebView2），所有数据与播放控制通过 Tauri 命令层调用 Rust。
- **打包**：Tauri CLI → MSI（当前配置为 MSI；无边框窗口 `decorations: false`，启动时开启 PerMonitorV2 DPI 感知）。

## 目录

```
clients/windows/
├── src-tauri/
│   ├── src/
│   │   ├── main.rs      # Tauri 命令注册与窗口配置
│   │   ├── core.rs      # 会话、曲库、收藏/歌单、播放队列、扫码登录、更新检查
│   │   ├── api.rs       # /api/v1 客户端（信封解析、TLS、下载）
│   │   ├── models.rs    # 服务端数据模型（camelCase）
│   │   ├── audio.rs     # 音频线程（rodio OutputStream 非 Send，单独线程持有）
│   │   ├── player.rs    # 播放器封装（加载、暂停、音量、seek）
│   │   ├── lyrics.rs    # LRC 解析与当前行定位
│   │   ├── session.rs   # 会话 / 缓存目录（%APPDATA%、%LOCALAPPDATA%）
│   │   ├── media.rs     # 系统媒体控制（SMTC）与全局媒体键
│   │   ├── taskbar.rs   # 任务栏缩略图按钮（ITaskbarList3 ThumbBar）
│   │   └── syswin.rs    # 窗口 / DPI / 单实例等系统集成
│   ├── tauri.conf.json
│   └── icons/
└── web/                 # 前端（index.html / style.css / app.js）
```

## 构建与运行

前置：Rust（stable，x86_64-pc-windows-gnu 或 msvc 均可）、Node.js（仅打包时需要 Tauri CLI）、WebView2 运行时（Windows 11 自带）。

```bash
# 调试运行
cd clients/windows
cargo build --manifest-path src-tauri/Cargo.toml
./target/debug/QingNingMusic.exe

# 前端改了 web/ 下的文件需要重新编译（资源在编译期嵌入二进制）
touch src-tauri/src/main.rs && cargo build --manifest-path src-tauri/Cargo.toml
```

使用 Tauri CLI 打包：

```bash
cd clients/windows
npx @tauri-apps/cli build --bundles msi
# 产物：target/release/QingNingMusic.exe
#      target/release/bundle/msi/QingNingMusic_<version>_x64_<locale>.msi
```

## 连接与登录

- 服务器地址支持 `192.168.5.6`、`127.0.0.1:58300`、`https://nas.example.com` 等写法（自动补 `http://` 与默认端口 58300）。
- 「发现」按钮通过 UDP 58309 广播发现局域网服务端。
- 登录方式：账号密码 / 手机扫码（手机端「我的 → 扫一扫」确认）。
- 会话保存在 `%APPDATA%/QingNingMusic/session.json`（不保存密码），音频缓存位于 `%LOCALAPPDATA%/QingNingMusic/cache/audio`。

## 已实现

- 首页（两行交错 bento 六卡：第一行 2:1:1 为你推荐（4 张封面扇形 + 前 3 首曲目预览）/ 漫游播放 / 全部歌曲；第二行 1:2:2 继续聆听 / 我的歌单 / 艺术家）
- 全部歌曲 / 专辑 / 艺术家 / 收藏 / 最近播放 / 歌单（新建、加歌、移出、删除）
- 搜索（歌曲 / 专辑 / 艺术家，前端本地过滤，输入 100ms 防抖即时出结果）
- 播放：直放常见编码（FLAC / MP3 / WAV / OGG / Vorbis），AAC / ALAC / APE 等经服务端转码，失败自动降级 MP3 320 → 128
- 底部播放条（主内容区下方，左侧栏占满窗口高度：左 封面/标题/歌手 + ♥收藏/流转小爱音箱 · 中 循环/上一首/播放暂停/下一首/音量 + 进度条与时间 · 右 音质徽标/歌词（「词」图标）/播放列表，三者同高）
- 流转到小爱音箱：底栏图标打开弹层（读取服务端绑定状态与设备列表、管理员可切换设备、推送当前曲目并暂停本机、停止流转、显示占用状态）；播放页收藏旁为一键开关（不弹选择，沿用已选音箱直接开/关）
- 流转模式（与 Web 端一致）：本机暂停不出声，播放器曲目 / 进度 / 歌词 / 播放状态 / 音量全部跟随小爱音箱（`/api/v1/cast/live` 约每秒轮询）；播放暂停、上一首/下一首（>3s 重放当前曲）、音量与静音、点歌/播放全部/漫游/队列点选全部发给音箱，自然播完自动续播；再点流转按钮或「停止流转并切回本机」后本机从音箱当前进度继续播放；重启应用会自动接管仍在进行的流转
- 大曲库优化：表格每页 200 行、网格每页 120 项，底部「显示更多」追加；封面按 URI 缓存并用属性选择器增量替换（3594 首曲库下切换页面从数秒降到 <100ms）
- 设置 / 退出登录入口统一在右上角用户菜单（左下角只保留曲库收录状态）；首页不再有分类筛选胶囊
- 无边框窗口：自绘最小化 / 最大化 / 关闭按钮，顶栏空白处、左栏 logo 与播放页顶栏可拖动，双击最大化 / 还原
- 播放模式：列表循环 / 单曲循环 / 随机播放三态切换（底栏与播放页同步；本地与流转模式均生效）
- 曲库多选与队列拖拽：歌曲行悬停/选中显示勾选圈，表头可全选当前列表；底部浮出「已选 N 首」操作条（播放所选 / 批量添加到歌单 / 取消选择）；播放队列抽屉支持拖动重排（`queue_reorder`），当前播放曲目保持不变
- 单实例与开机自启：重复启动会唤起已有窗口；设置 → 启动与桌面可开关「开机自动启动」（写入 `HKCU\Software\Microsoft\Windows\CurrentVersion\Run`，带 `--autostart` 启动后直接隐藏到托盘）
- 全局媒体键：播放/暂停、上一首、下一首、停止（`RegisterHotKey`，流转模式下同样生效）；同时通过 SMTC 在系统媒体面板/音量弹窗显示当前歌曲、歌手、专辑、时间轴与播放状态
- 自动更新：设置 → 检查更新（服务端优先，GitHub Release `versions.json` 兜底）；发现新版本后「下载并安装」→ 流式下载（进度条）→ SHA-256 校验 → 静默/被动模式启动 MSI（安装后自动启动新版本，当前进程退出）
- 安装包：产品名/开始菜单/桌面快捷方式/安装目录为中文「青柠音乐」，可执行文件与附件名保持 `QingNingMusic`；安装界面为中文（WiX zh-CN 本地化），固定 UpgradeCode 支持覆盖升级
- 托盘与关闭行为：点右上角关闭或 Alt+F4 隐藏到右下角托盘继续播放；托盘右键菜单：显示主界面 / 播放暂停 / 上一首 / 下一首 / 退出青柠音乐；托盘左键单击恢复窗口
- 任务栏：最小化到任务栏后悬停缩略图显示当前歌曲封面（未播放时显示 256px 高清应用 logo，DWM iconic thumbnail），下方带 上一首 / 播放暂停 / 下一首 按钮（`ITaskbarList3` ThumbBar，播放/暂停图标随状态切换）
- 精简模式：最小化左侧的按钮进入迷你播放条（320×64、无系统白边、置顶右下角，封面/歌名/歌手 + 上一首/播放暂停/下一首/还原），双击迷你条或点还原退出
- 全屏播放页：黑胶 + 唱臂 + 滚动歌词（歌词统一由服务端提供：本地 `.lrc` → 服务端缓存 → 服务端在线补全，不再直连 lrclib 等公共歌词库）+ 进度拖动 + 队列 / 歌曲信息面板；播放缺封面曲目时调用 `enrich_track`（`POST /api/v1/tracks/{id}/enrich`）请服务端在线补全并刷新封面；左上角圆形箭头收起；胶囊行含收藏 / 一键流转小爱音箱 / 歌曲信息。0.1.2 修复：播放页浮层因背景层溢出（`inset:-64px` + `scale(1.12)`，纵向 126px / 横向 153px）曾变为可滚动容器，被浏览器自动滚动后整页上移（顶栏与收起按钮被顶出窗口、底部空出一截）；`.player` 改用 `overflow:clip` 彻底禁止滚动，关闭播放页时同步复位滚动位置
- 桌面歌词（底栏「词」按钮或托盘「桌面歌词」开关）：独立透明置顶浮窗（可拖动、不占任务栏），平常只显示圆角歌词条（默认深色底 + 红音符 + 白字，可切换 4 套配色；单行放不下时自动改为两行居中，字号 20–24px，两行仍超出才省略），鼠标移入显示控制条：切换配色、上一首、播放暂停、下一首、快退/快进 5 秒、锁定（鼠标穿透）、设置（字号 小/中/大 + 经典黄/薄荷绿/樱花粉/暗夜黑 四套配色，色块带对应文字色预览，默认暗夜黑，自动记忆）、关闭；流转模式下同样可用
- 设置：账号信息、修改密码、断开连接、检查更新（`/api/v1/client/version?platform=windows`）

## 已知限制

- 高 DPI：进程启动时声明 PerMonitorV2，窗口 1360×900 逻辑像素在 150% 缩放下为 2062×1363 物理像素；如需改初始尺寸改 `tauri.conf.json` 的 `width` / `height`。
- 以 Administrator 账户运行时 Chromium 沙箱无法启动，窗口配置里固定使用 `--no-sandbox`（详见 `tauri.conf.json`）。
- 曲库扫描、管理员账号管理暂未迁入 Windows 端（小爱音箱流转、歌单、扫码登录、自动更新均已支持）。
- 进度拖动：统一「重开缓存文件 + 解码快进」（不使用 rodio `Sink::try_seek`，避免源已停止时永久阻塞音频线程），长距离跳转会有约 0.5–1s（release）的定位延迟，失败时提示「无法定位到该位置」。
- 播放相关 Tauri 命令均为 `async`（在阻塞线程池执行），不会因等待音频线程而卡住窗口主线程。
