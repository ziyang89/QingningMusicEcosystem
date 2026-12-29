# 青柠音乐 API v1 契约

> 面向：青柠音乐各端客户端（Web / Windows / Android 手机·平板·TV·TV 兼容版·车机）适配与第三方脚本。
> 基地址：`http(s)://<host>:58300`；除 `/api/v1/health`、`/api/v1/auth/login`、`/api/v1/client/*`、首次引导接口（`/api/v1/setup/status`、未初始化时的 `/api/v1/setup/account`）以及各表标注「公开」的接口（`/api/v1/ping`、`/api/v1/network`、`/api/v1/auth/qr*`、`/api/v1/cast/audio/{token}` 等）外均需登录。
> 同一个 58300 端口同时支持 HTTP 与 HTTPS（服务端按 TLS ClientHello 自动识别）；启用 HTTPS 后可用 `https://<域名>:58300` 访问。

## 0. 约定

- 响应统一信封：`{ "code": 0, "msg": "ok", "data": <payload> }`；失败时 `code != 0` 且 HTTP 状态码为 400/401/403/404/409/416/429/500/501/502/503。
- **错误码与客户端处理（0.3.6 补全）**：

| HTTP | `code` | 含义 | 典型场景 | 客户端建议处理 |
| --- | --- | --- | --- | --- |
| 400 | `40000` | 参数错误 | 缺字段、格式非法、校验不过 | 提示 `msg`，不重试 |
| 401 | `40100` | 未登录 / 登录失效 | 无 token、token 过期或被重置/注销 | 清除本地 token，回登录页 |
| 403 | `40300` | 无权限 | 普通用户调管理员接口、非占用者控制音箱 | 提示 `msg`（必要时隐藏入口） |
| 404 | `40400` | 不存在 | 曲目/专辑/艺术家/歌词对象不存在 | 刷新列表，提示 `msg` |
| 409 | `40900` | 冲突 / 占用 | 小爱音箱正被其他用户占用（`/cast/play`） | 提示占用者昵称，禁用推送按钮 |
| 416 | —（非信封） | Range 越界 | `Range: bytes=…` 超出文件大小 | 去掉 Range 重新请求整文件 |
| 429 | `42900` | 请求过于频繁 | 登录失败过多（同一用户名 8 次 / 5 分钟，或同一来源 IP 20 次 / 5 分钟）；搜索超过 120 次 / 分钟（均按 IP） | 倒计时后重试（`msg` 含剩余秒数） |
| 500 | `50000` | 内部错误 | 数据库 / IO 异常 | 提示 `msg`，可稍后重试 |
| 501 | `50100` | 未实现 / 未启用 | 服务端未启用转码（`/transcode`） | 回退原始流或提示不支持 |
| 502 | `50200` | 上游错误 | 小米账号 / 小爱云端 / 音箱调用失败 | 提示 `msg`，允许重试 |
| 503 | `50300` | 服务繁忙 | 转码并发已满（同时最多 2 个 ffmpeg） | 稍后重试或等待当前任务结束 |
| —（网络层） | — | 连不上 / 超时 | 端点不可达、TLS 失败 | 走 `docs/NETWORK.md` 选路回退到其它端点 |

- 鉴权三选一（`AuthUser` 提取器）：
  1. `Authorization: Bearer <token>`
  2. `Cookie: qn_token=<token>`（登录响应自动 `Set-Cookie`，`HttpOnly; SameSite=Lax; Max-Age=1年`）
  3. 查询参数 `?token=<token>`（给 `<audio>`/`<img>` 等不能带头部的场景）
- **媒体短效令牌（0.3.10）**：`POST /api/v1/media/token` 签发 `m1.<userId>.<exp>.<sig>`（默认 6 小时，60 秒 ~ 7 天可调）；可直接用作 `?token=` 或 `Authorization: Bearer` 访问 `stream / transcode / cover / lyrics`，到期自动失效，**不能访问其他接口**（返回 401）。会话 token 仍可照常放在 `?token=` 里。
- 二进制接口（`stream` / `transcode` / `cover`）成功时直接返回字节流，不套信封；失败仍是 JSON 信封。
- 媒体路径返回**相对路径**（如 `/api/v1/stream/<id>`）；客户端自行拼上服务端 base。

