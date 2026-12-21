package com.qingning.eco.client

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.security.MessageDigest

/**
 * 飞牛 NAS 自带 trim_music 后端（`/music/api/v1`，默认端口 5667，Cookie `music-token`，HLS 转码）。
 * 从 tv-app 的 `FnMusicApi` 迁入（org.json → kotlinx.serialization，便于作为纯 JVM 模块复用与单测）。
 *
 *  - 登录：`POST /user/password-login`，密码为 `sha256(明文)hex`，返回 `data.userToken`；
 *  - 曲库：`GET /track/list?page=&size=&sort=createdAt,desc`；
 *  - 歌词：`GET /lyric/list?trackGUID=<大写 GUID>`（取 source=1 的 LRC）；
 *  - 转码：`POST /track/transcode` 建 HLS 任务 → `/track/hls/<guid>/preset.m3u8`，播放中每 10s 心跳、离开 quit；
 *  - 搜索：飞牛没有搜索接口，这里用本地过滤兜底（不做拼音）。
 */
class FnBackend(
    raw: OkHttpClient = QnHttp.raw(),
) : MusicBackend {

    private val client: OkHttpClient = raw

    override val id: String = "fn"
    override val label: String = "飞牛 NAS"
    override val transcodeHls: Boolean = true

    @Volatile
    override var host: String = ""
        private set

    /** 当前 token（`Cookie: music-token=<token>`；封面 / 播放器 / 缓存下载等非 API 通道附加鉴权用） */
    @Volatile
    var token: String? = null
        private set

    override val isReady: Boolean get() = host.isNotBlank() && token != null

    override fun normalizeHost(input: String): String = normalizeHostInput(input)

    override fun configure(host: String, token: String?) {
        this.host = normalizeHost(host)
        this.token = token
    }

    override fun clearToken() {
        token = null
    }

    // ---------------------------------------------------------------- 登录

    override suspend fun login(user: String, password: String, deviceId: String): String = withContext(Dispatchers.IO) {
        val body = buildJsonObject {
            put("username", user)
            put("password", sha256(password))
            put("deviceId", deviceId)
        }.toString().toRequestBody(JSON)
        val req = Request.Builder().url("$host/music/api/v1/user/password-login").post(body).build()
        val (status, text) = try {
            client.newCall(req).execute().use { it.code to it.body?.string().orEmpty() }
        } catch (e: Exception) {
            throw ErrorMapper.fromNetwork(e)
        }
        val json = parseObjectOrNull(text) ?: throw QnException(ErrorKind.Unknown, status, 0, "登录返回异常（HTTP $status）")
        val code = json.int("code") ?: -1
        if (code != 0) {
            val msg = when (code) {
                120001 -> "鉴权被拒绝（120001）"
                100001 -> "用户名或密码错误（100001）"
                else -> json.str("msg").ifBlank { "登录失败（$code）" }
            }
            throw QnException(if (code == 100001) ErrorKind.Unauthorized else ErrorKind.Unknown, status, code, msg)
        }
        val t = json.obj("data")?.str("userToken").orEmpty()
        if (t.isBlank()) throw QnException(ErrorKind.Unknown, status, 0, "未返回 userToken")
        token = t
        t
    }

    // ---------------------------------------------------------------- 列表 / 搜索

    override suspend fun tracks(page: Int, size: Int): List<Track> = getList(
        "/track/list?page=$page&size=$size&sort=createdAt,desc",
    ) { parseTrack(it) }

    override suspend fun search(query: String, type: String, page: Int, size: Int): SearchResult {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return SearchResult()
        val all = ArrayList<Track>()
        var p = 1
        while (p <= 4) {
            val list = runCatching { tracks(p, 500) }.getOrDefault(emptyList())
            all.addAll(list)
            if (list.size < 500) break
            p++
        }
        val hit = all.filter {
            it.title.lowercase().contains(q) || it.artist.lowercase().contains(q) || it.album.lowercase().contains(q)
        }
        val kind = type.trim().ifEmpty { "all" }
        val albums = hit.groupBy { it.albumId.ifBlank { it.album } }.values.map { group ->
            val first = group.first()
            Album(
                id = first.albumId,
                name = first.album,
                artist = first.artist,
                year = 0,
                coverUri = first.coverUri,
                trackCount = group.size,
                durationMs = group.sumOf { it.durationMs },
            )
        }
        val artists = hit.groupBy { it.artist }.map { (name, group) ->
            Artist(
                id = name,
                name = name,
                trackCount = group.size,
                albumCount = group.map { it.album }.distinct().size,
            )
        }
        val offset = ((page - 1).coerceAtLeast(0)) * size
        fun <T> slice(list: List<T>): List<T> = list.drop(offset).take(size)
        return when (kind) {
            "tracks" -> SearchResult(tracks = slice(hit), total = SearchTotal(tracks = hit.size))
            "albums" -> SearchResult(albums = slice(albums), total = SearchTotal(albums = albums.size))
            "artists" -> SearchResult(artists = slice(artists), total = SearchTotal(artists = artists.size))
            else -> SearchResult(
                tracks = hit.take(size),
                albums = albums.take(30),
                artists = artists.take(30),
                total = SearchTotal(hit.size, albums.size, artists.size),
            )
        }
    }

    override suspend fun lyric(trackId: String): String? = withContext(Dispatchers.IO) {
        val t = token ?: return@withContext null
        if (host.isBlank() || trackId.isBlank()) return@withContext null
        val req = Request.Builder()
            .url("$host/music/api/v1/lyric/list?trackGUID=$trackId")
            .header("Cookie", "music-token=$t")
            .get()
            .build()
        runCatching {
            client.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return@runCatching null
                val json = parseObjectOrNull(res.body?.string()) ?: return@runCatching null
                if (json.int("code") != 0) return@runCatching null
                val arr = json.obj("data")?.arr("list") ?: return@runCatching null
                arr.mapNotNull { it as? JsonObject }
                    .firstOrNull { (it.int("source") ?: 1) == 1 }
                    ?.str("content")
                    ?.takeIf { it.isNotBlank() }
            }
        }.getOrNull()
    }

    override suspend fun favoriteIds(): Set<String> = withContext(Dispatchers.IO) {
        val t = token ?: return@withContext emptySet()
        if (host.isBlank()) return@withContext emptySet()
        val out = LinkedHashSet<String>()
        var page = 1
        while (page <= 20) {
            val url = "$host/music/api/v1/favorite-track/list?page=$page&size=500&sort=favoriteAt,desc"
            val req = Request.Builder().url(url).header("Cookie", "music-token=$t").get().build()
            val data = runCatching {
                client.newCall(req).execute().use { res ->
                    if (!res.isSuccessful) return@runCatching null
                    val json = parseObjectOrNull(res.body?.string()) ?: return@runCatching null
                    if (json.int("code") != 0) return@runCatching null
                    json.obj("data")
                }
            }.getOrNull() ?: break
            val list = data.arr("list") ?: break
            if (list.isEmpty()) break
            for (item in list) {
                val g = (item as? JsonObject)?.str("guid").orEmpty()
                if (g.isNotBlank()) out.add(g)
            }
            val total = data.int("total") ?: 0
            if (out.size >= total || list.size < 500) break
            page++
        }
        out
    }

    override suspend fun setFavorite(trackId: String, on: Boolean): Boolean = withContext(Dispatchers.IO) {
        if (trackId.isBlank() || host.isBlank() || token == null) return@withContext false
        val path = if (on) "/favorite-track/create" else "/favorite-track/delete"
        postJson(path, buildJsonObject { put("trackGUID", trackId) }) { true }
    }

    override suspend fun playHistory(size: Int): List<Track> = getList("/play-history/list?page=1&size=$size") { parseTrack(it) }

    override fun streamUrl(id: String): String = "$host/music/api/v1/track/stream?guid=$id"

    // ---------------------------------------------------------------- 服务端转码（HLS）

    override suspend fun prepareTranscode(trackId: String, codec: String, bitrate: Int): String? {
        val body = buildJsonObject {
            put("guid", trackId)
            putJsonObject("output") {
                put("codec", codec)
                put("bitrate", bitrate)
                put("channel", 2)
                put("start", 0)
            }
        }
        val ok = postJson("/track/transcode", body) { data -> data.str("status") in setOf("success", "ready") }
        return if (ok) transcodePlayUrl(trackId) else null
    }

    override fun transcodePlayUrl(trackId: String): String? {
        if (host.isBlank() || trackId.isBlank()) return null
        return "$host/music/api/v1/track/hls/$trackId/preset.m3u8"
    }

    override suspend fun transcodeHeartbeat(trackId: String): Boolean =
        postJson("/track/transcode/heartbeat", buildJsonObject {
            put("guid", trackId)
            put("timestamp", System.currentTimeMillis())
        }) { data -> data.str("status") != "failed" }

    override suspend fun transcodeQuit(trackId: String): Boolean =
        postJson("/track/transcode/quit", buildJsonObject { put("guid", trackId) }) { true }

    // ---------------------------------------------------------------- 封面

    override fun coverUrl(coverId: String, size: Int): String? {
        val id = coverId.trim()
        if (id.isBlank() || id.equals("null", ignoreCase = true)) return null
        return "$host/music/api/v1/static/cover?coverId=$id&size=$size"
    }

    // ---------------------------------------------------------------- 内部

    private suspend fun <T> getList(pathWithQuery: String, map: (JsonObject) -> T): List<T> = withContext(Dispatchers.IO) {
        val t = token ?: return@withContext emptyList()
        if (host.isBlank()) return@withContext emptyList()
        val req = Request.Builder()
            .url("$host/music/api/v1$pathWithQuery")
            .header("Cookie", "music-token=$t")
            .get()
            .build()
        runCatching {
            client.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return@runCatching emptyList()
                val json = parseObjectOrNull(res.body?.string()) ?: return@runCatching emptyList()
                if (json.int("code") != 0) return@runCatching emptyList()
                val arr = json.obj("data")?.arr("list") ?: return@runCatching emptyList()
                arr.mapNotNull { item ->
                    (item as? JsonObject)?.let { runCatching { map(it) }.getOrNull() }
                }
            }
        }.getOrDefault(emptyList())
    }

    private suspend fun postJson(path: String, body: JsonObject, accept: (JsonObject) -> Boolean): Boolean = withContext(Dispatchers.IO) {
        val t = token ?: return@withContext false
        if (host.isBlank()) return@withContext false
        val req = Request.Builder()
            .url("$host/music/api/v1$path")
            .header("Cookie", "music-token=$t")
            .post(body.toString().toRequestBody(JSON))
            .build()
        runCatching {
            client.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return@runCatching false
                val json = parseObjectOrNull(res.body?.string()) ?: return@runCatching false
                val data = json.obj("data") ?: buildJsonObject { }
                json.int("code") == 0 && accept(data)
            }
        }.getOrDefault(false)
    }

    private fun parseTrack(o: JsonObject): Track {
        val guid = o.str("guid")
        val albumObj = o.obj("album")
        val spec = o.obj("audioSpec")
        val bitDepth = spec?.int("bitDepth") ?: 0
        val rawCodec = spec?.str("codec").orEmpty().ifBlank { "flac" }
        val codecUpper = rawCodec.uppercase()
        val trackCoverId = o.strNonBlank("coverId")
        val albumCoverId = albumObj?.strNonBlank("coverId").orEmpty()
        return Track(
            id = guid,
            title = o.str("title").ifBlank { "未知曲目" },
            artist = joinArtists(o).ifBlank { "未知歌手" },
            album = albumObj?.str("name").orEmpty().ifBlank { "未知专辑" },
            albumId = albumObj?.str("guid").orEmpty(),
            durationMs = o.long("duration") ?: 0L,
            palette = paletteOf(guid),
            coverUri = coverUrl(trackCoverId, 320) ?: coverUrl(albumCoverId, 320),
            streamUri = if (guid.isBlank()) null else streamUrl(guid),
            format = if (bitDepth > 0) "$codecUpper ${bitDepth}bit" else codecUpper,
            genre = joinGenres(o),
            codec = rawCodec.lowercase(),
            bitrateBps = spec?.int("bitrate") ?: 0,
            sampleRateHz = spec?.int("sampleRate") ?: 0,
            channels = spec?.int("channel") ?: 0,
            bitDepth = bitDepth,
            sizeBytes = spec?.long("size") ?: 0L,
        )
    }

    private fun joinGenres(o: JsonObject): String {
        val arr: JsonArray = o.arr("genres") ?: return ""
        return arr.mapNotNull { (it as? JsonObject)?.str("name")?.takeIf { n -> n.isNotBlank() } }.firstOrNull().orEmpty()
    }

    private fun joinArtists(o: JsonObject): String {
        val arr: JsonArray = o.arr("artists") ?: return ""
        return arr.mapNotNull { (it as? JsonObject)?.str("name")?.takeIf { n -> n.isNotBlank() } }.joinToString(" / ")
    }

    companion object {
        private val JSON = "application/json; charset=utf-8".toMediaType()

        fun sha256(s: String): String = MessageDigest.getInstance("SHA-256")
            .digest(s.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 0xFF) }

        /** 允许只填 IP 或 IP:端口，统一补协议（https）与默认端口 5667 */
        fun normalizeHostInput(input: String): String {
            var h = input.trim().trimEnd('/')
            if (h.isEmpty()) return ""
            if (!h.startsWith("http://") && !h.startsWith("https://")) h = "https://$h"
            val afterScheme = h.substringAfter("://")
            if (!afterScheme.contains(':')) h = "$h:5667"
            return h
        }
    }
}
