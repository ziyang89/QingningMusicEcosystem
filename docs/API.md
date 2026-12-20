# 青柠音乐 API v1 契约

> 面向：青柠音乐 4 端客户端适配（P4）、小爱点歌台适配（P3）、第三方脚本。
> 基地址：`http(s)://<host>:58300`；除 `/api/v1/health` 与 `/api/v1/auth/login` 外均需登录。

## 0. 约定

- 响应统一信封：`{ "code": 0, "msg": "ok", "data": <payload> }`；失败时 `code != 0` 且 HTTP 状态码为 400/401/403/404/416/500。
- 错误码：`40000` 参数错误 · `40100` 未登录/登录失效 · `40300` 无权限 · `40400` 不存在 · `50000` 内部错误。
- 鉴权三选一（`AuthUser` 提取器）：
  1. `Authorization: Bearer <token>`
  2. `Cookie: qn_token=<token>`（登录响应自动 `Set-Cookie`，`HttpOnly; SameSite=Lax; Max-Age=1年`）
  3. 查询参数 `?token=<token>`（给 `<audio>`/`<img>` 等不能带头部的场景）
- 二进制接口（`stream` / `transcode` / `cover`）成功时直接返回字节流，不套信封；失败仍是 JSON 信封。
- 媒体路径返回**相对路径**（如 `/api/v1/stream/<id>`）；客户端自行拼上服务端 base。

## 1. 系统与鉴权

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| GET | `/api/v1/health` | 公开。`{ name, version, time, musicDirs, transcode, onlineMeta }`（`onlineMeta` = 是否开启歌词/封面在线补全；`musicDirs` 仅登录后返回，未登录为空数组） |
| POST | `/api/v1/auth/login` | body `{ username, password, deviceId? }` → `data: { token, user: { id, username, displayName, avatar, isAdmin, isOwner } }` + `Set-Cookie: qn_token` |
| POST | `/api/v1/auth/logout` | 删除当前 token 会话并清 Cookie |
| GET | `/api/v1/me` | `{ user: {...}, favoriteCount }` |
| POST | `/api/v1/me/profile` | 登录 | 改自己的资料：body `{ displayName?, avatar? }`。`displayName` 最多 24 字符（空串=显示用户名）；`avatar` 为前端裁成 160×160 后的 `data:image/(png\|jpeg\|webp);base64,...`（≤ 约 300KB，空串=用昵称首字渐变头像）→ `{ user }` |
| GET | `/api/v1/users` | 管理员 | 账号列表（最高权限管理员排第一）→ `{ users: [{ id, username, displayName, avatar, isAdmin, isOwner, createdAt, favoriteCount, playCount, lastSeenAt }], total }`（非管理员 403）。`isOwner=true` 的账号是最早创建的最高权限管理员 |
| POST | `/api/v1/users` | 管理员 | 新增账号：body `{ username, password, displayName?, isAdmin? }`；用户名 2–24 位无空格/特殊符号、唯一；密码 6–64 位 → `{ user }`。`isAdmin=true` 只有最高权限管理员可传（其他人 403） |
| POST | `/api/v1/users/{id}/password` | 管理员 | 重置指定账号密码：body `{ password }`；重置后该账号已有登录会话全部失效（重置自己时保留当前会话）→ `{ ok, user }`。最高权限管理员不能被其他管理员重置（403）；后设置的管理员只能由最高权限管理员重置（403） |
| POST | `/api/v1/users/{id}/role` | 管理员 | 设置/取消管理员：body `{ isAdmin }`；**仅最高权限管理员可调用**（其他人 403）；最高权限管理员的角色不可更改（400）；不能改自己，不能取消最后一个管理员 → `{ user }` |
| DELETE | `/api/v1/users/{id}` | 管理员 | 删除（注销）账号：同时清除其登录会话、收藏与播放记录；曲库文件与其他账号数据不受影响 → `{ deleted }`。**最高权限管理员不能被任何人删除/注销（400）**；任何人都不能删除当前登录的自己（400）；后设置的管理员只能由最高权限管理员删除（其他人 403） |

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
| GET | `/api/v1/tracks` | `page`(1) `size`(100, ≤5000) `sort`=`createdAt,desc`\|`plays,desc`（按全库播放次数倒序，同次数按入库时间倒序）\|`title,asc`\|`artist,asc`\|`album,asc`\|`random`；可选 `favorite=1`、`artistId`、`albumId` | `{ total, page, size, list: Track[] }`（只含未缺失曲目） |
| GET | `/api/v1/tracks/{id}` | — | `Track` |
| GET | `/api/v1/albums` | `page` `size` | `{ total, page, size, list: Album[] }`，按最近入库排序 |
| GET | `/api/v1/albums/{id}` | — | `{ album: Album, tracks: Track[] }`（按 disc、trackNo 排序） |
| GET | `/api/v1/artists` | — | `Artist[]`，按曲目数降序：`{ id, name, trackCount, albumCount, avatarId?, avatarUri? }`（`avatarId` 指向 `/api/v1/cover/{id}`；有缺头像的艺术家时会触发后台自动获取）。**合唱曲目已拆分为独立艺术家**（`track_artists` 多对多：`张学友/周慧敏` 分别计入张学友与周慧敏，歌曲 `artist` 仍返回原文） |
| GET | `/api/v1/artists/{id}` | — | `Artist`（单个艺术家详情，含头像字段） |
| GET | `/api/v1/artists/{id}/tracks` | — | 同 `/tracks`（该艺术家参与的全部曲目，含合唱，按专辑排序） |
| GET | `/api/v1/search` | `q` `limit`(50, ≤200) | `{ tracks: Track[], albums: Album[], artists: Artist[] }`；多关键词空格分隔（AND），匹配标题/歌手/专辑/歌名，整串命中标题优先；中文子串可用 |