## 1. 系统与鉴权

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| GET | `/api/v1/health` | 公开。`{ name, version, time, musicDirs, transcode, onlineMeta }`（`onlineMeta` = 是否开启歌词/封面在线补全；`musicDirs` 仅登录后返回，未登录为空数组） |
| GET | `/api/v1/client/version` | **公开（0.3.6）**。`?platform=tv\|pad\|car\|phone\|windows&channel=release` → `{ platform, channel, available, version, versionCode, url, notes, mandatory }`。**平台 / 渠道规范化**：规范名为 `phone` / `pad` / `car` / `tv` / `windows` 与 `release` / `legacy`（其他自定义渠道如 `beta` 原样保留），兼容旧参数 `hd → pad`、`tvlegacy → tv + legacy`、`channel=tvlegacy → legacy`，响应回显规范化后的 `platform` / `channel`。每次请求实时读取 `data_dir/clients.json`（改完即生效，无需重启）：结构为 `{ "<platform>": { "<channel>": { version, versionCode, url, notes, mandatory, sha256? } } }`，`channel` 省略为 `release`，找不到指定渠道时回落到该平台的 `release`（键查找兼容 `pad ↔ hd`、`tv` + `legacy ↔ tvLegacy / tvlegacy`）；**1.0.0 起**文件不存在/损坏/无该平台时自动从 GitHub Release `versions.json` 推导条目（`tv→tv`、`pad/hd→hd`、`car→car`、`phone→phone`、`windows→windows`、`tv` + `channel=legacy` 或 `platform=tvlegacy` → `tvLegacy`；`url` 缺省为 `https://github.com/ziyang89/QingningMusicEcosystem/releases/latest/download/<asset>`；多源并发竞速 GitHub 直连与 gh-proxy 镜像，成功缓存 10 分钟、失败缓存 30 秒；`QN_VERSIONS_FALLBACK=off` 关闭兜底、`QN_VERSIONS_URLS` 覆盖源地址）；`clients.json` 始终优先，可覆盖版本/地址/说明/强制更新/灰度渠道；两边都没有时返回 `available=false` 与空字段（200，不报错）；缺 `platform` 返回 400（`40000`）。响应字段：`{ platform, channel, available, version, versionCode, url, asset, size, notes, mandatory, sha256, source }`（`source` = `clients.json` / `github` / 空串；`sha256` 小写；`size` 为附件字节数，`versions.json` / `clients.json` 未提供时为 0）。响应 `Cache-Control: no-store` |
| GET | `/api/v1/client/downloads` | **公开（1.0.0）**。Web 端「设置 → 客户端下载」卡片的数据源：`{ releaseUrl, siteUrl, backupUrl, items: [{ platform, name, hint, tag, available, version, versionCode, size, asset, url, sha256, source }], server: { name, hint, version, size, url, asset } }`（`siteUrl` = 项目介绍页；`backupUrl` = 备用下载（百度网盘），可用 `QN_BACKUP_URL` 覆盖，空串则前端不显示）。`items` 固定 6 项（顺序：`windows` / `phone` / `pad` / `tv` / `tvLegacy` / `car`；`tvLegacy` 对应 `tv` + `channel=legacy`，带 `tag: "Android 5/6 老电视"`）；每项与 `/api/v1/client/version` 同一套解析（`clients.json` 优先 → GitHub `versions.json` 兜底，`url` 为 `releases/latest/download/<asset>`，`size` 为字节数、未知为 0）；`server` 取 `versions.json` 的 `server` 条目，没有时用本进程版本拼 `QingNingMusic_<version>_x86.fpk`；`releaseUrl` 指向 `releases/latest`。`Cache-Control: no-store` |
| GET | `/api/v1/tls/status` | 登录 | HTTPS 状态 → `{ enabled, certPath, keyPath, certExists, keyExists }` |
| PUT | `/api/v1/tls` | 管理员 | body `{ cert: "<PEM 证书链>", key: "<PEM 私钥>" }`：校验证书与私钥匹配后写入 data 目录 `cert.pem` / `key.pem` 并立即启用 HTTPS（热生效，无需重启）→ `{ enabled: true }`；内容无效 400 |
| DELETE | `/api/v1/tls` | 管理员 | 关闭 HTTPS 并删除保存的证书与私钥 → `{ enabled: false }`（仅提供 HTTP） |
| GET | `/api/v1/setup/status` | **公开（1.0.2）**。首次使用引导状态：`{ needsAccount, needsCast, defaultUsername }`。`needsAccount=true` 表示库里还没有任何账号（首次打开 Web 端先显示「设置管理员账号密码」）；`needsCast=true` 表示账号已通过引导创建、但第 2 步「绑定小爱音箱」还没完成或跳过；`defaultUsername` 为建议用户名（`--admin-user` / `QN_ADMIN_USER`，默认 `admin`）。`Cache-Control: no-store` |
| POST | `/api/v1/setup/account` | **公开，仅当系统还没有任何账号时可调用（1.0.2）**。body `{ username, password, deviceId? }` → 创建最高权限管理员（`is_admin=1, is_owner=1`）并直接登录：`data: { token, user }` + `Set-Cookie: qn_token`（与登录一致）。用户名 2–24 位、密码 6–64 位；已有账号时返回 400「已完成初始化，请直接登录」；成功后 `setup.json` 记录 `pendingCast=true` |
| POST | `/api/v1/setup/complete` | **需管理员登录（1.0.2）**。body `{ skipped?: bool }` → 结束引导第 2 步（已绑定小爱音箱或选择跳过），清除 `pendingCast` 并写入完成时间；可重复调用（幂等）。响应 `{ ok: true, skipped }` |
| POST | `/api/v1/auth/login` | body `{ username, password, deviceId? }` → `data: { token, user: { id, username, displayName, avatar, isAdmin, isOwner } }` + `Set-Cookie: qn_token`。失败限流：同一用户名 5 分钟内 8 次；同一来源 IP 5 分钟内 20 次（超限 429 `42900`） |
| POST | `/api/v1/auth/logout` | 删除当前 token 会话并清 Cookie |
| GET | `/api/v1/me` | `{ user: {...}, favoriteCount }` |
| POST | `/api/v1/me/password` | **登录（0.3.10）**。用户自助修改密码：body `{ oldPassword, newPassword }`（新密码 6–64 位、不能与旧密码相同）→ `{ ok: true, revokedSessions }`。旧密码错误 / 校验不过 400；成功后该账号**其他会话全部失效**（当前会话保留） |
| POST | `/api/v1/me/profile` | 登录 | 改自己的资料：body `{ displayName?, avatar? }`。`displayName` 最多 24 字符（空串=显示用户名）；`avatar` 为前端裁成 160×160 后的 `data:image/(png\|jpeg\|webp);base64,...`（≤ 约 300KB，空串=用昵称首字渐变头像）→ `{ user }` |
| GET | `/api/v1/users` | 管理员 | 账号列表（最高权限管理员排第一）→ `{ users: [{ id, username, displayName, avatar, isAdmin, isOwner, castEnabled, createdAt, favoriteCount, playCount, lastSeenAt }], total }`（非管理员 403）。`isOwner=true` 的账号是最早创建的最高权限管理员。`castEnabled` 表示该账号是否允许流转到小爱音箱（最高权限管理员恒为 `true`） |
| POST | `/api/v1/users` | 管理员 | 新增账号：body `{ username, password, displayName?, isAdmin? }`；用户名 2–24 位无空格/特殊符号、唯一；密码 6–64 位 → `{ user }`。`isAdmin=true` 只有最高权限管理员可传（其他人 403） |
| POST | `/api/v1/users/{id}/password` | 管理员 | 重置指定账号密码：body `{ password }`；重置后该账号已有登录会话全部失效（重置自己时保留当前会话）→ `{ ok, user }`。最高权限管理员不能被其他管理员重置（403）；后设置的管理员只能由最高权限管理员重置（403） |
| POST | `/api/v1/users/{id}/role` | 管理员 | 设置/取消管理员：body `{ isAdmin }`；**仅最高权限管理员可调用**（其他人 403）；最高权限管理员的角色不可更改（400）；不能改自己，不能取消最后一个管理员 → `{ user }` |
| POST | `/api/v1/users/{id}/cast` | 管理员 | 开启/关闭指定账号的「流转到小爱音箱」权限：body `{ enabled }` → `{ user, castStopped }`（`castStopped=true`：该账号正在占用音箱，已自动停止推流并释放占用）。最高权限管理员始终允许、不可修改（400）；不能改当前登录账号自己（400）；后设置的管理员仅最高权限管理员可改（403）。关闭后该账号调用 `/cast/play / pause / resume / stop / volume / live` 返回 403 `当前账号未开启小爱流转，请联系管理员` |
| DELETE | `/api/v1/users/{id}` | 管理员 | 删除（注销）账号：同时清除其登录会话、收藏与播放记录；曲库文件与其他账号数据不受影响 → `{ deleted }`。**最高权限管理员不能被任何人删除/注销（400）**；任何人都不能删除当前登录的自己（400）；后设置的管理员只能由最高权限管理员删除（其他人 403） |

