package com.qingning.tvmusic.data

import com.qingning.tvmusic.data.model.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.security.MessageDigest

/**
 * 青柠音乐（fnOS / trim_music 服务端）真实接口客户端 —— 已对真实 NAS 验证（2026-12-14）。
 *
 *  base        : {host}/music/api/v1
 *  登录        : POST /user/password-login
 *                body { username, password: sha256(明文)hex, deviceId } → data.userToken
 *  鉴权        : Cookie: music-token=<userToken>（实测无需 authx 签名）
 *  曲目        : GET /track/list?page=&size=&sort=createdAt,desc
 *  专辑        : GET /album/list?page=&size=&sort=newTrackAddedAt,desc
 *  音频流      : GET /track/stream?guid=<guid> → audio/flac，支持 Range(206)
 *  封面        : GET /static/cover?coverId=<id>&size=480 → image/jpeg（480 起日版单曲封面上的小字才认得出）
 *
 * NAS 多为自签证书，这里信任全部证书；只连接用户自己填的地址。
 */
class FnMusicApi {

    /** 自签证书容忍的共享 client（见 [Net]） */
    private val insecure: OkHttpClient get() = Net.insecureClient

    var host: String = ""
        private set

    private var token: String? = null

    val isReady: Boolean get() = host.isNotBlank() && token != null

    fun configure(host: String, token: String?) {
        this.host = normalizeHost(host)
        this.token = token
        Auth.token = token
    }

    fun clearToken() {
        token = null
        Auth.token = null
    }

    // ---------------- 登录 ----------------

    suspend fun login(user: String, password: String, deviceId: String): String =
        withContext(Dispatchers.IO) {
            val body = JSONObject()
                .put("username", user)
                .put("password", sha256(password))
                .put("deviceId", deviceId)
                .toString()
                .toRequestBody(JSON)

            val req = Request.Builder()
                .url("$host/music/api/v1/user/password-login")
                .post(body)
                .build()

            insecure.newCall(req).execute().use { res ->
                val text = res.body?.string().orEmpty()
                val json = runCatching { JSONObject(text) }.getOrElse {
                    throw IllegalStateException("登录返回异常（HTTP ${res.code}）")
                }
                val code = json.optInt("code", -1)
                if (code != 0) {
                    throw IllegalStateException(
                        when (code) {
                            120001 -> "鉴权被拒绝（120001）"
                            100001 -> "用户名或密码错误（100001）"
                            else -> json.optString("msg").ifBlank { "登录失败（$code）" }
                        }
                    )
                }
                val t = json.optJSONObject("data")?.optString("userToken").orEmpty()
                if (t.isBlank()) throw IllegalStateException("未返回 userToken")
                token = t
                Auth.token = t
                t
            }
        }

    // ---------------- 列表 ----------------

    suspend fun tracks(page: Int = 1, size: Int = 500): List<Track> = getList(
        "/track/list",
        mapOf("page" to "$page", "size" to "$size", "sort" to "createdAt,desc"),
    ) { parseTrack(it) }

