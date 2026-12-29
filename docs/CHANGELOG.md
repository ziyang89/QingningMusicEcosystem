# 青柠音乐 · 变更记录（API / 版本）

> 记录服务端接口与各端版本的对外可见变化，供客户端适配与升级参考。最新在最前。
> 发布清单与回滚步骤见 [`RELEASE_CHECKLIST.md`](RELEASE_CHECKLIST.md)，完整契约见 [`API.md`](API.md)。

## 服务端（`server/` / 内置 Web 端）

### 1.0.14（2026-12-30 发布 · 回退版，整体代码回退至 v2026.12.29-3）

- **应用户要求整体回退**：`server/`、`web/`、`clients/`、`fnos/` 全部代码恢复为 Release `v2026.12.29-3`（提交 `1ef9c78`）状态，**撤销 1.0.10–1.0.13 全部功能与行为改动**（含 1.0.11 服务端托管流转队列 `/cast/queue` 与后台监督循环、1.0.12 队列权限/清理与手机断线防双播/取消等待停止改动、1.0.13 按设备自适应推流 `playApiMap` 与前端宽限期）。解决手机端在 2.0.9/2.1.0 流转逻辑下出现的异常。
- **版本号仅向上递增（代码不前进，号向前）**，以便飞牛应用中心、Windows 应用内更新与 Android 应用内更新都能正常覆盖升级（不会因版本号变小拒绝安装）：
  - 服务端 **1.0.14**（代码即 1.0.9）
  - Windows **1.0.9**（代码即 1.0.5，`versionCode` 10009）
  - Android 手机 **2.1.1（versionCode 29）**、平板 **2.1.1（versionCode 25）**（代码即 2.0.8 的 vc26/vc22）
  - TV **2.0.5（48）**、TV 兼容版 **2.0.6（46）**、车机 **2.0.5（53）** 代码与 v2026.12.29-3 本就一致，沿用原安装包。
- **回退后行为恢复为 v2026.12.29-3**：服务端无 `/cast/queue` 托管队列接口，流转自动切歌完全由发起流转的客户端负责（手机流转需依赖手机端唤醒锁/「息屏流转保护」与前台存活）；Windows / Web / 手机 / 平板均按 1.0.9 时代逻辑工作。`data_dir/cast-queue.json` 若存在会被忽略，不再产生后台自动切歌。

### 1.0.13（2026-12-30 发布）

- **修复小爱音箱流转「暂停→恢复→桌面误显暂停→再点音箱停止」必现故障（不限音箱型号）**
  - 根因：部分机型（实测 L17A / Xiaomi Sound Pro）以 `player_play_music(audio_type="")` 或 `player_play_url` 推流时进入云端匿名循环态，`player_get_play_status` 原始报文缺少 `play_song_detail`、位置恒为 0；暂停因无法判定位置不动而走兜底 `pause+stop` 停流（约 6.6s），恢复按 `?from=` 重推片段并用估算偏移合成位置回写 `lastCast` 导致进度永久锁死 → Windows 前端 4s 冻结判为暂停（音箱实际仍在响）→ 再点按钮发出第二次 `play` 指令致音箱停止。
  - **自适应推流方式（按设备学习）**：`xiaomi.rs` 新增 `play_api_map`（持久化于 `xiaomi.json` 的 `playApiMap`，按 `device_id` 记录），Music API 型号候选顺序为 `music`（`audio_type=""`）→ `music_type`（`audio_type="MUSIC"`）→ `url`（`player_play_url`），非 Music API 型号仅用 `url`。未学习时下发后等待 1.1s 校验 `play_song_detail` 有效且 `status=1`，健康即记忆并保存配置，不健康自动换下一方式重推；已学习或 `url` 走快路径零额外等待；所有候选均未获健康确认但至少有 1 次下发成功时保底返回成功。
  - **合成位置防回写**：新增 `should_sync_last_cast_progress`（要求 `fetched && raw_pos_ms > 0 && is_ours && position_ms > 0`），`live_status` 与 `queue_supervisor_tick` 统一不再把 `offset_ms` 合成位置当真值回写；`soft_paused` 仅在确实回报位置且不变时维持；`status_remote` 兼容数字与字符串位置/时长。
- **内置 Web 端与 Windows 前端同构防护**：新增幂等 `castSetPlaying(target)`（`castOpPending > 0` 忽略连点、已是目标态不重发指令），`castTogglePlay` 直接委托；恢复后 4.5s `resumeGraceUntil` 宽限期忽略云端滞后 `status=2` / 未起播 `status=0` 与 `frozen` 误判；`stt.playing && !stt.isOurs` 连续 3 次才判定被占用并切回本机。
- **Windows 桌面端 1.0.8**：SMTC 媒体键 `Play` / `Pause` 分开派发 `play` / `pause`（不再都当 toggle），前端媒体键事件在流转模式下走幂等 `castSetPlaying(true/false)`；并合入断线/停止 fail-closed 防双播保护（连续 4 次 live 查询失败不切本机保持静音、取消流转须 `cast_stop` 成功才退出、音箱被占改为 `cancelCastToLocal` 等确认）。
- 版本：服务端 **1.0.13**、Windows **1.0.8**（Web 随服务端；Android 手机 2.1.0 / 平板 2.1.0 / TV 2.0.5 / TV 兼容版 2.0.6 / 车机 2.0.5 沿用）。


### 1.0.12（2026-12-29 发布）