`data_dir/clients.json` 示例（客户端版本检查数据源；`versionCode` 为整数且单调递增，`url` 填 GitHub Release 附件直链或自定义下载地址；推荐使用规范键 `pad` / `tv` + `legacy`，旧的 `hd` / `tvLegacy` 键仍兼容）：

```json
{
  "tv": {
    "release": { "version": "2.0.5", "versionCode": 48, "url": "https://github.com/ziyang89/QingningMusicEcosystem/releases/latest/download/QingNingMusic-TV-2.0.5-release.apk", "notes": "", "mandatory": false },
    "legacy": { "version": "2.0.5", "versionCode": 45, "url": "https://github.com/ziyang89/QingningMusicEcosystem/releases/latest/download/QingNingMusic-TV-2.0.5-legacy-release.apk", "notes": "", "mandatory": false }
  },
  "pad": {
    "release": { "version": "2.0.5", "versionCode": 19, "url": "https://github.com/ziyang89/QingningMusicEcosystem/releases/latest/download/QingNingMusic-HD-2.0.5-release.apk", "notes": "", "mandatory": false }
  },
  "phone": {
    "release": { "version": "2.0.5", "versionCode": 23, "url": "", "notes": "", "mandatory": false }
  }
}
```

## 2. 曲库浏览

曲目对象 `Track`：

```json
{
  "id": "uuid32", "title": "这些那些", "artist": "林忆莲", "artistId": "…",
  "album": "Love, Sandy", "albumId": "…", "durationMs": 6000,
  "format": "FLAC", "codec": "flac", "genre": "国语流行",
  "bitrateBps": 135600, "sampleRateHz": 44100, "channels": 1, "bitDepth": 16, "sizeBytes": 101681,
  "coverId": "766df64e2307437b", "coverUri": "/api/v1/cover/766df64e2307437b?size=480",
  "streamUri": "/api/v1/stream/<id>",
  "isFavorite": false, "missing": false, "trackNo": 1, "year": 1995, "createdAt": 1797751975
}
```

`codec` 取值：`flac / mp3 / aac / alac / vorbis / opus / pcm / ape / wavpack / dsd / musepack`。
`format`：`FLAC / MP3 / M4A / OGG / OPUS / WAV / AIFF / APE / WAVPACK / DSF / DFF / AAC / MP4`。
缺标签时 `artist="未知歌手"`、`album="未知专辑"`，缺标题用文件名兜底。`createdAt` 为入库时间（Unix 秒），前端用于「最近添加 / 今天 N 首」。

| 方法 | 路径 | 参数 | 返回 data |
| --- | --- | --- | --- |
| GET | `/api/v1/tracks` | `page`(1) `size`(100, ≤5000) `sort`=`createdAt,desc`\|`plays,desc`（按全库播放次数倒序，同次数按入库时间倒序）\|`title,asc`\|`artist,asc`\|`album,asc`\|`random`；可选 `favorite=1`、`artistId`、`albumId`、`q`（0.3.6：关键词过滤，空格分隔多词 AND，匹配标题/歌手/专辑，支持中文、拼音全拼与首字母） | `{ total, page, size, list: Track[] }`（只含未缺失曲目） |
| GET | `/api/v1/tracks/{id}` | — | `Track` |
| GET | `/api/v1/albums` | `page` `size` | `{ total, page, size, list: Album[] }`，按最近入库排序 |
| GET | `/api/v1/albums/{id}` | — | `{ album: Album, tracks: Track[] }`（按 disc、trackNo 排序） |
| GET | `/api/v1/artists` | — | `Artist[]`，按曲目数降序：`{ id, name, trackCount, albumCount, avatarId?, avatarUri? }`（`avatarId` 指向 `/api/v1/cover/{id}`；有缺头像的艺术家时会触发后台自动获取）。**合唱曲目已拆分为独立艺术家**（`track_artists` 多对多：`张学友/周慧敏` 分别计入张学友与周慧敏，歌曲 `artist` 仍返回原文） |
| GET | `/api/v1/artists/{id}` | — | `Artist`（单个艺术家详情，含头像字段） |
| GET | `/api/v1/artists/{id}/tracks` | — | 同 `/tracks`（该艺术家参与的全部曲目，含合唱，按专辑排序） |
| GET | `/api/v1/search` | `q` `limit`(50, ≤200)；可选 `type=tracks\|albums\|artists`（缺省 `all` = 三类都查）、`page`(1) `size`(≤200)（配合 `type` 分页；`type=all` 时忽略） | `{ tracks: Track[], albums: Album[], artists: Artist[], total: { tracks, albums, artists } }`。多关键词空格分隔（AND），匹配标题/歌手/专辑，**支持中文子串、拼音全拼与首字母**（0.3.6）；整串命中标题优先 → 首词标题前缀 → 首词拼音前缀 → 最新入库。`type` 指定时只返回该类（其余为空数组），`total` 为该类匹配总数 |

`Album`：`{ id, name, artist, artistId, year, coverId, coverUri, trackCount, durationMs }`

**拼音 / 首字母搜索（0.3.6）**：入库时给每首歌、每位艺术家、每张专辑生成检索键（`全拼连写 + 空格 + 首字母连写`，如「周杰伦」→ `zhoujielun zjl`、「晴天」→ `qingtian qt`、「Lemon Tree」→ `lemontree lt`），存放在 `tracks.title_py / artist_py / album_py`、`artists.name_py`、`albums.name_py / artist_py`；旧库首次启动时一次性回填（`PRAGMA user_version` 4）。查询词按空格拆成多词 AND，每个词同时对原标题列与检索键做 `LIKE '%词%'`，所以 `zhoujielun`、`zjl`、`jielun`、`qingtian`、`qt`、`lemontree` 都能命中；中英文混排、多词（`林忆莲 lyl`）同样有效。非中文只保留 ASCII 字母数字（英文按单词取首字母），其它符号当分隔符。

