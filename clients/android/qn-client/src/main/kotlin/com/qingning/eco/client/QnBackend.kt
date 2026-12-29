package com.qingning.eco.client

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * 青柠音乐服务端（`/api/v1`）后端。
 *
 *  - 选路：交给 [QnRouter]（`/api/v1/ping` 并行探测、serverId 校验、评分与防抖、UDP 发现、`/api/v1/network` 端点展开）；
 *  - 请求：`GET` 网络层失败时自动重选端点并重试一次；业务失败抛 [QnException]（见 [ErrorMapper]）；
 *  - 媒体：`streamUri / coverUri / 转码地址` 用虚拟媒体域名，由 [QnHttp.api] 拦截器改写并附带 Bearer token；
 *  - 转码：`/api/v1/transcode/{id}?codec=&bitrate=` progressive 直链，档位由 [TranscodePolicy] 决定。
 */
class QnBackend(
    val router: QnRouter = QnRouter(),
    raw: OkHttpClient = QnHttp.raw(),
) : MusicBackend {

    override val id: String = "qn"
    override val label: String = "青柠音乐"

    private val auth = AuthState()
    private val api: OkHttpClient = QnHttp.api(auth, raw)

    /** 每首曲目当前选定的转码档位；没选过默认 mp3 320 */
    private val transcodeTiers = ConcurrentHashMap<String, TranscodeTier>()

    override val host: String get() = router.baseUrl

    override val isReady: Boolean get() = router.baseUrl.isNotBlank() && auth.token != null

    /** 当前 token（会话持久化用） */
    val token: String? get() = auth.token

    /** 服务端标识（32 位十六进制；同一份数据目录重启不变） */
    val serverId: String get() = router.serverId

    /** 服务端显示名（青柠音乐 / 用户自定义） */
    val serverName: String get() = router.serverName

    val endpoints: List<Endpoint> get() = router.endpoints

    /** 端点 / 会话变化回调（上层用它持久化 [SessionStore]；创建 [QnRouter] 时的 onPersist 也会触发） */
    var onPersist: (() -> Unit)? = null

    // ---------------------------------------------------------------- 会话

    override fun normalizeHost(input: String): String = candidateBase(input)

    override fun configure(host: String, token: String?) {
        val h = normalizeHost(host)
        if (h.isNotBlank()) router.bind(h)
        auth.token = token
        auth.mediaBase = router.baseUrl
    }

    override fun clearToken() {
        auth.token = null
    }

    /** 恢复上次会话：serverId / 显示名 / 端点列表 / 上次端点 / token */
    fun restoreSession(serverId: String, name: String, endpoints: List<Endpoint>, currentUrl: String?, token: String?) {
        router.restore(serverId, name, endpoints, currentUrl, token)
        auth.token = token
        auth.mediaBase = router.baseUrl
    }

    // ---------------------------------------------------------------- 登录

    override suspend fun login(user: String, password: String, deviceId: String): String = withContext(Dispatchers.IO) {
        val base = router.baseUrl.ifBlank { throw QnException(ErrorKind.BadRequest, 0, 0, "请填写服务器地址") }
        val body = buildJsonObject {
            put("username", user)
            put("password", password)
            put("deviceId", deviceId)
        }.toString().toRequestBody(JSON_TYPE)
        val req = Request.Builder().url("$base/api/v1/auth/login").post(body).build()
        val (status, text) = try {
            QnHttp.raw().newCall(req).execute().use { it.code to it.body?.string().orEmpty() }
        } catch (e: IOException) {
            throw ErrorMapper.fromNetwork(e)
        }
        val env = parseObjectOrNull(text)
            ?: throw QnException(ErrorKind.Unknown, status, 0, "登录返回异常（服务器不是青柠音乐服务端？）")
        val code = env.int("code") ?: -1
        if (code != 0) throw ErrorMapper.fromHttp(status, code, env.str("msg").ifBlank { "登录失败（$code）" })
        val t = env.obj("data")?.str("token").orEmpty()
        if (t.isBlank()) throw QnException(ErrorKind.Unknown, status, 0, "登录响应缺少 token")
        // 登录成功：先拉服务端信息（serverId + 全部端点）——若换了一台服务端会触发 onServerChanged（丢弃旧 token），
        // 所以新 token 在刷新网络之后再写入，避免刚登录的 token 被误清；随后并行探测选最快端点
        router.refreshNetwork(base)
        auth.token = t
        auth.mediaBase = router.baseUrl.ifBlank { base }
        router.pickBest(force = true)
        if (router.baseUrl.isNotBlank()) auth.mediaBase = router.baseUrl
        onPersist?.invoke()
        t
    }

    /**
     * 扫码登录接管会话：发起端（TV / 平板 / 车机 / 桌面端）轮询拿到服务端签发的一次性会话 token 后调用，
     * 收尾步骤与 [login] 一致（拉 `/api/v1/network` 端点 → 写入新 token → 并行探测选最快端点 → 回调落盘）。
     * 密码不经过发起端。
     */
    suspend fun loginWithToken(base: String, token: String): String = withContext(Dispatchers.IO) {
        val b = candidateBase(base)
        if (b.isBlank()) throw QnException(ErrorKind.BadRequest, 0, 0, "请填写服务器地址")
        if (token.isBlank()) throw QnException(ErrorKind.BadRequest, 0, 0, "登录令牌为空")
        router.bind(b)
        router.refreshNetwork(b)
        // 与 login() 相同：新 token 在网络刷新之后再写入（刷新期间若发现换了服务端会清旧 token）
        auth.token = token
        auth.mediaBase = router.baseUrl.ifBlank { b }
        router.pickBest(force = true)
        if (router.baseUrl.isNotBlank()) auth.mediaBase = router.baseUrl
        onPersist?.invoke()
        token
    }

    /**
     * 扫码登录接管会话（客户端统一入口）：候选地址规范化 → 健康检查确认是青柠服务端 → [loginWithToken]。
     * TV / 平板 / 车机 / 桌面端的 `LibraryRepository.connectWithToken` 都走这里，避免各端重复拼装。
     */
    suspend fun connectWithLoginToken(base: String, token: String): String {
        val b = candidateBase(base)
        if (b.isBlank()) throw QnException(ErrorKind.BadRequest, 0, 0, "服务器地址格式不正确")
        if (token.isBlank()) throw QnException(ErrorKind.BadRequest, 0, 0, "登录令牌为空")
        if (!probeHealth(b)) throw QnException(ErrorKind.Network, 0, 0, "未找到青柠音乐服务端（请检查地址与端口，默认 58300）")
        return loginWithToken(b, token)
    }

    // ---------------------------------------------------------------- 网络发现 / 选路

    /** 拉取 `/api/v1/network`：serverId、显示名与全部端点 */
    suspend fun refreshNetwork(): Boolean = router.refreshNetwork()

    /** 选路（60 秒缓存；force=true 强制重探） */
    suspend fun pickBest(force: Boolean = false): Endpoint? = router.pickBest(force)

    /** 网络环境变化（Wi-Fi ↔ 蜂窝 / 回前台）：UDP 发现 + 重探 + 刷新端点 */
    suspend fun onNetworkChanged() {
        router.onNetworkChanged()
        if (router.baseUrl.isNotBlank()) auth.mediaBase = router.baseUrl
        onPersist?.invoke()
    }

    // ---------------------------------------------------------------- 曲库 / 搜索 / 歌词 / 收藏 / 历史

    override suspend fun tracks(page: Int, size: Int): List<Track> {
        val data = request("GET", "/api/v1/tracks?page=$page&size=$size&sort=createdAt,desc")
        return parseTracks(data["list"])
    }

    /** 曲目分页（带 total；曲库首屏统计用） */
    suspend fun tracksPage(page: Int = 1, size: Int = 500, query: String? = null): TrackPage {
        val q = if (query.isNullOrBlank()) "" else "&q=" + enc(query.trim())
        val data = request("GET", "/api/v1/tracks?page=$page&size=$size&sort=createdAt,desc$q")
        return TrackPage(
            total = data.int("total") ?: 0,
            page = data.int("page") ?: page,
            size = data.int("size") ?: size,
            list = parseTracks(data["list"]),
        )
    }

    override suspend fun search(query: String, type: String, page: Int, size: Int): SearchResult {
        val q = query.trim()
        if (q.isEmpty()) return SearchResult()
        val kind = type.trim().ifEmpty { "all" }
        val data = request("GET", "/api/v1/search?q=${enc(q)}&type=${enc(kind)}&page=$page&size=$size")
        val total = data.obj("total")
        return SearchResult(
            tracks = parseTracks(data["tracks"]),
            albums = parseAlbums(data["albums"]),
            artists = parseArtists(data["artists"]),
            total = SearchTotal(
                tracks = total?.int("tracks") ?: 0,
                albums = total?.int("albums") ?: 0,
                artists = total?.int("artists") ?: 0,
            ),
        )
    }

    suspend fun albums(page: Int = 1, size: Int = 100): List<Album> {
        val data = request("GET", "/api/v1/albums?page=$page&size=$size")
        return parseAlbums(data["list"])
    }

    suspend fun artists(): List<Artist> {
        val arr = requestArray("GET", "/api/v1/artists")
        return parseArtists(arr)
    }

    override suspend fun lyric(trackId: String): String? {
        if (trackId.isBlank()) return null
        val data = runCatching { request("GET", "/api/v1/lyrics/${enc(trackId)}") }.getOrNull() ?: return null
        return data.str("content").takeIf { it.isNotBlank() }
    }

    override suspend fun enrichTrack(trackId: String): TrackEnrich {
        if (trackId.isBlank()) return TrackEnrich()
        val data = request("POST", "/api/v1/tracks/${enc(trackId)}/enrich")
        val coverId = data.strNonBlank("coverId").takeIf { it.isNotBlank() }
        val rawCover = data.str("coverUri").takeIf { it.isNotBlank() }
        return TrackEnrich(
            coverAdded = data.bool("coverAdded") ?: false,
            lyricAdded = data.bool("lyricAdded") ?: false,
            coverId = coverId,
            coverUri = rawCover?.let { QnHttp.mediaUrl(it) } ?: coverId?.let { coverUrl(it, 480) },
            hasLyric = data.bool("hasLyric") ?: false,
        )
    }

    override suspend fun favoriteIds(): Set<String> {
        val out = LinkedHashSet<String>()
        var page = 1
        while (true) {
            val data = request("GET", "/api/v1/favorites?page=$page&size=500")
            val arr = data.arr("list") ?: break
            if (arr.isEmpty()) break
            var added = 0
            for (item in arr) {
                val id = (item as? JsonObject)?.str("id").orEmpty()
                if (id.isNotBlank() && out.add(id)) added++
            }
            if (added == 0) {
                throw QnException(ErrorKind.Unknown, 0, 0, "收藏分页未前进，已保留原收藏")
            }
            val total = data.int("total") ?: 0
            if ((total > 0 && out.size >= total) || arr.size < 500) break
            page++
        }
        return out
    }

    override suspend fun setFavorite(trackId: String, on: Boolean): Boolean {
        if (trackId.isBlank()) return false
        if (on) {
            request("POST", "/api/v1/favorites/${enc(trackId)}", buildJsonObject { })
        } else {
            request("DELETE", "/api/v1/favorites/${enc(trackId)}")
        }
        return true
    }

    override suspend fun playHistory(size: Int): List<Track> {
        val data = request("GET", "/api/v1/history?limit=$size")
        return parseTracks(data["list"])
    }

    /** 记录一次播放（服务端按用户去重并保留最近） */
    suspend fun addHistory(trackId: String) {
        if (trackId.isBlank()) return
        request("POST", "/api/v1/history/${enc(trackId)}", buildJsonObject { })
    }

    // ---------------------------------------------------------------- 歌单（0.3.10）

    /** `GET /api/v1/playlists`：我的歌单（按最近更新倒序） */
    suspend fun playlists(): List<Playlist> {
        val data = request("GET", "/api/v1/playlists")
        val arr = data.arr("list") ?: return emptyList()
        return arr.mapNotNull { el -> (el as? JsonObject)?.let { runCatching { parsePlaylist(it) }.getOrNull() } }
    }

    /** `GET /api/v1/playlists/{id}`：歌单详情（含曲目，按歌单顺序） */
    suspend fun playlist(id: String): PlaylistDetail {
        if (id.isBlank()) throw QnException(ErrorKind.BadRequest, 0, 0, "歌单不存在")
        val data = request("GET", "/api/v1/playlists/${enc(id)}")
        return PlaylistDetail(
            id = data.str("id"),
            name = data.str("name"),
            description = data.str("description"),
            trackCount = data.int("trackCount") ?: 0,
            coverTrackId = data.strNonBlank("coverTrackId").takeIf { it.isNotBlank() },
            coverUri = data.str("coverUri").takeIf { it.isNotBlank() }?.let { QnHttp.mediaUrl(it) },
            createdAt = data.long("createdAt") ?: 0L,
            updatedAt = data.long("updatedAt") ?: 0L,
            tracks = parseTracks(data["tracks"]),
        )
    }

    /** `POST /api/v1/playlists`：新建歌单（名称 1–60 字） */
    suspend fun createPlaylist(name: String, description: String? = null): Playlist {
        val body = buildJsonObject {
            put("name", name)
            if (description != null) put("description", description)
        }
        return parsePlaylist(request("POST", "/api/v1/playlists", body))
    }

    /** `PUT /api/v1/playlists/{id}`：改歌单名称 / 简介（至少传一个） */
    suspend fun updatePlaylist(id: String, name: String? = null, description: String? = null): Playlist {
        val body = buildJsonObject {
            if (name != null) put("name", name)
            if (description != null) put("description", description)
        }
        return parsePlaylist(request("PUT", "/api/v1/playlists/${enc(id)}", body))
    }

    /** `DELETE /api/v1/playlists/{id}`：删除歌单（歌单内曲目一起清掉，曲库不受影响） */
    suspend fun deletePlaylist(id: String) {
        if (id.isBlank()) return
        request("DELETE", "/api/v1/playlists/${enc(id)}")
    }

    /** `POST /api/v1/playlists/{id}/tracks`：加歌（一次最多 500 首；已在歌单里的静默忽略），返回本次新增数量 */
    suspend fun addPlaylistTracks(id: String, trackIds: List<String>): Int {
        if (id.isBlank() || trackIds.isEmpty()) return 0
        val body = buildJsonObject {
            putJsonArray("trackIds") { trackIds.forEach { add(it) } }
        }
        val data = request("POST", "/api/v1/playlists/${enc(id)}/tracks", body)
        return data.int("added") ?: 0
    }

    /** `DELETE /api/v1/playlists/{id}/tracks/{trackId}`：移出歌单（幂等） */
    suspend fun removePlaylistTrack(id: String, trackId: String): Boolean {
        if (id.isBlank() || trackId.isBlank()) return false
        val data = request("DELETE", "/api/v1/playlists/${enc(id)}/tracks/${enc(trackId)}")
        return data.bool("removed") ?: false
    }

    /** `PUT /api/v1/playlists/{id}/tracks/order`：完整重排（必须恰好包含歌单内全部曲目） */
    suspend fun reorderPlaylistTracks(id: String, trackIds: List<String>): Playlist {
        val body = buildJsonObject {
            putJsonArray("trackIds") { trackIds.forEach { add(it) } }
        }
        return parsePlaylist(request("PUT", "/api/v1/playlists/${enc(id)}/tracks/order", body))
    }

    // ---------------------------------------------------------------- 账号安全（0.3.10）

    /** `POST /api/v1/me/password`：自助修改密码（成功后其他会话全部失效，当前会话保留）；返回被踢下线会话数 */
    suspend fun changePassword(oldPassword: String, newPassword: String): Int {
        val body = buildJsonObject {
            put("oldPassword", oldPassword)
            put("newPassword", newPassword)
        }
        val data = request("POST", "/api/v1/me/password", body)
        return data.int("revokedSessions") ?: 0
    }

    private fun parsePlaylist(o: JsonObject): Playlist = Playlist(
        id = o.str("id"),
        name = o.str("name"),
        description = o.str("description"),
        trackCount = o.int("trackCount") ?: 0,
        coverTrackId = o.strNonBlank("coverTrackId").takeIf { it.isNotBlank() },
        coverUri = o.str("coverUri").takeIf { it.isNotBlank() }?.let { QnHttp.mediaUrl(it) },
        createdAt = o.long("createdAt") ?: 0L,
        updatedAt = o.long("updatedAt") ?: 0L,
    )

    // ---------------------------------------------------------------- 媒体地址 / 转码

    override fun streamUrl(id: String): String = QnHttp.mediaUrl("/api/v1/stream/$id")

    override fun coverUrl(coverId: String, size: Int): String? {
        val id = coverId.trim()
        if (id.isBlank() || id.equals("null", ignoreCase = true)) return null
        return QnHttp.mediaUrl("/api/v1/cover/$id?size=$size")
    }

    override suspend fun prepareTranscode(trackId: String, codec: String, bitrate: Int): String? {
        if (trackId.isBlank()) return null
        transcodeTiers[trackId] = TranscodePolicy.sanitize(codec, bitrate)
        return transcodePlayUrl(trackId)
    }

    override fun transcodePlayUrl(trackId: String): String? {
        if (trackId.isBlank()) return null
        val tier = transcodeTiers[trackId] ?: TranscodeTier("mp3", 320)
        return TranscodePolicy.transcodeUrl(trackId, tier)
    }

    /** progressive 直链无服务端会话：退出只清掉本地记录的档位（下次重新从最高档试） */
    override suspend fun transcodeQuit(trackId: String): Boolean {
        transcodeTiers.remove(trackId)
        return true
    }

    // ---------------------------------------------------------------- 小爱音箱流转（服务端代理米家音箱）

    /** `GET /api/v1/cast/status`：本地快照（小米账号 / 音箱 / 占用锁 / 最近流转；不访问小米云端） */
    suspend fun castStatus(): CastState =
        QnJson.decodeFromJsonElement(CastState.serializer(), request("GET", "/api/v1/cast/status"))

    /** `GET /api/v1/cast/live`：实时探测音箱（流转模式下约 1 秒一次；占用者调用同时续占用心跳） */
    suspend fun castLive(): CastLive =
        QnJson.decodeFromJsonElement(CastLive.serializer(), request("GET", "/api/v1/cast/live"))

    /** `POST /api/v1/cast/play`：把曲库里的某首推给小爱音箱（被其他用户占用 → 409 Conflict） */
    suspend fun castPlay(trackId: String): CastPushResult {
        val body = buildJsonObject { put("trackId", trackId) }
        return QnJson.decodeFromJsonElement(CastPushResult.serializer(), request("POST", "/api/v1/cast/play", body))
    }

    /**
     * `POST /api/v1/cast/queue`：上传/同步服务端托管流转队列（1.0.11+）。
     * playNow=true 立即推 `trackIds[index]` 并开启服务端自动连播；playNow=false 只同步队列与模式。
     * 旧服务端（无此接口返回 404）自动退回 `/cast/play`，返回结果里 `queue == null` 表示未托管。
     */
    suspend fun castQueue(trackIds: List<String>, index: Int, currentTrackId: String, mode: String, playNow: Boolean): CastPushResult {
        val body = buildJsonObject {
            putJsonArray("trackIds") { trackIds.forEach { add(it) } }
            put("index", index)
            put("currentTrackId", currentTrackId)
            put("mode", mode)
            put("playNow", playNow)
        }
        try {
            return QnJson.decodeFromJsonElement(CastPushResult.serializer(), request("POST", "/api/v1/cast/queue", body))
        } catch (e: QnException) {
            if (e.httpStatus == 404) {
                // 仅「立即推流」回退旧接口；playNow=false 的元数据同步绝不能把当前曲重推一遍
                if (!playNow) return CastPushResult(ok = true, queue = null)
                val fallback = trackIds.getOrElse(index) { currentTrackId }
                if (fallback.isBlank()) throw e
                return castPlay(fallback)
            }
            throw e
        }
    }

    /** `POST /api/v1/cast/pause`：暂停音箱 */
    suspend fun castPause(): CastStatusInfo = castControl("pause")

    /** `POST /api/v1/cast/resume`：继续播放（服务端会按暂停位置重推续播片段） */
    suspend fun castResume(): CastStatusInfo = castControl("resume")

    /** `POST /api/v1/cast/stop`：停止并释放占用（取消推送 / 管理员强制结束） */
    suspend fun castStop(): CastStatusInfo = castControl("stop")

    /** `POST /api/v1/cast/volume`：设置音箱音量（0–100，钳制后提交）；返回服务端确认的音量 */
    suspend fun castVolume(volume: Int): Int {
        val v = volume.coerceIn(0, 100)
        val body = buildJsonObject { put("volume", v) }
        val data = request("POST", "/api/v1/cast/volume", body)
        return (data["volume"] as? JsonPrimitive)?.content?.toIntOrNull()?.coerceIn(0, 100) ?: v
    }

    private suspend fun castControl(op: String): CastStatusInfo {
        val data = request("POST", "/api/v1/cast/$op")
        val st = data["status"] ?: return CastStatusInfo()
        return QnJson.decodeFromJsonElement(CastStatusInfo.serializer(), st)
    }

    // ---------------------------------------------------------------- 扫码登录（服务端 0.3.12）

    /** `POST /api/v1/auth/qr`：未登录端生成一次性登录码（按 IP 限流 10 次/分钟）；`kind` 如 web / tv / windows */
    suspend fun qrLoginCreate(kind: String = "web", device: String? = null): QrLoginCreate {
        val body = buildJsonObject {
            if (kind.isNotBlank()) put("kind", kind)
            if (!device.isNullOrBlank()) put("device", device)
        }
        val data = request("POST", "/api/v1/auth/qr", body)
        return QrLoginCreate(
            code = data.str("code"),
            qr = data.str("qr"),
            expiresAt = data.long("expiresAt") ?: 0L,
            expiresIn = data.int("expiresIn") ?: 0,
            device = data.str("device"),
            kind = data.str("kind"),
        )
    }

    /** `GET /api/v1/auth/qr/{code}`：未登录端轮询登录码状态（pending / scanned / approved / denied / expired） */
    suspend fun qrLoginPoll(code: String): QrLoginPoll {
        if (code.isBlank()) throw QnException(ErrorKind.BadRequest, 0, 0, "登录码为空")
        val data = request("GET", "/api/v1/auth/qr/${enc(code)}")
        return QrLoginPoll(
            status = data.str("status"),
            token = data.str("token"),
            device = data.str("device"),
            kind = data.str("kind"),
            expiresAt = data.long("expiresAt") ?: 0L,
            expiresIn = data.int("expiresIn") ?: 0,
            approver = data.obj("approver")?.let { QrLoginApprover(it.str("username")) },
            username = data.obj("user")?.str("username").orEmpty(),
        )
    }

    /** 手机端 `POST /api/v1/auth/qr/{code}/scan`：扫到登录码后标记「已扫码待确认」，返回发起端设备信息 */
    suspend fun qrLoginScan(code: String): QrLoginScan {
        if (code.isBlank()) throw QnException(ErrorKind.BadRequest, 0, 0, "登录码为空")
        val data = request("POST", "/api/v1/auth/qr/${enc(code)}/scan")
        return QrLoginScan(
            status = data.str("status"),
            kind = data.str("kind"),
            device = data.str("device"),
            ip = data.str("ip"),
            expiresAt = data.long("expiresAt") ?: 0L,
            expiresIn = data.int("expiresIn") ?: 0,
            approver = data.obj("approver")?.let { QrLoginApprover(it.str("username")) },
        )
    }

    /** 手机端 `POST /api/v1/auth/qr/{code}/approve`：确认授权；服务端给发起端签发与密码登录等价的会话 token */
    suspend fun qrLoginApprove(code: String): QrLoginAction {
        if (code.isBlank()) throw QnException(ErrorKind.BadRequest, 0, 0, "登录码为空")
        val data = request("POST", "/api/v1/auth/qr/${enc(code)}/approve")
        return QrLoginAction(status = data.str("status"), device = data.str("device"), kind = data.str("kind"))
    }

    /** 手机端 `POST /api/v1/auth/qr/{code}/deny`：拒绝这次登录 */
    suspend fun qrLoginDeny(code: String): QrLoginAction {
        if (code.isBlank()) throw QnException(ErrorKind.BadRequest, 0, 0, "登录码为空")
        val data = request("POST", "/api/v1/auth/qr/${enc(code)}/deny")
        return QrLoginAction(status = data.str("status"), device = data.str("device"), kind = data.str("kind"))
    }

    /** 未登录端 `DELETE /api/v1/auth/qr/{code}`：撤销登录码（刷新 / 离开页面时调用；已签发未取走的会话一并撤销） */
    suspend fun qrLoginRevoke(code: String): Boolean {
        if (code.isBlank()) return false
        val data = request("DELETE", "/api/v1/auth/qr/${enc(code)}")
        return data.bool("revoked") ?: true
    }

    // ---------------------------------------------------------------- 请求层

    /** 发请求拿 `data` 对象（业务失败抛 [QnException]）；GET 网络层失败自动重选端点并重试一次 */
    private suspend fun request(
        method: String,
        path: String,
        body: JsonObject? = null,
        allowRetry: Boolean = true,
    ): JsonObject = withContext(Dispatchers.IO) {
        val base = router.baseUrl.ifBlank { throw QnException(ErrorKind.Network, 0, 0, "未连接服务器") }
        val b = Request.Builder().url(base.trimEnd('/') + path)
        auth.token?.let { b.header("Authorization", "Bearer $it") }
        when (method) {
            "POST" -> b.post((body ?: buildJsonObject { }).toString().toRequestBody(JSON_TYPE))
            "PUT" -> b.put((body ?: buildJsonObject { }).toString().toRequestBody(JSON_TYPE))
            "DELETE" -> b.delete()
            else -> b.get()
        }
        val status: Int
        val text: String
        try {
            api.newCall(b.build()).execute().use {
                status = it.code
                text = it.body?.string().orEmpty()
            }
        } catch (e: IOException) {
            router.onRequestFailure(base)
            if (allowRetry && method == "GET" && router.repickOnFailure()) return@withContext request(method, path, body, false)
            throw ErrorMapper.fromNetwork(e)
        }
        val env = parseObjectOrNull(text)
        if (env == null) {
            if (status >= 500) {
                router.onRequestFailure(base)
                if (allowRetry && method == "GET" && router.repickOnFailure()) return@withContext request(method, path, body, false)
            }
            throw ErrorMapper.fromHttp(status, null, "响应解析失败（HTTP $status）")
        }
        val code = env.int("code") ?: -1
        if (code != 0) throw ErrorMapper.fromHttp(status, code, env.str("msg"))
        if (status in 200..299) router.onRequestSuccess(base)
        env.obj("data") ?: buildJsonObject { }
    }

    /** `data` 直接是数组的接口（如 `/api/v1/artists`） */
    private suspend fun requestArray(method: String, path: String): JsonArray = withContext(Dispatchers.IO) {
        val base = router.baseUrl.ifBlank { throw QnException(ErrorKind.Network, 0, 0, "未连接服务器") }
        val b = Request.Builder().url(base.trimEnd('/') + path)
        auth.token?.let { b.header("Authorization", "Bearer $it") }
        val (status, text) = try {
            api.newCall(b.build()).execute().use { it.code to it.body?.string().orEmpty() }
        } catch (e: IOException) {
            router.onRequestFailure(base)
            throw ErrorMapper.fromNetwork(e)
        }
        val env = parseObjectOrNull(text) ?: throw ErrorMapper.fromHttp(status, null, "响应解析失败（HTTP $status）")
        val code = env.int("code") ?: -1
        if (code != 0) throw ErrorMapper.fromHttp(status, code, env.str("msg"))
        if (status in 200..299) router.onRequestSuccess(base)
        env.arr("data") ?: JsonArray(emptyList())
    }

    // ---------------------------------------------------------------- 解析

    private fun parseTracks(el: kotlinx.serialization.json.JsonElement?): List<Track> {
        val arr = el as? JsonArray ?: return emptyList()
        val out = ArrayList<Track>(arr.size)
        for (item in arr) {
            val o = item as? JsonObject ?: continue
            runCatching { parseTrack(o) }.getOrNull()?.let { out.add(it) }
        }
        return out
    }

    private fun parseTrack(o: JsonObject): Track {
        val id = o.str("id")
        val codec = o.str("codec").lowercase()
        val fmt = o.str("format").uppercase().ifBlank { codec.uppercase() }
        val bitDepth = o.int("bitDepth") ?: 0
        val coverId = o.strNonBlank("coverId")
        val rawCover = o.str("coverUri").takeIf { it.isNotBlank() }
        val rawStream = o.str("streamUri").takeIf { it.isNotBlank() }
        return Track(
            id = id,
            title = o.str("title").ifBlank { "未知曲目" },
            artist = o.str("artist").ifBlank { "未知歌手" },
            album = o.str("album").ifBlank { "未知专辑" },
            albumId = o.str("albumId"),
            durationMs = o.long("durationMs") ?: 0L,
            palette = paletteOf(id),
            coverUri = rawCover?.let { QnHttp.mediaUrl(it) } ?: coverId.takeIf { it.isNotBlank() }?.let { coverUrl(it, 320) },
            streamUri = rawStream?.let { QnHttp.mediaUrl(it) } ?: streamUrl(id),
            format = if (bitDepth > 0) "$fmt ${bitDepth}bit" else fmt,
            genre = o.str("genre"),
            codec = codec,
            bitrateBps = o.int("bitrateBps") ?: 0,
            sampleRateHz = o.int("sampleRateHz") ?: 0,
            channels = o.int("channels") ?: 0,
            bitDepth = bitDepth,
            sizeBytes = o.long("sizeBytes") ?: 0L,
            trackNo = o.int("trackNo") ?: 0,
            year = o.int("year") ?: 0,
            createdAt = o.long("createdAt") ?: 0L,
            isFavorite = o.bool("isFavorite") ?: false,
        )
    }

    private fun parseAlbums(el: kotlinx.serialization.json.JsonElement?): List<Album> {
        val arr = el as? JsonArray ?: return emptyList()
        return arr.mapNotNull { item ->
            val o = item as? JsonObject ?: return@mapNotNull null
            val coverId = o.strNonBlank("coverId")
            val rawCover = o.str("coverUri").takeIf { it.isNotBlank() }
            Album(
                id = o.str("id"),
                name = o.str("name"),
                artist = o.str("artist"),
                artistId = o.strNonBlank("artistId").takeIf { it.isNotBlank() },
                year = o.int("year") ?: 0,
                coverId = coverId.takeIf { it.isNotBlank() },
                coverUri = rawCover?.let { QnHttp.mediaUrl(it) } ?: coverId.takeIf { it.isNotBlank() }?.let { coverUrl(it, 480) },
                trackCount = o.int("trackCount") ?: 0,
                durationMs = o.long("durationMs") ?: 0L,
            )
        }
    }

    private fun parseArtists(el: kotlinx.serialization.json.JsonElement?): List<Artist> {
        val arr = el as? JsonArray ?: return emptyList()
        return arr.mapNotNull { item ->
            val o = item as? JsonObject ?: return@mapNotNull null
            val avatarId = o.strNonBlank("avatarId")
            val rawAvatar = o.str("avatarUri").takeIf { it.isNotBlank() }
            Artist(
                id = o.str("id"),
                name = o.str("name"),
                trackCount = o.int("trackCount") ?: 0,
                albumCount = o.int("albumCount") ?: 0,
                avatarId = avatarId.takeIf { it.isNotBlank() },
                avatarUri = rawAvatar?.let { QnHttp.mediaUrl(it) } ?: avatarId.takeIf { it.isNotBlank() }?.let { coverUrl(it, 480) },
            )
        }
    }

    private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    companion object {
        private val JSON_TYPE = "application/json; charset=utf-8".toMediaType()

        /**
         * 用户输入 → 青柠服务端候选基地址：缺协议默认 http（服务端同端口同时认 HTTP/HTTPS），
         * 缺端口默认 58300。
         */
        fun candidateBase(input: String): String {
            var h = input.trim().trimEnd('/')
            if (h.isEmpty()) return ""
            if (!h.startsWith("http://") && !h.startsWith("https://")) h = "http://$h"
            val scheme = h.substringBefore("://")
            val rest = h.substringAfter("://")
            if (rest.isEmpty()) return ""
            val authority = rest.substringBefore('/')
            if (authority.isEmpty()) return ""
            val hasPort = if (authority.startsWith("[")) authority.contains("]:") else authority.contains(':')
            return if (hasPort) "$scheme://$authority" else "$scheme://$authority:58300"
        }

        /** 探测该地址是不是青柠音乐服务端（`GET /api/v1/health` → code=0 且 data.name=qingning-music） */
        suspend fun probeHealth(base: String): Boolean = withContext(Dispatchers.IO) {
            if (base.isBlank()) return@withContext false
            val client = QnHttp.raw().newBuilder()
                .callTimeout(2500, TimeUnit.MILLISECONDS)
                .connectTimeout(2500, TimeUnit.MILLISECONDS)
                .readTimeout(2500, TimeUnit.MILLISECONDS)
                .build()
            try {
                val req = Request.Builder().url("${base.trimEnd('/')}/api/v1/health").get().build()
                client.newCall(req).execute().use { res ->
                    if (!res.isSuccessful) return@use false
                    val j = parseObjectOrNull(res.body?.string()) ?: return@use false
                    j.int("code") == 0 && j.obj("data")?.str("name") == "qingning-music"
                }
            } catch (e: Exception) {
                false
            }
        }
    }
}