- 修复普通手动点播残留旧托管队列继续自动切歌；队列更新增加 `revision`，防止旧 supervisor 任务覆盖新队列；普通 `/cast/play` 与旧队列清理在 `CAST_OP` 内原子串行。
- 流转权限查询改为 fail-closed；队列持久化失败显式返回并避免 API 虚报成功，内存更新失败回滚。
- Android 手机/平板网络无法确认音箱状态时保持本机静音，避免音箱与本机双重播放；取消流转等待服务端停止成功后才接回本机；唤醒锁只在状态变化时 acquire/release；状态刷新丢弃过期响应；旧服务端回退时提示循环模式由本机控制。
- 版本：服务端 **1.0.12**、Android 手机 **2.1.0（28）**、平板 **2.1.0（24）**、Windows **1.0.7**（Web 随服务端；TV / TV 兼容版 / 车机沿用）。


### 1.0.11（2026-12-29 发布）

- **服务端托管流转队列（方案 A：息屏 / 杀后台 / 关网页也能自动连播）**
  - 新增接口 `POST /api/v1/cast/queue`（`trackIds` / `index` / `currentTrackId` / `mode("list"|"one"|"shuffle")` / `playNow` 默认 `true`，上限 10000 首）：`playNow=true` 立即推 `trackIds[index]` 并开始服务端自动连播；`playNow=false` 只同步队列 / 下标 / 循环模式（按 `currentTrackId` 对齐下标）不推流。另有 `GET /api/v1/cast/queue`、`DELETE /api/v1/cast/queue`（只停服务端自动切歌，不清音箱当前曲）。
  - 队列结构 `{ trackIds, index, mode, userId, userName, active, updatedAt }`，原子持久化到 `data_dir/cast-queue.json`（0600）；服务端重启后若 `active=true` 会自动恢复监督。`/cast/live`、`/cast/status` 新增 `queue` 字段。
  - 后台监督循环 `spawn_cast_queue_supervisor`：无活跃队列每 2s 仅查本地内存（不访问小米云）；有活跃队列每 1.2s 一轮串行持 `CAST_OP` 探测音箱并用可冻结歌曲时钟判定曲尾后推下一首（同时刷新占用者心跳 `last_seen_ms`）。`Ended` 按 token 20s 去重且动作间隔 ≥3s；普通推流失败退避 15s；**音箱被其它音频占用只置 `queue.active=false` 落盘停自动连播，绝不抢音箱**；`last_cast` 为空且音箱空闲 ≥30s 时重推当前曲恢复会话。`POST /cast/stop` 与释放占用会一并清空托管队列。
  - **非流转（本机播放）的队列 / 切歌 / 循环模式仍完全由客户端本地管理**；服务端托管队列只在流转期间存在。
  - **四端接入**：Web（随服务端）、Windows **1.0.6**、Android 手机 **2.0.9（27）** / 平板 **2.0.9（23）** 手动点歌 / 切歌上传完整队列；检测到 `queue.active=true` 时关闭本地自动切歌（托管态 `castDoEnded` 只更新 UI 不推流）、跟随服务端 `lastCast.token` 变化自动对齐曲目与进度；`playNow=false` 同步循环模式。Android 托管生效即释放手机端 `PARTIAL_WAKE_LOCK` + Wi-Fi 锁（「息屏流转保护」提示托管模式无需开启），且冷启动 / 回前台发现服务端有本账号正在进行的活跃托管队列会自动接回显示与控制（不重复推流，手动取消后 10s 内不自动接回）。
  - **兼容旧服务端与误回退收紧**：客户端调 `/cast/queue` 遇 404（旧版服务端）时，仅 `playNow=true` 回退 `/cast/play` 并退回本地自动切歌 + 本机唤醒锁旧模式；`playNow=false` 只返回 `{ ok:true, queue:null }` 不重推当前曲。
- 版本：服务端 **1.0.11**、Android 手机 **2.0.9（27）**、平板 **2.0.9（23）**、Windows **1.0.6**（Web 随服务端；TV 2.0.5 / TV 兼容版 2.0.6 / 车机 2.0.5 沿用）。
- **修复近尾位置卡顿在 4s 冻结阈值生效前的墙上时钟误切**：位置在接近曲尾处卡住（如 5042ms 曲卡在 4600ms）时，墙上时钟最多领先实测位置 1.5s（`pos_base <= cur_pos + 1500`），避免冻结判定 4s 宽限内提前越过 `dur+1500ms` 误判播完。服务端与 Web / Windows / Android 五处同构逻辑同步修正，新增回归单测。

### 1.0.10（2026-12-29 单独打包内部验证，未发 Release，内容已并入 1.0.11）

- **飞牛「可访问文件」修改后无需手动重启即可生效**：`fnos/qingningmusic/cmd/config_callback` 原为空白脚本，用户在应用中心改完授权保存后，运行中的后端进程仍持有启动时的旧 `TRIM_DATA_ACCESSIBLE_PATHS` 快照，导致添加已授权目录提示「不在已授权的存储目录内」。现改为：若应用原本处于运行状态，自动调用 `cmd/main` 停止并以最新环境变量重新启动（原本停止的保持停止），并写入 `${TRIM_PKGVAR}/info.log`；`fspolicy` 授权拒绝提示补充「刚修改过授权可重启一次应用使其生效」兜底说明。
- **修复引导「小米账号已登录」卡片音箱图标样式异常**：原 `i-speaker` 图形（顶部横杠 + 底部小圆）在 18px 下形似小锁，且 `.setup-cast__ok span` 覆盖了图标容器的 `display:grid` 与主题色导致图标缩小偏移到左上角；现将 `i-speaker` 改为上下双喇叭圆造型（Web 流转按钮、设置页同步更新；Web 与 Windows 的 `index.html` 同步），选择器收窄为 `.setup-cast__ok > div > span`，图标调为 20px 居中。