## 3. 媒体

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| GET | `/api/v1/stream/{id}` | 原始音频流。支持 `Range: bytes=start-end`（206）、`bytes=start-`、`bytes=-suffix`、越界 416；`Accept-Ranges: bytes`；`Content-Type` 按扩展名。读取前校验实际文件位于当前音乐目录内（越界 / 符号链接逃逸返回 404） |
| GET | `/api/v1/transcode/{id}` | 服务端转码，`codec=mp3`（32–320，默认 320）\| `flac` \| `aac`（默认 256）\| `opus`（默认 128），可选 `bitrate`、`start`（秒）。progressive 流，`Accept-Ranges: none`；未启用返回 501（`50100`）。同样校验源文件位于当前音乐目录内 |
| GET | `/api/v1/cover/{coverId}` | `size` 省略/0 = 原图；`size>=64` 返回懒生成的 JPEG 缩略图（≤1600）；`Cache-Control: immutable`。`coverId` 为 16 位十六进制内容哈希 |
| GET | `/api/v1/lyrics/{id}` | `{ content, source }`：`source` = `local`（同目录同名 `.lrc`）\| `qq` \| `netease`（在线获取并缓存到 `data_dir/lyrics/<trackId>.lrc`）\| `""`（没有）。本地 `.lrc` 最优先（仅读取与曲目同目录的真实文件，符号链接忽略；越界曲目按无本地歌词处理）；其次在线缓存；开启在线补全且这首歌还没尝试过时，实时按「歌名 + 歌手」匹配 QQ 音乐 / 网易云公开接口抓取 |
| POST | `/api/v1/tracks/{id}/enrich` | 登录 | 单曲按需补全（封面 + 歌词）：缺封面 / 歌词时由服务端联网匹配并写入曲库 / 缓存，返回 `{ coverAdded, lyricAdded, coverId, coverUri, hasLyric }`（已确认没有的不会重复请求；1.0.6 起同一曲目的并发补全串行处理，后到请求等待完成后返回最新状态）。客户端歌词 / 封面统一走服务端接口，不直连外部来源 |

## 4. 收藏 / 历史

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| GET | `/api/v1/favorites` | `page` `size` → `{ total, page, size, list: Track[] }`（`isFavorite=true`） |
| POST | `/api/v1/favorites/{trackId}` | 收藏（幂等） |
| DELETE | `/api/v1/favorites/{trackId}` | 取消收藏 |
| GET | `/api/v1/history` | `limit`(50) → `{ list: Track[] }` 按最近播放去重排序 |
| POST | `/api/v1/history/{trackId}` | 记录一次播放 |

## 4.1 歌单 / 播放进度 / 推荐（0.3.10）

全部需要登录，**按账号隔离**；他人的歌单一律 404 或不可见。

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| GET | `/api/v1/playlists` | 我的歌单列表（按 `updatedAt` 倒序）→ `{ total, list: Playlist[] }`；`Playlist = { id, name, description, trackCount, coverTrackId, coverUri, createdAt, updatedAt }`（`coverUri` 取歌单第一首有封面的歌，没有为 `null`） |
| POST | `/api/v1/playlists` | 新建：body `{ name, description? }`；名称 1–60 字（去首尾空白、不能含控制字符）、简介 ≤200 字；每个账号最多 200 个 → `Playlist`（`trackCount: 0`） |
| GET | `/api/v1/playlists/{id}` | 歌单详情 → `Playlist` + `tracks: Track[]`（按 `position` 顺序，隐藏已缺失文件，`isFavorite` 按当前账号标记） |
| PUT | `/api/v1/playlists/{id}` | 改歌单：body `{ name?, description? }`（至少传一个，否则 400）→ `Playlist` |
| DELETE | `/api/v1/playlists/{id}` | 删除歌单（同时清掉歌单内曲目）→ `{ deleted: id }` |
| POST | `/api/v1/playlists/{id}/tracks` | 加歌：body `{ trackId }` 或 `{ trackIds: [...] }`（去重保持顺序，一次最多 500 首；不存在的曲目 404）；追加到末尾，已在歌单里的静默忽略 → `{ playlist: Playlist, added }` |
| DELETE | `/api/v1/playlists/{id}/tracks/{trackId}` | 移出歌单（幂等）→ `{ playlist, removed }` |
| PUT | `/api/v1/playlists/{id}/tracks/order` | 重排：body `{ trackIds: [...] }`，必须恰好是歌单内全部曲目且不重复（否则 400）→ `Playlist` |
| GET | `/api/v1/recommend` | 推荐（`limit` 默认 30、最大 100）→ `{ list: Track[], total, algorithm: "affinity-v1" }`。综合收藏 / 播放历史（按 72 小时半衰期衰减）/ 全库播放热度的歌手·流派·专辑亲和度打分；最近 2 小时听过的强降权，同一歌手最多 2 首，每天稳定的轻微随机抖动；冷启动（无收藏 / 历史）按全库热度推荐 |
| POST | `/api/v1/media/token` | 签发媒体短效令牌：body `{ ttl? }`（秒，默认 21600，钳制 60–604800）→ `{ token, expiresAt, ttl }`；令牌 `m1.<userId>.<exp>.<sig>` 只能访问 `stream / transcode / cover / lyrics`，过期或签名不符 401 |

`GET /api/v1/search` 另有限流：同一来源 IP 60 秒内最多 120 次，超限返回 429 `42900`（`msg` 含剩余秒数）。

## 4.2 扫码登录（0.3.12，0.3.13 边界修复）

未登录端（网页 / TV / 平板 / 车机 / Windows 桌面端等）展示一次性登录二维码，手机端已登录后扫码确认授权（二维码内容 `qingning://login?code=<32 位十六进制登录码>`，**不含任何账号、密码或令牌**）。

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| POST | `/api/v1/auth/qr` | **公开**。生成登录码：body 可省略，或 `{ kind?: "web"\|"tv"\|"windows"\|"pad"\|"tablet"\|"car", device? }`（`device` 缺省按 User-Agent 识别为「Chrome · Windows」这类展示名）→ `{ code, qr, expiresAt, expiresIn, device, kind }`。登录码 128 bit 随机、默认 **120 秒**有效；同一来源 IP 每分钟最多 10 个；待确认码总量上限 256（满时**淘汰最早过期的码**，不会拒绝新请求） |
| GET | `/api/v1/auth/qr/{code}` | **公开**（登录码本身即凭证）。轮询状态 → `{ status, device, kind, expiresAt, expiresIn }`：`pending` → `scanned`（附 `approver: { username }`）→ `approved`（返回 `token` + `user` + `device` + `kind`；**首次取走后默认 10 秒内重复轮询幂等返回同一个 token**，防止响应丢失；之后销毁登录码，再查 `expired`）；`denied`；不存在 / 过期一律 `expired` |
| DELETE | `/api/v1/auth/qr/{code}` | **公开**（发起端刷新二维码 / 离开页面 / 关闭页面时调用）。立即撤销登录码：旧码后续 `scan` / `approve` 404、轮询 `expired`；**已确认但尚未被取走的会话一并撤销**；已被取走的会话不受影响 → `{ revoked: true }`（幂等） |
| POST | `/api/v1/auth/qr/{code}/scan` | **登录（手机端）**。标记「已扫码待确认」→ `{ status: "scanned", kind, device, ip, expiresAt, expiresIn, approver }`；同一账号重复扫码幂等；**已被其他账号扫过 409**（不可抢占）；已确认 409；已拒绝 400；过期 / 不存在 404 |
| POST | `/api/v1/auth/qr/{code}/approve` | **登录（手机端）**。确认授权：为发起端签发会话 token（账号 = 当前用户，写入同一套 `sessions` 表，与手机端会话互相独立）→ `{ status: "approved", device, kind }`。确认后有效期**顺延到 now + 交付宽限**（默认 30 秒），临近过期才确认也能让发起端取到；已被其他账号扫过 409；已确认 409；已拒绝 400；过期 / 不存在 404 |
| POST | `/api/v1/auth/qr/{code}/deny` | **登录（手机端）**。仅扫码的账号本人可拒绝（未扫码 400、他账号扫过 409）；已确认 409；已拒绝再次调用幂等 200 → `{ status: "denied" }` |

