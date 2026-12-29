package com.qingning.eco.client

import kotlinx.serialization.Serializable

/**
 * 曲目（青柠音乐服务端 `/api/v1/tracks` 的模型）。
 *
 * 字段与各端界面 / 播放器 / 缓存使用的 Track 同名同义（各端以 typealias 直接复用本类型）。
 */
@Serializable
data class Track(
    val id: String,
    val title: String = "未知曲目",
    val artist: String = "未知歌手",
    val album: String = "未知专辑",
    val albumId: String = "",
    val durationMs: Long = 0L,
    /** 封面配色索引（无封面时的占位色） */
    val palette: Int = 0,
    val coverUri: String? = null,
    val streamUri: String? = null,
    val format: String = "",
    /** 曲风（取 genres[0] / genre）；为空时推荐算法只靠歌手 */
    val genre: String = "",
    /** 小写 codec 原值（flac / alac / dsd_lsbf_planar / mp3 ...）；转码策略与「高风险格式」识别靠它 */
    val codec: String = "",
    val bitrateBps: Int = 0,
    val sampleRateHz: Int = 0,
    val channels: Int = 0,
    val bitDepth: Int = 0,
    val sizeBytes: Long = 0L,
    val trackNo: Int = 0,
    val year: Int = 0,
    /** 入库时间（Unix 秒） */
    val createdAt: Long = 0L,
    val isFavorite: Boolean = false,
)

@Serializable
data class Album(
    val id: String,
    val name: String,
    val artist: String = "",
    val artistId: String? = null,
    val year: Int = 0,
    val coverId: String? = null,
    val coverUri: String? = null,
    val trackCount: Int = 0,
    val durationMs: Long = 0L,
)

@Serializable
data class Artist(
    val id: String,
    val name: String,
    val trackCount: Int = 0,
    val albumCount: Int = 0,
    val avatarId: String? = null,
    val avatarUri: String? = null,
)

/** 服务端公布的一个端点（`kind` = "lan" | "wan"） */
@Serializable
data class Endpoint(
    val id: String = "",
    val kind: String = "wan",
    val url: String,
    val label: String = "",
)

/** `GET /api/v1/network` 的响应模型 */
@Serializable
data class ServerInfo(
    val serverId: String = "",
    val name: String = "",
    val version: String = "",
    val protocol: Int = 1,
    val tls: Boolean = false,
    val port: Int = 58300,
    val discoverPort: Int = 0,
    val endpoints: List<Endpoint> = emptyList(),
    val ping: String = "/api/v1/ping",
    val features: List<String> = emptyList(),
)

@Serializable
data class SearchTotal(val tracks: Int = 0, val albums: Int = 0, val artists: Int = 0)

@Serializable
data class SearchResult(
    val tracks: List<Track> = emptyList(),
    val albums: List<Album> = emptyList(),
    val artists: List<Artist> = emptyList(),
    val total: SearchTotal = SearchTotal(),
)

@Serializable
data class TrackPage(
    val total: Int = 0,
    val page: Int = 1,
    val size: Int = 0,
    val list: List<Track> = emptyList(),
)

// ---------------------------------------------------------------- 歌单 / 播放进度 / 账号安全（服务端 0.3.10）

/** 歌单摘要（`GET /api/v1/playlists` 列表项；创建 / 更新 / 重排也返回它） */
@Serializable
data class Playlist(
    val id: String,
    val name: String = "",
    val description: String = "",
    val trackCount: Int = 0,
    val coverTrackId: String? = null,
    /** 歌单第一首有封面的歌的封面地址（已转虚拟媒体域名）；没有为 null */
    val coverUri: String? = null,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
)

/** 歌单详情（`GET /api/v1/playlists/{id}`：歌单字段 + 曲目列表） */
@Serializable
data class PlaylistDetail(
    val id: String,
    val name: String = "",
    val description: String = "",
    val trackCount: Int = 0,
    val coverTrackId: String? = null,
    val coverUri: String? = null,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
    val tracks: List<Track> = emptyList(),
)

/** 与服务端一致的封面配色索引（0..7） */
fun paletteOf(key: String): Int {
    val h = key.hashCode()
    return ((h % 8) + 8) % 8
}

// ---------------------------------------------------------------- 小爱音箱流转（服务端代理米家音箱）

/** 小爱音箱占用锁（`/api/v1/cast/status` 的 castLock）：同一时间只允许一个用户推流 */
@Serializable
data class CastLock(
    val busy: Boolean = false,
    val mine: Boolean = false,
    val name: String = "",
    val sinceMs: Long = 0L,
    val canForce: Boolean = false,
)