### 1.0.9（2026-12-29 发布）

- **流转播完判定重做：可冻结歌曲时钟（修复「播到一半就切歌」）**
  - 客户端（Web / Windows / Android 手机·平板）不再用「推流时刻 + 总时长 + 6 秒」的墙钟判定：改用服务端 `serverNow` 推进的歌曲时钟，只有确认音箱在播我们推的流时时钟才走；暂停 / 小爱语音打断 / 按键暂停 / 位置连续 4 秒不动（冻结）/ 尚未起播（含缓冲 20 秒）时时钟冻结，恢复后从停下的位置续走。
  - 播完只在两个尾部场景成立：时钟走到曲尾（`posBase >= dur + 1.5s`），或状态转为停止时已在尾部 1.5 秒内；中途停止只停在流转暂停态，**不再提前切歌**。
  - 总时长优先用音箱回报的 `status.durationMs` 校准（修复曲库时长偏短提前判播完）；位置只用于校准与冻结检测，不作播完依据。
  - `/api/v1/cast/live` 新增 `serverNow`，`lastCast` 新增 `fetchedAt`（音箱首次取流时刻；并按 token 记在媒体表，推流指令在途时来取也不会漏记）；`isOurs` 按机型区分 —— URL 推流型号不再按 `audio_id` 误判「播了别的」，仅 Music API 型号按 `audio_id` 判。
  - **进度与服务端同步（四端一致）**：`live` 在新流已开始播放后把音箱实测进度回写 `lastCast`（`pausedMs` 跟随实际位置、播放中同步 `startedAt = serverNow - 位置`；暂停 / 停流保留最后位置），App 里点播放按真实位置续播不跳回旧位置；`fetchedAt==0`（音箱还没来取新流）时 15 秒宽限期内 `live` 回报「未起播」占位，不把上一首的播放状态 / 位置当成新曲进度（避免旧曲尾位置导致提前切歌），超时仍未取流则通知客户端回退本机；客户端以音箱实测位置为权威进度：位置一变即重新锚定时钟（不夹到时长，越过 `dur+1.5s` 即判播完），位置冻结判定改为按时间 4 秒（不受轮询间隔 / 位置回报粒度影响）。
  - Web 端后台标签页存活：流转期间播放一段几乎听不见的循环音频，避免隐藏 5 分钟后定时器被浏览器深度节流导致播完很久才切歌；切回前台立即补一次探测。Windows 客户端沿用禁用后台定时器节流的 WebView2 参数。
- **Android 手机 · 平板 2.0.8 息屏流转不切歌修复**：流转期间同时持有 `PARTIAL_WAKE_LOCK` + `Wi-Fi WIFI_MODE_FULL_HIGH_PERF` 锁（整个流转期间，含暂停态）；首次进入流转若系统未允许「后台运行 / 忽略电池优化」会拉起系统省电策略授权页（每 12 小时最多提示一次）；「我的 → 播放与缓存」/ 平板设置页新增「息屏流转保护」状态与「去设置」入口（从系统页返回立即刷新状态）。
- 版本：服务端 **1.0.9**、Android 手机 **2.0.8（26）**、平板 **2.0.8（22）**、Windows **1.0.5**（Web 随服务端）。

### 1.0.8（2026-12-29 发布）

- **安全修复（飞牛应用上架审核）：音乐目录与文件读取统一限制在平台授权存储目录内**
  - 新增 `fspolicy` 模块：所有接受用户路径的接口先 `canonicalize`（解析 `..` 与符号链接）再按完整目录边界校验；`POST /api/v1/library/dirs` 添加 `/etc`、`/tmp`、`/proc`、`/var/log` 等系统目录、未授权目录、根目录、`../` 穿越与符号链接逃逸一律返回 400 拒绝。
  - 飞牛环境（检测到 `TRIM_*` 环境变量）：只允许 `TRIM_DATA_ACCESSIBLE_PATHS`（应用中心「青柠音乐 → 应用设置 → 可访问文件」授权）里的存储目录（`/vol…`）及其子目录；未授权任何目录时拒绝添加并提示去授权。非飞牛部署（Docker / 手动 / 开发）同样拒绝系统目录与根目录。
  - 启动与重新加载目录时用同一策略过滤：`settings.json` 中被手改或历史遗留的非法目录会被忽略并记日志。
  - 文件读取同样校验：`GET /api/v1/stream/{id}`、`/api/v1/transcode/{id}`、流转推流 `/api/v1/cast/audio/{token}`、本地 `.lrc` 歌词读取都确认实际文件位于当前音乐目录（或服务端 `cast_cache`）内；目录封面与 `.lrc` 不再跟随符号链接。
  - Web 设置页「音乐目录」补充授权提示（飞牛需先在应用设置「可访问文件」授权文件夹）；新增 `fspolicy` 单元测试 4 项。

### 1.0.7（2026-12-28 发布）