说明：登录码会话保存在内存里（服务重启即失效）；**已确认但宽限期内从未被取走的码过期时，签发的会话会一并从 `sessions` 表撤销**（不留孤儿会话）。每次生成 / 扫码确认 / 拒绝 / 交付 / 重复交付 / 撤销 / 过期撤销都会记服务端日志「扫码登录：…」（登录码只记前 8 位）。测试可用环境变量 `QN_QR_TTL_SECS`（3–600，默认 120）、`QN_QR_GRACE_SECS`（1–300，默认 30）、`QN_QR_REPEAT_SECS`（0–60，默认 10）、`QN_QR_RATE_MAX`（默认 10 次/分钟）、`QN_QR_MAX_ACTIVE`（默认 256）调参。

## 5. 曲库任务

| 方法 | 路径 | 权限 | 说明 |
| --- | --- | --- | --- |
| POST | `/api/v1/library/scan` | 管理员 | 启动后台扫描（已在扫描则 `started=false`）→ `{ started, status }` |
| POST | `/api/v1/library/scan/cancel` | 管理员 | 请求停止正在进行的扫描（扫描线程在下一个检查点中止，状态变 `cancelled`）→ `{ cancelled, status }` |
| GET | `/api/v1/library/status` | 登录 | `ScanStatus`：`state`(idle/scanning/done/failed/cancelled)、`startedAt`、`finishedAt`、`roots`、`totalFound`（遍历阶段实时增长）、`toParse`（本轮待解析数）、`processed`（解析阶段实时增长）、`stage`（walk/parse/write，结束后为空）、`current`（当前处理文件名）、`added`、`updated`、`moved`、`skipped`、`missing`、`errors`、`message` |
| GET | `/api/v1/library/dirs` | 登录 | 当前生效的音乐目录 → `{ dirs: [{ path, exists }] }`（初始目录 + 设置页添加 − 设置页移除） |
| POST | `/api/v1/library/dirs` | 管理员 | body `{ path }`；校验绝对路径 / 存在 / 可读 / 不重复，并做统一路径安全校验（`canonicalize` 解析 `..` 与符号链接后按目录边界判断：飞牛环境仅允许 `TRIM_DATA_ACCESSIBLE_PATHS` 平台授权存储目录及其子目录；其他部署拒绝系统目录 `/etc`、`/tmp`、`/proc`、`/var/log` 等与根目录；违规返回 400）；写入 `data_dir/settings.json` 后立即生效并自动重扫（无需重启）→ `{ dirs: string[], scanStarted }` |
| POST | `/api/v1/library/dirs/remove` | 管理员 | body `{ path }`；把目录移出曲库（初始目录记入 disabled），其下曲目标记 missing（不删收藏/历史），自动重扫 → `{ dirs: string[], scanStarted }` |
| GET | `/api/v1/library/enrich/status` | 登录 | 歌词/封面在线补全状态 → `{ enabled, state(idle/running/done/failed/cancelled), total, done, covers, lyrics, avatars, current, startedAt, finishedAt, message }`（用户主动取消 → `cancelled`）（`avatars` = 自动获取到的艺术家头像数） |
| POST | `/api/v1/library/enrich/start` | 管理员 | 启动后台在线补全（未开启 / 正在运行 / 曲库为空时 `started=false`）→ `{ started, status, enabled }` |
| POST | `/api/v1/library/enrich/cancel` | 管理员 | 请求停止在线补全 → `{ cancelled, status }` |
| POST | `/api/v1/library/enrich/config` | 管理员 | body `{ enabled }`；开关「自动获取歌词、封面与头像」（写入 `data_dir/settings.json` 的 `onlineMeta`），开启时自动启动一轮补全 → `{ enabled, started, status }` |
| GET | `/api/v1/library/stats` | 登录 | `{ tracks, albums, artists, durationMs, sizeBytes, formats: [{ format, count, sizeBytes }] }`（不含缺失；`formats` 按首数降序，前端用来画「音质分布」与「本地曲库占用」） |

## 5.1 小爱音箱流转（0.2.0）

管理员负责绑定小米账号与选择音箱；任何已登录用户都可以把歌曲流转到已绑定的音箱。凭据只保存在服务端 `data_dir/xiaomi.json` / `xiaomi-session.json`，接口只返回脱敏账号（如 `138****00`）。