/** 最近一次流转记录（lastCast） */
@Serializable
data class CastLast(
    val trackId: String = "",
    val title: String = "",
    val artist: String = "",
    val format: String = "",
    val token: String = "",
    val url: String = "",
    /** 推流时间（毫秒时间戳） */
    val startedAt: Long = 0L,
    val durationMs: Long = 0L,
    /** 暂停时音箱不听话已停流（恢复由服务端按 pausedMs 重推续播片段） */
    val halted: Boolean = false,
    val softPaused: Boolean = false,
    val pausedMs: Long = 0L,
    val offsetMs: Long = 0L,
    /** 音箱第一次来拉本次流的时刻（毫秒时间戳；推流 / 重推后只记第一次） */
    val fetchedAt: Long = 0L,
)

/** 音箱实时播放状态（status 0 停 / 1 播 / 2 暂停 / 3 空闲） */
@Serializable
data class CastStatusInfo(
    val status: Int = 0,
    val playing: Boolean = false,
    val volume: Int = -1,
    val audioId: String = "",
    val isOurs: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
)

/** `GET /api/v1/cast/status`：本地快照（不访问小米云端） */
/** 服务端托管的流转队列信息（1.0.11+；旧服务端不返回该字段时为 null） */
@Serializable
data class CastQueueInfo(
    val trackIds: List<String> = emptyList(),
    val index: Int = 0,
    val mode: String = "list",
    val userId: String = "",
    val userName: String = "",
    val active: Boolean = false,
)

@Serializable
data class CastState(
    val configured: Boolean = false,
    val loggedIn: Boolean = false,
    val loginMode: String = "",
    val account: String = "",
    val deviceId: String = "",
    val deviceName: String = "",
    val deviceModel: String = "",
    val volumeFloor: Int = 12,
    val castBaseOverride: String = "",
    val castBase: String = "",
    val lastCast: CastLast? = null,
    val status: CastStatusInfo? = null,
    val castLock: CastLock = CastLock(),
    /** 当前账号是否被允许流转到小爱音箱（管理员可在网页端账号管理按账号关闭；旧服务端没有此字段时默认 true） */
    val castAllowed: Boolean = true,
    val queue: CastQueueInfo? = null,
)

/** `GET /api/v1/cast/live`：实时探测音箱 */
@Serializable
data class CastLive(
    val status: CastStatusInfo = CastStatusInfo(),
    val lastCast: CastLast? = null,
    /** 服务端当前毫秒时间戳：客户端用它做时间基准推进流转歌曲时钟，避免依赖本机时钟 */
    val serverNow: Long = 0L,
    val queue: CastQueueInfo? = null,
)

/** `POST /api/v1/cast/play` 的返回 */
@Serializable
data class CastPushResult(
    val ok: Boolean = false,
    val url: String = "",
    val format: String = "",
    val transcode: Boolean = false,
    val deviceName: String = "",
    val lastCast: CastLast? = null,
    val status: CastStatusInfo? = null,
    val queue: CastQueueInfo? = null,
)

// ---------------------------------------------------------------- 扫码登录（服务端 0.3.12）

/** `POST /api/v1/auth/qr`：未登录端生成的一次性登录码；`qr` 即二维码内容 `qingning://login?code=…` */
@Serializable
data class QrLoginCreate(
    val code: String = "",
    val qr: String = "",
    val expiresAt: Long = 0L,
    val expiresIn: Int = 0,
    val device: String = "",
    val kind: String = "",
)

@Serializable
data class QrLoginApprover(val username: String = "")

/** 手机端 `POST /api/v1/auth/qr/{code}/scan` 的返回：发起端设备信息（device/kind/ip），用于确认授权 */
@Serializable
data class QrLoginScan(
    val status: String = "",
    val kind: String = "",
    val device: String = "",
    val ip: String = "",
    val expiresAt: Long = 0L,
    val expiresIn: Int = 0,
    val approver: QrLoginApprover? = null,
)

/** 手机端 `approve` / `deny` 的返回 */
@Serializable
data class QrLoginAction(
    val status: String = "",
    val device: String = "",
    val kind: String = "",
)

/** 未登录端 `GET /api/v1/auth/qr/{code}` 轮询结果：`approved` 时一次性带会话 [token] 与被授权用户 [username]（随后登录码销毁） */
@Serializable
data class QrLoginPoll(
    val status: String = "",
    val token: String = "",
    val device: String = "",
    val kind: String = "",
    val expiresAt: Long = 0L,
    val expiresIn: Int = 0,
    val approver: QrLoginApprover? = null,
    /** `approved` 时服务端返回的 user.username（发起端存为会话账号显示名） */
    val username: String = "",
)

/** 单曲按需补全（`POST /api/v1/tracks/{id}/enrich`）的结果：服务端在线匹配封面 / 歌词后的最新状态 */
data class TrackEnrich(
    val coverAdded: Boolean = false,
    val lyricAdded: Boolean = false,
    val coverId: String? = null,
    /** 封面地址（虚拟媒体域名，经 QnHttp.api 拦截器改写并附带 Bearer） */
    val coverUri: String? = null,
    val hasLyric: Boolean = false,
)