- **修复无效本地 `.lrc` 导致在线歌词取不到**：此前只要歌曲同目录有同名 `.lrc`（即使是没有时间轴、空白的说明文字），`GET /api/v1/lyrics/{id}` 会直接把它当本地歌词返回，在线匹配也不再尝试 —— 例如《最长的电影》同目录的 `.lrc` 是伴奏说明文字，各端解析不到歌词行。
- 现在本地歌词必须是带 `[mm:ss]` 时间轴且长度有效的同步歌词才算数（`online::local_lyric_ok`）；无效 `.lrc` 视为没有本地歌词，继续走缓存 / 在线匹配（QQ、网易云）。
- 本地 `.lrc` 无效时忽略旧的 `lyric_done` 标记再在线试一次；在线也取不到时在 `online_meta.source` 记 `local-bad`，之后不再重复请求。
- 自动补全（`run_enrich`）与单曲补全（`enrich_track`）使用同一判定；新增 2 项单元测试。
- **账号级「流转到小爱音箱」开关**：`users` 表新增 `cast_enabled`（迁移 v6；老账号默认允许，最高权限管理员始终允许且不可修改）；`GET /api/v1/users`、`GET /api/v1/me`、登录与 `user_public_at` 均返回 `castEnabled`；新增 `POST /api/v1/users/{id}/cast`（body `{ enabled }` → `{ user, castStopped }`；管理员，最高权限管理员不可修改、不能改自己、后设置的管理员仅最高权限管理员可改）；关闭时若该账号正在占用音箱，自动停止推流并释放占用（`castStopped: true`）；未开启账号调用 `cast/play / pause / resume / stop / volume / live` 返回 403（`当前账号未开启小爱流转，请联系管理员`），`/cast/status` 新增 `castAllowed` 供各端隐藏流转入口。
- **Web 端**：设置 → 账号管理每个账号行新增「流转到小爱」开关（调用 `POST /api/v1/users/{id}/cast`，关闭并停止播放时提示）；`castAllowed=false` 时隐藏播放条与播放页的流转入口，正在流转时自动退出并切回本机。

### 1.0.6（2026-12-27）

- **在线补全串行化**：同一曲目的封面 / 歌词在线补全加异步锁（`online.rs` `enrich_track`），多端同时为同一首歌请求补全时只请求一次 QQ / 网易云，后到请求等待完成后直接返回最新状态。

### 1.0.5（2026-12-27）

- **修复 Web 端歌单详情无法打开**：曲目行模板误用了未定义变量 `i`（应为 `idx`），打开任意非空歌单都会抛错并停留在歌单列表；现已修正。
- **歌单排序按钮可见性**：桌面端曲目行「↑ / ↓」按钮此前受通用行操作隐藏样式影响不可见；现在与「移出歌单」一致默认半透明显示、悬停高亮，首尾禁用态置灰。
- 其余接口与 1.0.4 一致，无破坏性变更。

### 1.0.4（2026-12-27）

- **更新渠道规范化**：`/api/v1/client/version` 统一规范平台 / 渠道名（`phone / pad / car / tv / windows` 与 `release / legacy`），兼容旧参数 `hd`、`tvlegacy` 与旧 `clients.json` 键（`hd`、`tvLegacy`、`tvlegacy`），响应回显规范化后的 `platform` / `channel`；`tools/make_versions_json.py` 生成的 `versions.json` 为各 Android 通道补充 APK `sha256`（原已有 `size`）。
- **Web 端**：歌单详情新增「改名」与曲目 ↑↓ 排序（`PUT /api/v1/playlists/{id}`、`PUT /api/v1/playlists/{id}/tracks/order`）；流转模式下媒体键 play / pause 改为明确语义并同步 `mediaSession.playbackState`；输入弹窗支持明文与预填（新建歌单不再显示成密码框）；Service Worker 只清理自有 `qn-shell-` 前缀缓存。
- **服务端扫描 / 大曲库**：扫描遇到目录 / 文件读取错误时标记不完整并跳过缺失对账（避免误判删除）；`/api/v1/artists/{id}/tracks` 按页合并超过 5000 首的艺术家合集。
- 工作流：`ci.yml` 不再由 tag 触发，飞牛 fpk 打包拆到 `fnos.yml`（`server-v*` tag / 手动）；`docker.yml` 仅由 `main` 改动或手动触发，避免 release tag 重复构建。

### 1.0.3（2026-12-26）

- **Web 端 PWA**：新增 `GET /manifest.webmanifest`（`application/manifest+json`；`name/short_name` 青柠音乐、`display: standalone`、`theme_color/background_color` `#0A090B`、图标 192/512 any + 512 maskable）、`GET /sw.js`（Service Worker：应用外壳 network-first 缓存，`/api/*` 与带 `Range` 的媒体请求不走缓存，离线回退外壳）、`GET /icons/{name}`（`icon-192.png` / `icon-512.png` / `icon-maskable-512.png` / `apple-touch-icon.png`，`image/png`，`Cache-Control: public, max-age=86400`）；`index.html` 增加 manifest / theme-color / apple-mobile-web-app-* / apple-touch-icon，`app.js` 注册 Service Worker。
- 浏览器可「安装应用 / 添加到主屏幕」以独立窗口全屏运行（纯血鸿蒙、iOS、安卓浏览器通用；需 HTTPS 或 localhost 安全上下文才能安装与离线打开外壳；Media Session 此前已支持）。静态资源全部编译期嵌入二进制，不新增外部依赖。
- 其余接口与 1.0.2 一致，无破坏性变更。