| 方法 | 路径 | 权限 | 说明 |
| --- | --- | --- | --- |
| GET | `/api/v1/cast/status` | 登录 | 本地快照（不访问小米云端）→ `{ configured, loggedIn, loginMode("password"\|"qr"), account, deviceId, deviceName, deviceModel, castBaseOverride, castBase, ffmpeg, lastCast, status, castLock }`；`castLock: { busy, mine, name, sinceMs, canForce }` 是音箱占用锁（登录用户每 ~3 秒轮询一次用来锁定/解锁推送按钮）；`castAllowed`（1.0.7）= 当前账号是否允许使用小爱流转（`false` 时各端隐藏流转入口，且除本接口外其余 `/cast/*` 账号接口返回 403） |；`lastCast: { trackId, title, artist, format, token, url, startedAt, durationMs, halted, softPaused, pausedMs, offsetMs, fetchedAt } \| null`（`halted`=暂停时音箱不听话已停流；`softPaused`=假暂停（位置不动判定）；`pausedMs`=最新实测的整曲绝对位置 / 暂停位置（1.0.9 起每次 `/cast/live` 在新流已开始播放后回写：播放中跟随音箱实际进度，暂停 / 停流保留最后位置；`/cast/resume` 据此续播不会跳回旧位置）；`offsetMs`=续播片段流的起始偏移；`fetchedAt`=音箱首次来拉本次流的时刻（推流/重推后清零，`/cast/audio/{token}` 首次请求时写入，0=还没取流；同时按 token 记在媒体表，推流指令在途时音箱就来取流也不会漏记））；`status: { status(0停/1播/2暂停/3空闲), playing, volume, audioId, isOurs, positionMs, durationMs } \| null`（`/cast/live` 会按 halted/softPaused/offsetMs 归一化：停流或假暂停时回报「已暂停在 pausedMs」，片段流位置换算成整曲绝对位置）；`volumeFloor`=该型号设 0 时实际落到的最低音量（含 ±1 容差，未知型号 12）；`queue`（1.0.11）为当前服务端托管流转队列快照 `CastQueue \| null`（见下方 `/cast/queue`） |
| GET | `/api/v1/cast/live` | 登录 | 实时探测音箱 `player_get_play_status` → `{ status, lastCast, queue, serverNow }`（1.0.11 起含托管队列 `queue`）（`serverNow`=服务端毫秒时间戳（1.0.9 起），云端/音箱失败 → 502）。前端流转模式下约每 0.9~1.8s 轮询一次：1.0.9 起各端改用「可冻结歌曲时钟」判定播完——推进时钟只用相邻两次响应的 `serverNow` 差值（不受设备时钟偏差影响），只有确认音箱在播我们的流时时钟才走，暂停 / 小爱语音打断 / 按键暂停 / 位置连续 4 秒不动（冻结） / 尚未起播时时钟冻结；总时长优先用 `status.durationMs` 校准；只有时钟走到曲尾（或停止时已到曲尾附近）才自动推下一首，中途停下只当暂停；`isOurs` 按机型区分（1.0.9：=`audio_id` 为哨兵；URL 推流型号不按 `audio_id` 判，推过流且播放/暂停即算我们的；Music API 型号 `audio_id` 为空时同样算我们的）；`offsetMs>0` 时若换算后的位置超过续播片段长度，按重推后的经过时间估算（旧流残留保护）；`fetchedAt==0`（音箱还没来取新流）时：15s 起播宽限期内回报「未起播」占位（`status=0, playing=false, isOurs=false, positionMs=0, durationMs=0`），不把上一首的播放状态 / 位置当成新曲进度（旧曲尾位置会导致提前切歌），超过宽限期仍未取流则回报 `playing=true, isOurs=false` 让客户端回退本机；新流已取流后 `live` 把实测进度同步回 `lastCast`（`pausedMs`，播放中同时更新 `startedAt = serverNow - positionMs`）。客户端侧：音箱实测位置在合理范围（>0 且 ≤ 时长+5s）内一变就以它为准重新锚定时钟（不夹到时长，越过 `dur+1500ms` 即判播完） |
| POST | `/api/v1/cast/account` | 管理员 | body `{ username, password }` → `{ state: "ok" }` 或 `{ state: "captcha", image?(base64 PNG), message }` 或 `{ state: "verify", message, verifyUrl? }`（`verifyUrl` 为小米二次验证页面，浏览器打开后点「获取验证码」）。失败 400（账号或密码错误等） |
| POST | `/api/v1/cast/captcha` | 管理员 | body `{ code }` 提交图形验证码 → 同上三种 state（错误时再返回一张新图） |
| POST | `/api/v1/cast/captcha/refresh` | 管理员 | 重新拉一张图形验证码图 → `{ state: "captcha", image, message }` |
| POST | `/api/v1/cast/verify` | 管理员 | body `{ code }` 提交短信/邮箱二次验证码 → `{ state: "ok" }`（失败 400） |
| DELETE | `/api/v1/cast/account` | 管理员 | 解除小米账号绑定（清除凭据、会话、设备与最近流转）→ `{ ok: true }` |
| POST | `/api/v1/cast/qr` | 管理员 | 生成米家扫码登录二维码（sid=mijia → 官方二维码图）→ `{ state: "qr", id, image(base64 PNG), expiresAt(ms), tips, message }`；失败 400 |
| GET | `/api/v1/cast/qr` | 管理员 | 当前扫码会话快照（设置页重渲染时恢复同一张码）→ `{ state: "qr", id, image, expiresAt, tips, message }` 或 `{ state: "none" }` / `{ state: "expired" }` |
| DELETE | `/api/v1/cast/qr` | 管理员 | 放弃当前扫码会话 → `{ ok: true }` |
| POST | `/api/v1/cast/qr/poll` | 管理员 | 扫码状态长轮询（对小米 `lp` 挂起最多约 15 秒）→ `{ state: "pending" }` 或 `{ state: "ok" }`（手机上确认后自动换 passToken→micoapi serviceToken、保存会话、自动挑选音箱、`loginMode="qr"`）或 `{ state: "expired", message }`；云端异常 502 |
| GET | `/api/v1/cast/devices` | 管理员 | 米家账号下的小爱音箱 → `{ devices: [{ deviceId, name, alias, model, hardware, miotDid, presence, ip }] }`（云端失败 502） |
| POST | `/api/v1/cast/device` | 管理员 | body `{ deviceId }` 选择目标音箱（必须在设备列表里）→ `{ device }` |
| POST | `/api/v1/cast/config` | 管理员 | body `{ castBase }` 音箱访问本服务的地址覆盖（如 `http://192.168.5.6:58300`，空串=自动）→ `{ castBaseOverride, castBase }` |
| POST | `/api/v1/cast/queue` | 登录（`castAllowed=true`） | **1.0.11 服务端托管流转队列**：body `{ trackIds: [...], index, currentTrackId?, mode?: "list"\|"one"\|"shuffle", playNow?: boolean（默认 true） }`（队列非空、上限 10000 首，空队列 400）。`playNow=true` 立即推 `trackIds[index]` 并开启服务端后台自动连播，成功 → `{ ok:true, url, format, transcode, deviceName, lastCast, status, queue }`（本机应暂停并交给服务端）；`playNow=false` 只同步队列 / 模式（按 `currentTrackId` 对齐 `index`，`active` 继承原队列）不推流 → `{ ok:true, queue }`。音箱被其他用户占用返回 409 |
| GET | `/api/v1/cast/queue` | 登录（`castAllowed=true`） | 查询托管队列 → `{ queue: CastQueue \| null }`；`CastQueue = { trackIds, index, mode, userId, userName, active, updatedAt }` |
| DELETE | `/api/v1/cast/queue` | 登录（`castAllowed=true`；占用者本人或管理员） | 清除托管队列并停止服务端自动切歌（**不暂停音箱当前播放**）→ `{ ok:true }`；被其他用户占用返回 403 |
| POST | `/api/v1/cast/play` | 登录 | body `{ trackId, dryRun? }`：**被其他用户占用时返回 409**（`小爱音箱正由「昵称」推送中…`），`dryRun` 不受占用限制。规划格式（mp3/flac/m4a(AAC) 直通；ALAC/APE/WAV→FLAC；其余→MP3 192k，ffmpeg 转码并缓存到 `data_dir/cast_cache/`）、签发拉流令牌并推流给音箱 → `{ ok, url, format, transcode, deviceName, lastCast, status }`（`lastCast.fetchedAt` 初始为 0，等音箱来拉流）；`dryRun: true` 仅准备转码与地址返回 `{ dryRun, url, token, format, transcode }`（不访问音箱，便于自测） |
| POST | `/api/v1/cast/pause` | 登录（仅占用者/管理员） | 暂停音箱 → `{ status }`；被他人占用 → 403。真机容错（对齐 trackferry）：① 发 pause → 350ms 后已非播放中 → 成功；② 仍报播放但位置「先动过、随后 800ms 不动」→ 记 `softPaused` 并回报已暂停；③ 两次都不听话 → 连发 pause+stop 把流停掉并记 `halted` + `pausedMs`（live 仍回报已暂停） |
| POST | `/api/v1/cast/resume` | 登录（仅占用者/管理员） | 继续播放最近流转的曲目 → `{ status }`。正常暂停发 `player_play_operation("play")` 并**隔 1.1 秒再探测一次位置是否前进**（`p2 > p1` 或超过 `pausedMs` 才算真的继续；不回报位置的型号只信状态）；`halted`（已停流）、play 未生效、或状态报播放但位置冻结（软暂停后忽略 play）时：先停旧流，再按暂停位置重推 `…?from=<pausedMs>` 的续播片段并记 `offsetMs`；恢复后把 `startedAt` 重设为「现在 - 恢复位置」，避免长暂停后误判播完；刚重推时若探测到旧流残留的绝对位置会按经过时间估算 |
| POST | `/api/v1/cast/stop` | 登录（仅占用者/管理员） | 停止（`pause` + `stop` 连发两轮，兼容部分型号）、清空最近流转与托管队列（1.0.11）并**释放占用** → `{ status }`；占用者调用 = 取消推送，管理员调用 = 强制结束他人占用；被他人占用且非管理员 → 403 |
| POST | `/api/v1/cast/volume` | 登录（仅占用者/管理员） | body `{ volume: 0-100 }` → `{ volume }`（返回请求值；真机实际会落到该型号下限，可看 live 回报或 `volumeFloor`）；被他人占用 → 403 |
| GET | `/api/v1/cast/audio/{token}` | 公开（token 即凭证） | 音箱拉流地址：随机 64 位十六进制令牌（12h 有效），返回音频字节流，支持 `Range`；直通读原文件，转码读 `cast_cache` 缓存（缓存丢失时按需补转）；服务端校验文件位于当前音乐目录或 `cast_cache` 内。带 `?from=<毫秒>` 时返回从该偏移起的续播片段（mp3/flac 流拷贝；m4a 等转 MP3 192k；无损源转 FLAC），缓存在 `cast_cache/resume_*`；1.0.9 起首次请求会把 `lastCast.fetchedAt` 与媒体表按 token 的取流时刻记为当前服务端时间（推流/重推后只记第一次；推流指令在途时来取也能记到） |