`Album`：`{ id, name, artist, artistId, year, coverId, coverUri, trackCount, durationMs }`

## 3. 媒体

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| GET | `/api/v1/stream/{id}` | 原始音频流。支持 `Range: bytes=start-end`（206）、`bytes=start-`、`bytes=-suffix`、越界 416；`Accept-Ranges: bytes`；`Content-Type` 按扩展名 |
| GET | `/api/v1/transcode/{id}` | 服务端转码，`codec=mp3`（32–320，默认 320）\| `flac` \| `aac`（默认 256）\| `opus`（默认 128），可选 `bitrate`、`start`（秒）。progressive 流，`Accept-Ranges: none`；未启用返回 501（`50100`） |
| GET | `/api/v1/cover/{coverId}` | `size` 省略/0 = 原图；`size>=64` 返回懒生成的 JPEG 缩略图（≤1600）；`Cache-Control: immutable`。`coverId` 为 16 位十六进制内容哈希 |
| GET | `/api/v1/lyrics/{id}` | `{ content, source }`：`source` = `local`（同目录同名 `.lrc`）\| `qq` \| `netease`（在线获取并缓存到 `data_dir/lyrics/<trackId>.lrc`）\| `""`（没有）。本地 `.lrc` 最优先；其次在线缓存；开启在线补全且这首歌还没尝试过时，实时按「歌名 + 歌手」匹配 QQ 音乐 / 网易云公开接口抓取 |
| POST | `/api/v1/tracks/{id}/enrich` | 登录 | 单曲按需补全（封面 + 歌词）：缺封面时联网匹配并写入曲库，返回 `{ coverAdded, lyricAdded, coverId, coverUri, hasLyric }`（已确认没有的不会重复请求） |

## 4. 收藏 / 历史

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| GET | `/api/v1/favorites` | `page` `size` → `{ total, page, size, list: Track[] }`（`isFavorite=true`） |
| POST | `/api/v1/favorites/{trackId}` | 收藏（幂等） |
| DELETE | `/api/v1/favorites/{trackId}` | 取消收藏 |
| GET | `/api/v1/history` | `limit`(50) → `{ list: Track[] }` 按最近播放去重排序 |
| POST | `/api/v1/history/{trackId}` | 记录一次播放 |

## 5. 曲库任务

| 方法 | 路径 | 权限 | 说明 |
| --- | --- | --- | --- |
| POST | `/api/v1/library/scan` | 管理员 | 启动后台扫描（已在扫描则 `started=false`）→ `{ started, status }` |
| POST | `/api/v1/library/scan/cancel` | 管理员 | 请求停止正在进行的扫描（扫描线程在下一个检查点中止，状态变 `cancelled`）→ `{ cancelled, status }` |
| GET | `/api/v1/library/status` | 登录 | `ScanStatus`：`state`(idle/scanning/done/failed/cancelled)、`startedAt`、`finishedAt`、`roots`、`totalFound`（遍历阶段实时增长）、`toParse`（本轮待解析数）、`processed`（解析阶段实时增长）、`stage`（walk/parse/write，结束后为空）、`current`（当前处理文件名）、`added`、`updated`、`moved`、`skipped`、`missing`、`errors`、`message` |
| GET | `/api/v1/library/dirs` | 登录 | 当前生效的音乐目录 → `{ dirs: [{ path, exists }] }`（初始目录 + 设置页添加 − 设置页移除） |
| POST | `/api/v1/library/dirs` | 管理员 | body `{ path }`；校验绝对路径 / 存在 / 可读 / 不重复，写入 `data_dir/settings.json` 后立即生效并自动重扫（无需重启）→ `{ dirs: string[], scanStarted }` |
| POST | `/api/v1/library/dirs/remove` | 管理员 | body `{ path }`；把目录移出曲库（初始目录记入 disabled），其下曲目标记 missing（不删收藏/历史），自动重扫 → `{ dirs: string[], scanStarted }` |
| GET | `/api/v1/library/enrich/status` | 登录 | 歌词/封面在线补全状态 → `{ enabled, state(idle/running/done/failed/cancelled), total, done, covers, lyrics, avatars, current, startedAt, finishedAt, message }`（用户主动取消 → `cancelled`）（`avatars` = 自动获取到的艺术家头像数） |
| POST | `/api/v1/library/enrich/start` | 管理员 | 启动后台在线补全（未开启 / 正在运行 / 曲库为空时 `started=false`）→ `{ started, status, enabled }` |
| POST | `/api/v1/library/enrich/cancel` | 管理员 | 请求停止在线补全 → `{ cancelled, status }` |
| POST | `/api/v1/library/enrich/config` | 管理员 | body `{ enabled }`；开关「自动获取歌词、封面与头像」（写入 `data_dir/settings.json` 的 `onlineMeta`），开启时自动启动一轮补全 → `{ enabled, started, status }` |
| GET | `/api/v1/library/stats` | 登录 | `{ tracks, albums, artists, durationMs, sizeBytes, formats: [{ format, count, sizeBytes }] }`（不含缺失；`formats` 按首数降序，前端用来画「音质分布」与「本地曲库占用」） |

## 6. 与青柠客户端现有 `FnMusicApi` 的对应（P4 适配参考）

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
- 歌单 CRUD、多用户/权限细分、密码修改、在线歌词/封面刮削、删歌与写标签、搜索拼音/首字母（当前为子串 LIKE）。
- 推荐算法接口（当前客户端本地 For You 可继续用客户端数据；后续可下沉到服务端）。