### 1.0.2（2026-12-26）

- **首次安装引导**：首次启动（`users` 为空）且未显式提供 `--admin-password` / `QN_ADMIN_PASSWORD` 时不再自动创建管理员、不再有默认密码；Web 端首次打开进入两步引导：
  1. 设置管理员用户名与密码（`POST /api/v1/setup/account`，创建后直接登录）；
  2. 绑定小爱音箱（可选，复用 `/api/v1/cast/*`；可点「跳过，稍后设置」，`POST /api/v1/setup/complete`）。
- 新增公开接口 `GET /api/v1/setup/status`（`{ needsAccount, needsCast, defaultUsername }`）与 `POST /api/v1/setup/complete`；引导状态持久化在 `data_dir/setup.json`（`pendingCast` / `completedAt`）。
- 显式提供 `--admin-password`（脚本 / 测试 / CLI）时仍直接建号并视为已完成引导；已有账号的老安装不受影响。
- 飞牛 fnOS 启动脚本不再导出默认密码 `qingning1234`；安装向导新增「安装完成后怎么开始用」提示（打开网页按引导设置账号 → 可选绑定小爱音箱）。
- **Docker 部署**：新增 `Dockerfile`（多阶段：rust 1.89 编译 → debian-slim 运行，内置 ffmpeg）、`docker-compose.yml`、`.dockerignore` 与 `Docker` 工作流（`.github/workflows/docker.yml`），镜像 `ghcr.io/ziyang89/qingning-music`（`latest` 与服务端版本号 tag，linux/amd64 + linux/arm64），数据卷 `/data`、健康检查 `/api/v1/ping`；与 fpk 1.0.2 同一份服务端源码，接口无变化。
- 其余接口与 1.0.1 一致，无破坏性变更。

### 1.0.1（2026-12-26 发布）

- `GET /api/v1/client/downloads` 响应新增 `backupUrl`（备用下载，默认百度网盘分享链接，环境变量 `QN_BACKUP_URL` 可覆盖，空串则不显示）与 `siteUrl`（项目介绍页 `https://ziyang89.github.io/QingningMusicEcosystem/`）。
- Web 端「设置 → 客户端下载」卡片底部新增「备用下载 · 百度网盘」链接；「设置 → 关于」新增「项目介绍」链接。
- 飞牛 fnOS 应用 1.0.1：新增卸载向导（可选「保留数据（推荐）」/「删除全部数据」），`cmd/uninstall_init` 停服务、`cmd/uninstall_callback` 按选择清理应用自有目录（数据共享目录 `qingningmusic`、`TRIM_PKGVAR`、`TRIM_PKGTMP`、`TRIM_PKGETC`，不动授权音乐目录）。
- 与 1.0.0 完全兼容，无破坏性变更。

### 1.0.0（2026-12-25 发布）

- `GET /api/v1/client/version`：
  - **新增兜底**：`data_dir/clients.json` 缺失 / 损坏 / 无对应平台条目时，自动从 GitHub Release `versions.json` 推导条目（`tv→tv`、`pad|hd→hd`、`car→car`、`phone→phone`、`windows→windows`、`tv`+`channel=legacy` 或 `platform=tvlegacy`→`tvLegacy`），多源并发竞速 GitHub 直连与 gh-proxy 镜像，成功缓存 10 分钟 / 失败 30 秒；`clients.json` 始终优先（可覆盖版本 / 地址 / 说明 / 强制更新 / 灰度渠道）。
  - 响应新增字段：`asset`（附件文件名）、`sha256`（小写，来自 `versions.json` 或 `clients.json`）、`source`（`clients.json` / `github` / 空串）；原字段不变（向后兼容）。
  - 新增环境变量：`QN_VERSIONS_FALLBACK=off|0|false|no` 关闭兜底；`QN_VERSIONS_URLS` 覆盖 `versions.json` 源地址（逗号分隔）。
  - 因此常规发版不再需要手工维护每台服务端数据目录的 `clients.json`；Windows 端「服务端优先」更新检查在旧服务端上也能拿到版本与 SHA-256。
- 新增公开接口 `GET /api/v1/client/downloads`：Web 端「设置 → 客户端下载」卡片数据源 —— 固定返回 6 个客户端（Windows / 手机 / 平板 / TV / TV 兼容版 / 车机）的名称、类型、版本、大小、下载直链、sha256 与 `server`（飞牛 NAS 服务端 fpk）信息，解析逻辑与 `client/version` 一致（`clients.json` 优先 → GitHub `versions.json` 兜底）。
- `client/version` 响应新增 `size`（附件字节数，未知为 0）；`versions.json` 由 `tools/make_versions_json.py` 生成时新增各通道 `size` 与 `server` 条目（`versionName` / `asset` / `size`）。
- Web 端「设置」页新增「客户端下载」卡片（位于「关于」之前）：6 个客户端磁贴（Windows / 手机 / 平板 / TV / TV 兼容版 / 车机）+ 飞牛 NAS 服务端 fpk + 「全部版本与更新说明」，数据来自 `/api/v1/client/downloads`。
- 其余接口与 0.3.13 一致（无破坏性变更）。

### 0.3.13