**小爱音箱占用锁（0.2.4 起）**：同一时间只允许一个用户使用小爱音箱。`/cast/play` 成功后调用者成为占用者；占用期间其他登录用户的推送返回 409、控制接口返回 403，`/cast/status` 的 `castLock` 给出占用者昵称与 `mine / canForce`。占用者页面在流转模式下约每秒轮询 `/cast/live`（即心跳）；释放条件：占用者调用 `/cast/stop` 取消、退出登录、管理员强制结束（管理员调用 `/cast/stop`）、占用者账号被删除，或心跳超过 90 秒未更新且当前曲预计结束 + 60 秒宽限已过；此外其他用户尝试推送时若发现占用者心跳已过期，会实时探测音箱，确认已不在播放/暂停我们的流则自动回收占用。

**服务端托管流转队列（1.0.11 起）**：队列只在流转时存在（`/cast/stop`、释放占用、管理员强停均会清空），非流转的本机播放队列仍由客户端本地管理。队列持久化到 `data_dir/cast-queue.json`，服务端重启后自动恢复监督。后台监督循环在无活跃队列时每 2s 纯内存检查（不访问小米云），有活跃队列时每 1.2s 探测音箱并用与客户端相同的「可冻结歌曲时钟」判定播完（含墙上时钟最多领先实测位置 1.5s 的近尾保护）自动推下一首，同时刷新占用者心跳 `last_seen_ms`；自然播完按 token 20s 去重、动作间隔 ≥3s；**音箱被其它音频占用只把 `queue.active` 置 `false` 并停止自动连播，绝不抢占音箱**；普通推流失败退避 15s。旧版客户端仍走 `/cast/play` + 本地时钟切歌，完全兼容；新版客户端连旧版服务端（`/cast/queue` 404）仅在 `playNow=true` 时回退 `/cast/play` 本地托管模式。

补充：`QN_XIAOMI_ACCOUNT_BASE` / `QN_XIAOMI_API_BASE` 环境变量可覆盖小米账号 / Mina API 地址（默认 `https://account.xiaomi.com`、`https://api2.mina.mi.com`），用于对接模拟云端联调。

## 6. 与旧飞牛音乐接口（`FnMusicApi`）的对应（历史对照）

> TV 兼容版（`tv-app-legacy`）已迁移到生态版 `/api/v1/*`（共用 `qn-client`），不再调用下表左侧的旧接口；本节仅保留字段 / 语义对照，供排查旧版本或做其它客户端适配时参考