    /**
     * 歌词：GET /lyric/list?trackGUID=<大写 GUID>（参数名必须全大写，写 guid 会返回 100002）
     * → data.list[].content，取 source=1 的 LRC，原文带逐字同步标签。
     */
    suspend fun lyric(trackGuid: String): String? = withContext(Dispatchers.IO) {
        val t = token ?: return@withContext null
        if (host.isBlank() || trackGuid.isBlank()) return@withContext null
        val req = Request.Builder()
            .url("$host/music/api/v1/lyric/list?trackGUID=$trackGuid")
            .header("Cookie", "music-token=$t")
            .get()
            .build()
        runCatching {
            insecure.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return@runCatching null
                val json = JSONObject(res.body?.string().orEmpty())
                if (json.optInt("code", -1) != 0) return@runCatching null
                val arr = json.optJSONObject("data")?.optJSONArray("list") ?: return@runCatching null
                (0 until arr.length())
                    .mapNotNull { arr.optJSONObject(it) }
                    .firstOrNull { it.optInt("source", 1) == 1 }
                    ?.optString("content")
                    ?.takeIf { it.isNotBlank() }
            }
        }.getOrNull()
    }

    /**
     * 收藏列表：GET /favorite-track/list?page=&size=&sort=favoriteAt,desc
     * → data.total + data.list[].guid（分页拉全）
     */
    suspend fun favoriteIds(): Set<String> = withContext(Dispatchers.IO) {
        val t = token ?: return@withContext emptySet()
        if (host.isBlank()) return@withContext emptySet()
        val out = LinkedHashSet<String>()
        var page = 1
        while (page <= 20) {
            val url = "$host/music/api/v1/favorite-track/list?page=$page&size=500&sort=favoriteAt,desc"
            val req = Request.Builder()
                .url(url)
                .header("Cookie", "music-token=$t")
                .get()
                .build()
            val data = runCatching {
                insecure.newCall(req).execute().use { res ->
                    if (!res.isSuccessful) return@runCatching null
                    val json = JSONObject(res.body?.string().orEmpty())
                    if (json.optInt("code", -1) != 0) return@runCatching null
                    json.optJSONObject("data")
                }
            }.getOrNull() ?: break
            val list = data.optJSONArray("list") ?: break
            if (list.length() == 0) break
            for (i in 0 until list.length()) {
                val g = list.optJSONObject(i)?.optString("guid").orEmpty()
                if (g.isNotBlank()) out.add(g)
            }
            val total = data.optInt("total", 0)
            if (out.size >= total || list.length() < 500) break
            page++
        }
        out
    }

    /**
     * 收藏 / 取消收藏：POST /favorite-track/create | /favorite-track/delete
     * body {"trackGUID": "<guid>"}（实测返回 code=0）
     */
    suspend fun setFavorite(trackGuid: String, on: Boolean): Boolean = withContext(Dispatchers.IO) {
        val t = token ?: return@withContext false
        if (host.isBlank() || trackGuid.isBlank()) return@withContext false
        val path = if (on) "/favorite-track/create" else "/favorite-track/delete"
        val body = JSONObject().put("trackGUID", trackGuid).toString().toRequestBody(JSON)
        val req = Request.Builder()
            .url("$host/music/api/v1$path")
            .header("Cookie", "music-token=$t")
            .post(body)
            .build()
        runCatching {
            insecure.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return@runCatching false
                val json = JSONObject(res.body?.string().orEmpty())
                json.optInt("code", -1) == 0
            }
        }.getOrDefault(false)
    }

    /**
     * 播放历史：GET /play-history/list?page=&size=
     * 返回结构和 /track/list 一致（guid/title/artists/genres/album），但**没有 playedAt**，
     * createdAt 是曲目自身的入库时间 —— 所以时间衰减只能靠 App 本地记录。
     */
    suspend fun playHistory(size: Int = 200): List<Track> = getList(
        "/play-history/list",
        mapOf("page" to "1", "size" to "$size"),
    ) { parseTrack(it) }

    fun streamUrl(guid: String): String = "$host/music/api/v1/track/stream?guid=$guid"

    // ---------------- 服务端转码（HLS） ----------------
    // 从 NAS 自带 Web 前端包反推并实测：Cookie music-token 即可，无需 authx。
    // POST /track/transcode { guid, output:{ codec, bitrate, channel, start } }
    //   codec 支持 flac（无损）/ mp3（bitrate 32~384）/ opus；aac/ogg 等 errno 8192
    //   → data.url = /music/api/v1/track/hls/<guid>/preset.m3u8（fMP4 HLS，2s 分片，VOD ENDLIST）
    // 任务/播放列表绑定创建它的 userToken；播放期间每 10s 发 heartbeat，离开时 quit。

    suspend fun transcode(guid: String, codec: String, bitrate: Int, channel: Int = 2): Boolean =
        postWithToken(
            "/track/transcode",
            JSONObject().put("guid", guid).put(
                "output",
                JSONObject().put("codec", codec).put("bitrate", bitrate)
                    .put("channel", channel).put("start", 0),
            ),
        ) { data -> data.optString("status") in setOf("success", "ready") }

    suspend fun transcodeHeartbeat(guid: String): Boolean =
        postWithToken(
            "/track/transcode/heartbeat",
            JSONObject().put("guid", guid).put("timestamp", System.currentTimeMillis()),
        ) { data -> data.optString("status") != "failed" }

    suspend fun transcodeQuit(guid: String): Boolean =
        postWithToken("/track/transcode/quit", JSONObject().put("guid", guid)) { true }

    private suspend fun postWithToken(
        path: String,
        body: JSONObject,
        accept: (JSONObject) -> Boolean,
    ): Boolean = withContext(Dispatchers.IO) {
        val t = token ?: return@withContext false
        if (host.isBlank()) return@withContext false
        val req = Request.Builder()
            .url("$host/music/api/v1$path")
            .header("Cookie", "music-token=$t")
            .post(body.toString().toRequestBody(JSON))
            .build()
        runCatching {
            insecure.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return@runCatching false
                val json = JSONObject(res.body?.string().orEmpty())
                val data = json.optJSONObject("data") ?: JSONObject()
                json.optInt("code", -1) == 0 && accept(data)
            }
        }.getOrDefault(false)
    }


    /**
     * NAS 封面地址。注意：JSON 里 "coverId": null 用 optString 取出来是字符串 "null"，
     * 之前会拼出 coverId=null 的坏地址，导致「没有封面的曲目」看起来有地址却没图、
     * 也走不到在线补全；这里统一把空值和 "null" 都当作没有封面。
     */
    fun coverUrl(coverId: String, size: Int = 480): String? {
        val id = coverId.trim()
        if (id.isBlank() || id.equals("null", ignoreCase = true)) return null
        return "$host/music/api/v1/static/cover?coverId=$id&size=$size"
    }

    // ---------------- 内部 ----------------

    private suspend fun <T> getList(
        path: String,
        query: Map<String, String>,
        map: (JSONObject) -> T,
    ): List<T> = withContext(Dispatchers.IO) {
        val t = token ?: return@withContext emptyList()
        if (host.isBlank()) return@withContext emptyList()

        val url = buildString {
            append(host).append("/music/api/v1").append(path)
            append('?').append(query.entries.joinToString("&") { "${it.key}=${it.value}" })
        }

        val req = Request.Builder()
            .url(url)
            .header("Cookie", "music-token=$t")
            .get()
            .build()

        runCatching {
            insecure.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return@runCatching emptyList()
                val json = JSONObject(res.body?.string().orEmpty())
                if (json.optInt("code", -1) != 0) return@runCatching emptyList()
                val arr = json.optJSONObject("data")?.optJSONArray("list")
                    ?: return@runCatching emptyList()
                (0 until arr.length()).mapNotNull { i ->
                    arr.optJSONObject(i)?.let { runCatching { map(it) }.getOrNull() }
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun parseTrack(o: JSONObject): Track {
        val guid = o.optString("guid")
        val albumObj = o.optJSONObject("album")
        val spec = o.optJSONObject("audioSpec")
        val bitDepth = spec?.optInt("bitDepth") ?: 0
        val rawCodec = spec?.optString("codec").orEmpty().ifBlank { "flac" }
        val codec = rawCodec.uppercase()

        return Track(
            id = guid,
            title = o.optString("title").ifBlank { "未知曲目" },
            artist = joinArtists(o).ifBlank { "未知歌手" },
            album = albumObj?.optString("name").orEmpty().ifBlank { "未知专辑" },
            albumId = albumObj?.optString("guid").orEmpty(),
            durationMs = o.optLong("duration", 0L),
            palette = paletteOf(guid),
            coverUri = coverUrl(o.optString("coverId"), 320)
                ?: albumObj?.optString("coverId")?.let { coverUrl(it, 320) },
            streamUri = if (guid.isBlank()) null else streamUrl(guid),
            format = if (bitDepth > 0) "$codec ${bitDepth}bit" else codec,
            genre = joinGenres(o),
            codec = rawCodec.lowercase(),
            bitrateBps = spec?.optInt("bitrate") ?: 0,
            sampleRateHz = spec?.optInt("sampleRate") ?: 0,
            channels = spec?.optInt("channel") ?: 0,
            bitDepth = bitDepth,
            sizeBytes = spec?.optLong("size") ?: 0L,
        )
    }

    private fun joinGenres(o: JSONObject): String {
        val arr = o.optJSONArray("genres") ?: return ""
        return (0 until arr.length())
            .mapNotNull { arr.optJSONObject(it)?.optString("name")?.takeIf { n -> n.isNotBlank() } }
            .firstOrNull()
            .orEmpty()
    }

    private fun joinArtists(o: JSONObject): String {
        val arr = o.optJSONArray("artists") ?: return ""
        return (0 until arr.length())
            .mapNotNull { arr.optJSONObject(it)?.optString("name")?.takeIf { n -> n.isNotBlank() } }
            .joinToString(" / ")
    }

    private fun paletteOf(key: String): Int {
        val h = key.hashCode()
        return ((h % 8) + 8) % 8
    }

    companion object {
        private val JSON = "application/json; charset=utf-8".toMediaType()

        fun sha256(s: String): String = MessageDigest.getInstance("SHA-256")
            .digest(s.toByteArray(Charsets.UTF_8))
            // 注意：Byte 是有符号的，"%02x".format(byte) 会输出 ffffffxx，必须先 and 0xFF
            .joinToString("") { "%02x".format(it.toInt() and 0xFF) }

        /** 允许只填 IP 或 IP:端口，统一补协议与默认端口 5667 */
        fun normalizeHost(input: String): String {
            var h = input.trim().trimEnd('/')
            if (h.isEmpty()) return ""
            if (!h.startsWith("http://") && !h.startsWith("https://")) h = "https://$h"
            val afterScheme = h.substringAfter("://")
            if (!afterScheme.contains(':')) h = "$h:5667"
            return h
        }
    }
}