- 扫码登录边界加固：确认交付宽限 30 秒、10 秒内幂等重试、未交付会话撤销、`scan` 防抢占、`deny` 归属校验、`DELETE` 撤销、会话上限淘汰最旧。
- **移除** `PUT/GET /api/v1/progress*` 与 `play_progress` 表（跨端播放进度同步下线；收藏 / 历史 / 歌单 / 推荐不受影响）。

### 0.3.12

- 新增统一扫码登录：`POST /api/v1/auth/qr`（出码）→ `GET /api/v1/auth/qr/{code}`（轮询 `pending→scanned→approved`）→ 手机端 `POST /api/v1/auth/qr/{code}/scan|approve|deny`；`approve` 写入独立会话（与手机会话互不影响）。
- Web 登录页改为「密码登录 / 手机扫码」双 tab；移除设置页「连接手机」卡片。

### 0.3.11（已废弃）

- 网页端「连接手机」地址二维码（`qingning://connect`）与手机「扫码连接」——已被 0.3.12 的扫码登录取代。

### 0.3.10

- 新增歌单 API：`GET/POST /api/v1/playlists`、`GET/PUT/DELETE /api/v1/playlists/{id}`、`POST/DELETE /api/v1/playlists/{id}/tracks`、`PUT /api/v1/playlists/{id}/tracks/order`（按账号隔离，名称 1–60、简介 ≤200、每账号 ≤200 个）。
- 新增推荐接口 `GET /api/v1/recommend`（基于收藏 / 播放 / 时间的 affinity 打分）。
- 新增媒体短效令牌 `POST /api/v1/media/token`（`m1.<userId>.<exp>.<sig>`，默认 6 小时，可直接作 `?token=` 或 Bearer 访问 `stream / transcode / cover / lyrics`）。
- 新增自助改密 `POST /api/v1/me/password`（成功后其他会话全部失效，当前会话保留）。
- 新增登录按 IP 限流（20 次 / 5 分钟）与搜索限流（120 次 / 分钟）。
- （0.3.13 已移除）播放进度 `PUT/GET /api/v1/progress*`。

### 0.3.7 – 0.3.9

- 外网访问开关：默认只监听局域网（`127.0.0.1` + 局域网地址），设置页开启后才监听通配地址；安装向导新增 IPv6 风险提示与 5 条访问控制措施。
- Web 确认弹窗 / 重置密码改为网页内柔光玻璃弹窗（不再使用原生 `alert/confirm/prompt`）。

### 0.3.6

- 搜索支持拼音全拼与首字母（`/api/v1/search` 与 `/api/v1/tracks?q=`，旧库 `user_version=4` 自动回填）；搜索支持 `type / page / size / total`。
- 新增 `GET /api/v1/client/version`（实时读 `data_dir/clients.json`）。
- `docs/API.md` 补全错误码映射表；新增 GitHub Actions CI。

### 0.3.0 – 0.3.5

- 0.3.0：网络发现与多地址选路（`serverId`、`/api/v1/ping`、`/api/v1/network`、`/api/v1/network/settings`、UDP 58309 发现、CORS），规范见 `docs/NETWORK.md`。
- 0.3.1 – 0.3.3：公网地址自动学习（已登录请求的 Host，排除私网 / 本地 / 裸 IP，https 不降级），域名更换时最新地址立即生效、旧地址退入历史（去重 ≤5）。
- 0.3.4 – 0.3.5：代码梳理、会话节流清理、小爱锁拆分 + 串行、`Db` 让出调度线程、ffmpeg 并发闸门、搜索排序修正、测试公共工具。

### 0.2.x

- 0.2.11：同端口 58300 自动识别 HTTP / HTTPS（设置页上传 PEM 证书热生效）。
- 0.2.10：双栈监听 `[::]:58300`（IPv4 + IPv6，IPv6 不可用自动退回 `0.0.0.0`）。
- 0.2.6：修复小爱流转暂停后再播放进度 / 歌词卡住（位置冻结则停流 + 带偏移重推）。

## 客户端