| 青柠现有调用 | 青柠对应 | 备注 |
| --- | --- | --- |
| `POST /user/password-login` → `userToken` | `POST /api/v1/auth/login` → `data.token` | 返回结构不同，需在 provider 里映射 |
| `Cookie: music-token` | `Authorization: Bearer` 或 Cookie `qn_token` | 新 token 机制 |
| `GET /track/list` | `GET /api/v1/tracks?page=&size=&sort=createdAt,desc` | 字段基本对齐（`Track` DTO 见上） |
| `GET /lyric/list?trackGUID=` | `GET /api/v1/lyrics/{id}` → `content` / `source` | 本地同名 `.lrc` 优先；缺失时服务端自动用 QQ 音乐 / 网易云公开接口匹配并缓存（`source` 标明来源） |
| `GET /favorite-track/list`、`create`/`delete` | `GET/POST/DELETE /api/v1/favorites…` | — |
| `GET /play-history/list` | `GET /api/v1/history`、`POST /api/v1/history/{id}` | 青柠带真实播放时间 |
| `GET /track/stream?guid=` | `GET /api/v1/stream/{id}` | 同样支持 Range |
| `POST /track/transcode` + HLS + heartbeat/quit | `GET /api/v1/transcode/{id}?codec=&bitrate=` | **语义不同**：青柠当前是 progressive（无 HLS/心跳）。客户端要么改走该直链（ExoPlayer 直接播、`start` 参数 seek），要么后续服务端补 HLS 会话实现 |
| `GET /static/cover?coverId=&size=` | `GET /api/v1/cover/{coverId}?size=` | 封面 id 体系不同，需走 `Track.coverUri` |
| 专辑/歌手列表 | `/api/v1/albums`、`/api/v1/artists` | — |

## 7. 尚未实现（明确边界）

- HLS 转码会话（`heartbeat`/`quit`）；当前先走 progressive。
- 搜索：已支持中文子串、拼音全拼、首字母（0.3.6）；暂不做模糊纠错 / 同音字纠错 / FTS5 分词排序。
- `clients.json` 目前由管理员手动维护（服务端只读不写）；常规发版由 GitHub Release `versions.json` 自动兜底，`clients.json` 仅保留给管理员按需覆盖（离线源 / 强制更新 / 灰度渠道）。

## 8. 网络发现与多地址选路（0.3.0 起）

> 完整设计（客户端选路算法、防抖、Android 重探时机、场景推演）见 [`docs/NETWORK.md`](NETWORK.md)。

| 方法 | 路径 | 鉴权 | 说明 |
| --- | --- | --- | --- |
| GET | `/api/v1/ping` | 公开 | 极简探针，`Cache-Control: no-store` → `{ ok: true, serverId, ts }`（约 76 字节）。客户端用它测往返时延并核对 serverId；带 CORS `*` |
| GET | `/api/v1/network` | 公开 | `{ serverId, name, version, protocol: 1, tls, port, discoverPort, endpoints: [{ id, kind: "lan"\|"wan", url, label }], ping: "/api/v1/ping", features, ts }`。`endpoints` 为 LAN 端点在前、公网端点在后；`discoverPort=0` 表示发现关闭 |
| GET | `/api/v1/network/settings` | 登录 | `{ name, customName, defaultName, publicUrl, customPublicUrl, defaultPublicUrl, learnedPublicUrl, learnedSeenAt, learnedHistory, discover, discoverPort, externalAccess, serverId }`；`learnedHistory` 为最近成功连接过的公网地址（最新在前、最多 5 条，仅登录可见）；`externalAccess` 为「外网访问」开关状态（默认 `false`） |
| PUT | `/api/v1/network/settings` | 管理员 | body `{ name?, publicUrl?, discover?, externalAccess? }`：显示名（≤40 字）、手动公网地址（`http(s)://host[:port]`，自动去尾斜杠/补协议，空串=回落到启动参数→自动学习值，带路径 400）、局域网发现开关、**外网访问开关**（设置页展示；默认 `false`）。`externalAccess=false` 时服务只监听 `127.0.0.1` 与局域网私有地址（不监听 `0.0.0.0`/`[::]`，非局域网来源 TCP 连接直接断开），`true` 时按 `--bind` 监听（默认 `[::]` 双栈）；切换即时重绑监听、无需重启，失败回滚并返回 500。写 `data/net.json` 立即生效。界面只暴露 `externalAccess`（显示名 / 公网地址仍为高级覆盖，界面不展示） |

- **serverId**：`data/server_id`（首次启动生成的 32 位十六进制），同一份数据目录重启不变；客户端按它判断 LAN 与 WAN 是否为同一台服务端。
- **UDP 局域网发现**：服务端监听 UDP `58309`（`--discover-port`，0 关闭；设置页 `discover=false` 时只静默应答）。客户端发送 `QN_DISCOVER_V1`（单播或 `255.255.255.255` 广播），服务端单播回 `{ qn: 1, type: "reply", ...同 /api/v1/network 字段 }`，≤1200 字节。
- **公网地址自动学习（0.3.1，0.3.3 增强换域名）**：任何已鉴权请求（登录成功 / 有效 token，含普通用户，含带 token 的 `/api/v1/network`）会把请求 `Host` 头 + 连接协议（TLS 由连接层注入 `x-qn-tls`，客户端伪造无效）作为公网端点候选写入 `data/net.json` 的 `observedUrl`；`observedSeenAt` 为最近一次确认可连通的时间（同一地址重复访问写盘节流 5 分钟）；换域名时新地址立即成为 `observedUrl`，旧地址进入 `observedHistory`（最新在前、去重、最多 5 条，不对外公布）。仅接受公网可见主机：排除 localhost、私网/回环/链路本地/CGNAT IP、无点主机名、`.local/.lan/.home/.internal/.arpa` 后缀；同一主机 https 不被 http 降级、已有域名不被裸 IP 覆盖；未登录请求不参与。生效顺序：手动 `publicUrl` > `--public-url` > `observedUrl`。Web 设置页不展示网络信息（0.3.2 起移除「网络与访问」卡片），调试请看 `GET /api/v1/network`（公开返回不含历史）。
- **CORS**：所有 `/api/*` 响应带 `Access-Control-Allow-Origin: *`、允许 `Authorization, Content-Type, Range, If-None-Match`、暴露 `Content-Length, Content-Range, Accept-Ranges, ETag`；`OPTIONS` 预检返回 204。跨地址请求请用 `Authorization: Bearer`（Cookie 绑定主机名，换地址会失效）。
- **启动参数**：`--public-url`（`QN_PUBLIC_URL`）、`--server-name`（`QN_SERVER_NAME`）、`--discover-port`（`QN_DISCOVER_PORT`，默认 58309）。
- **设置页**：管理员设置页新增「网络与访问」卡片（serverId、显示名、公网地址、局域网发现开关、当前公布地址列表）。