| 版本 | 端 | 变更 |
| --- | --- | --- |
| 2.0.8 | Android 手机 / 平板 | **息屏流转不切歌 + 流转时钟与服务端同步**：流转期间整个流转期持有 `PARTIAL_WAKE_LOCK` + `Wi-Fi WIFI_MODE_FULL_HIGH_PERF` 锁；首次进入流转若系统未允许后台运行会拉起省电策略授权页（每 12 小时最多一次）；「我的 → 播放与缓存」/ 平板设置页新增「息屏流转保护 · 已允许/去设置」，从系统页返回立即刷新；流转播完判定改为可冻结歌曲时钟（服务端 `serverNow` 推进、暂停 / 语音打断 / 位置冻结 4 秒 / 未起播时冻结），以音箱实测位置为权威进度（不夹到时长，越过 `dur+1.5s` 才判播完）、总时长用音箱回报值校准，中途停止只暂停不切歌；补 `lc.token` 校验；versionCode phone 26 / pad 22 |
| 1.0.5 | Windows | **流转播完判定重做**：与 Web / Android 同构的可冻结歌曲时钟（`serverNow` 推进、暂停 / 语音打断 / 位置冻结 4 秒 / 未起播时冻结、曲尾才切下一首、中途停止只暂停）；以音箱实测位置为权威进度并同步服务端 `lastCast`；沿用禁用后台定时器节流的 WebView2 参数 |
| 2.0.7 | Android 手机 / 平板 | **流转媒体控件 / 后台续播 / 状态栏封面修复**：新增 `CastAwarePlayer` 影子播放器，流转期间 MediaSession 改报小爱音箱真实状态（播放中/暂停、实时进度、时长、当前曲目与封面），媒体控件 播放/暂停、上一首、下一首、停止 转发给流转控制，拖动进度拦截并提示；流转播放中 `MediaSessionService` 保持前台服务（mediaPlayback）+ `PARTIAL_WAKE_LOCK`，后台/息屏时流转轮询不停，一首播完自动切下一首；`OnlineAssets.ensureLocalCover()` 播放时把当前曲封面落盘并回调，`CastAwarePlayer` 按曲目 id 实时补本地封面并 `notifyMetadataChanged()` 刷新通知栏/锁屏封面；清缓存时流转中不重建本机队列；versionCode phone 25 / pad 21 |
| 2.0.6 | Android 手机 / 平板 | **按账号权限隐藏小爱流转入口**：`qn-client` `CastState` 新增 `castAllowed`（旧服务端缺省 `true`）；权限为关闭时隐藏流转胶囊，连接 / 恢复会话 / 回前台时刷新权限，打开弹层前再校验一次；流转中管理员关闭权限会立即退出流转并切回本机播放；versionCode phone 24 / pad 20 |
| 1.0.4 | Windows | **按账号权限隐藏小爱流转入口**：`/cast/status` 的 `castAllowed` 透传到前端，未开启时隐藏迷你播放条与播放页的流转按钮、弹层不可打开；流转中权限被关闭会立即退出并切回本机 |
| 2.0.6 | TV 兼容版 | **修复扫码登录提示「不是青柠音乐的二维码」**：此前连接页仍用旧方案（电视起本地 HTTP 小服务，二维码是 `http://<电视IP>:<端口>/<token>` 网页链接），手机端只认服务端统一扫码登录的 `qingning://login?code=<32 位登录码>`；现迁移到与 TV 正式版一致的服务端统一扫码登录（`POST /api/v1/auth/qr` → `QrLoginFlow` 轮询 → 手机「我的 → 扫一扫」确认后服务端签发会话 token 直接登录，`connectWithToken`），删除旧 `QrLoginServer`；服务器地址自动取上次保存地址 + 局域网 UDP 发现，手动输入保留；versionCode tvLegacy 46 |
| 1.0.3 | Windows | **任务栏缩略图播放控件不再时有时无**：此前在窗口初始化时立即调用 `ThumbBarAddButtons`，且监听的是资源管理器重启广播 `TaskbarCreated` 而非任务栏按钮创建消息 `TaskbarButtonCreated`，按钮能否挂上取决于任务栏按钮创建的时机（开机自启隐藏启动、稍后从托盘显示等场景容易缺失）；现改为收到 `TaskbarButtonCreated` 时添加 / 重建按钮（`TaskbarCreated` 仅重置状态）并保留初始化兜底；**修复精简模式封面显示不全**：迷你条封面改为画在 `.cv` 容器内（此前直接把 `<img>` 塞进 40×40 的 `#miniArt`，图片按原图尺寸居中溢出被裁切，生成式占位封面也因缺少定位容器错位） |
| 2.0.5 | Android 各端（手机 / 平板 / TV / TV 兼容版 / 车机） | **歌词长行换行**：`ScrollingLyric` 按可用宽度预量每行，英文等超长歌词自动换行（全屏歌词页最多 4 行、播放页 2–3 行、车机 2 行；超出仍省略），行高自适应、按像素定位滚动，不再单行截断；车机驾驶态单行槽位随换行数平滑增高；**歌词 / 封面统一由服务端提供**：移除五端 `OnlineAssets` 直连 QQ 音乐 / 网易云的搜索、歌词与封面下载逻辑，歌词走 `/api/v1/lyrics/{id}`（本地 `.lrc` → 服务端缓存 → 服务端在线补全），缺封面曲目请求 `POST /api/v1/tracks/{id}/enrich` 由服务端匹配并缓存后下载封面（`qn-client` 新增 `enrichTrack`）；本地歌词 / 封面缓存与离线显示保留；versionCode phone 23 / pad 19 / tv 48 / tvLegacy 45 / car 53 |
| 1.0.2 | Windows | **歌词 / 封面统一由服务端提供**：`lyric_get` 移除 lrclib.net 直连兜底，只取 `/api/v1/lyrics/{id}`；新增 `enrich_track` 命令，播放缺封面曲目时请服务端补全并刷新封面；桌面歌词条单行放不下时改为两行居中（字号 20–24px，两行仍超出才省略） |
| 2.0.4 | Android 各端（手机 / 平板 / TV / TV 兼容版 / 车机） | **TV 兼容版迁移生态接口**：`tv-app-legacy` 保留原 UI，改接共享 `qn-client`（`/api/v1/auth/login`、Bearer 鉴权、曲库 / 收藏 / 历史 / 歌词 / 媒体地址），迁移旧会话与端点持久化；**稳定性**：五端分页失败不再当作空页、不覆盖不完整快照，移除 2 万首 / 1 万收藏上限，收藏 / 历史请求失败保留旧状态；**定时关闭**：流转停止最多等 5 秒并显式提示失败 / 超时（未确认不假装已停），「播完当前歌曲」改用播放服务真实 ExoPlayer 的自然结束事件（单曲循环重播 / 自动续播均能触发；真机发现 MediaController 收不到单曲循环的 transition 后修正），手动切歌不误退出并改为等新曲播完；TV 兼容版界面与扫码页文案统一为「青柠音乐服务端」；**平板歌单**：新增改名与曲目 ↑↓ 排序，异步请求返回校验目标歌单；**更新**：按规范 platform / channel 询问服务端，下载优先用服务端 / `versions.json` 的 `url` 并校验 SHA-256；versionCode phone 22 / pad 18 / tv 47 / tvLegacy 44 / car 52 |
| 1.0.1 | Windows | 更新检查回退 GitHub `versions.json` 时优先用条目中的 `url`；`load_library` 任一子请求失败时保留前端旧状态；歌曲 / 专辑 / 收藏 / 艺术家曲目分页移除 60 页上限并检测重复页 |
| 2.0.3 | 平板 | **歌单管理**：音乐库左列新增「歌单」分类——我的歌单网格（封面 / 名称 / 曲目数）+ 新建歌单（输入校验 1–60 字符）；歌单详情（返回、封面 / 名称 / 曲目数 / 总时长 / 描述、播放全部、删除歌单确认弹窗、曲目行右侧 × 移出歌单、收藏）；歌曲行（音乐库 / 搜索 / 首页歌曲卡）新增「＋」→「添加到歌单」弹窗（歌单列表 + 新建歌单并添加）；返回键先收起歌单详情回列表；versionCode pad 17 |
| 2.0.2 | 手机 / 平板 | **定时关闭重做**：播放页定时图标（收藏图标左侧）改为打开居中玻璃弹窗——状态卡（未开启 / 倒计时大字 mm:ss + 结束时刻 + 进度条 / 播完当前歌曲模式 + 歌曲进度）、快捷时长 15 / 30 / 45 / 60 / 90 / 120 分钟点一下即生效、「播完当前歌曲后退出」整行单选、自定义 1–720 分钟（−/+ 每次 5 分钟，可直接输入，「开始 / 使用中」）、底部「取消定时」（仅开启时）+「完成」；到点改为**停止播放并退出应用**（正在流转小爱音箱时先 `castStop` 停音箱并释放占用再退出），落盘暂停状态下次打开断点暂停续播；独立 `Dialog` 窗口 + 48dp 命中区修复冷启动点不了；开启中图标变红并显示剩余时间（mm:ss / 本曲后；平板顶栏变红色倒计时胶囊）；「播完当前歌曲」重播判定要求跳变前接近曲尾，避免拖进度条误触发；versionCode phone 21 / pad 16 |
| 2.0.1 | Android 各端（手机 / 平板 / TV / TV 兼容版 / 车机） | 移除「音效」功能（手机 / 平板 / 车机：删除 `SoundEffects` / `FxAudioProcessor` 与播放页音效胶囊、音效面板、Equalizer 图标）；手机 / 平板播放页新增「定时关闭」（收藏图标左侧：播完当前歌曲 / 15 / 30 / 60 分钟，到点自动暂停）；清理各端未使用 import；versionCode phone 20 / pad 15 / tv 46 / tvLegacy 43 / car 51 |
| 2.0.0 | Android 各端（手机 / 平板 / TV / TV 兼容版 / 车机） | 更新检查改为「先问已连接服务端 `/api/v1/client/version` → 失败再竞速 GitHub / gh-proxy」；其余功能与 1.1.8 / 1.0.12 / 1.8.4 / 1.7.4 / 0.9.33 一致 |
| 1.0.0 | Windows | 更新检查改为真正的服务端优先（带服务端返回的 SHA-256，失败才回退 GitHub `versions.json`）；其余与 0.1.2 一致 |
| 1.0.0 | Windows | （1.0.1 未重新打包，仍为 1.0.0；源码仅清理死代码 `is_lossless` / `destroy_icons`，无功能变化） |
| 0.1.2 | Windows | 修复全屏播放页偶发整页上移（`.player` 改 `overflow:clip` + 关闭时复位滚动） |
| 0.1.1 | Windows | 自动更新 / 单实例 / 开机自启 / 全局媒体键 + SMTC / 曲库多选 / 队列拖拽；中文安装包与中文安装界面；固定 UpgradeCode |
| 0.1.0 | Windows | 首个 Windows 桌面端（无边框布局、黑胶播放页、小爱流转、托盘 / 任务栏缩略图、精简模式、桌面歌词） |
| 1.1.8 | 手机 | 补「我的 → 关于 → 应用更新」入口；AppUpdater 指向生态仓；1.1.6 起移除「继续聆听」 |
| 1.1.2 – 1.1.5 | 手机 | 扫一扫授权其他端登录（CameraX + ZXing，确认弹层带倒计时） |
| 1.1.0 | 手机 | 歌单、自助改密、跨端续播（已下线） |
| 1.0.12 | 平板 | 统一扫码登录（QrLoginFlow 到期兜底 + 撤销）、AppUpdater 指向生态仓、修改密码 |
| 1.0.5 – 1.0.10 | 平板 | 小爱流转（弹窗含音箱音量、本机 / 小爱切换）、白色蒙皮胶囊 |
| 1.8.4 | TV | 统一扫码登录、AppUpdater 指向生态仓、共享 `qn-qr-ui` |
| 1.7.4 | TV 兼容版 | 独立包名 `com.qingning.tvmusic.legacy` + `tvLegacy` 通道，Android 5/6 兼容 |
| 0.9.33 | 车机 | 统一扫码登录、AppUpdater 指向生态仓；驾驶模式、方向盘媒体键 |
