package com.qingning.tvmusic.data

import android.content.Context
import android.content.SharedPreferences
import com.qingning.tvmusic.data.model.Track
import java.util.UUID

/**
 * 会话与音乐库访问层：负责 host/token 的持久化，以及一次连接后的库加载。
 * 只保存 host、user、token、deviceId；密码永不落盘。
 */
object LibraryRepository {

    private const val PREF = "fncar"
    private var prefs: SharedPreferences? = null
    private var appContext: Context? = null

    /** Application context（init 时拿到）；曲库快照读取需要 */
    val context: Context? get() = appContext

    val api = FnMusicApi()

    var host: String = ""
        private set
    var username: String = ""
        private set

    val hasSession: Boolean get() = api.isReady

    fun init(context: Context) {
        appContext = context.applicationContext
        if (prefs != null) return
        val p = context.applicationContext.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        prefs = p
        host = p.getString("host", "").orEmpty()
        username = p.getString("user", "").orEmpty()
        val token = p.getString("token", "").orEmpty()
        if (host.isNotBlank() && token.isNotBlank()) api.configure(host, token)
    }

    private fun deviceId(): String {
        val p = prefs ?: return "fncar-android"
        p.getString("deviceId", null)?.takeIf { it.isNotBlank() }?.let { return it }
        val id = UUID.randomUUID().toString().replace("-", "")
        p.edit().putString("deviceId", id).apply()
        return id
    }

    /** 登录并保存会话；失败抛异常（消息可直接展示给用户） */
    suspend fun connect(hostInput: String, user: String, password: String) {
        val h = FnMusicApi.normalizeHost(hostInput)
        require(h.isNotBlank()) { "请填写 NAS 地址" }
        api.configure(h, null)
        val token = api.login(user, password, deviceId())
        prefs?.edit()
            ?.putString("host", h)
            ?.putString("token", token)
            ?.putString("user", user)
            ?.apply()
        host = h
        username = user
    }

    suspend fun loadTracks(page: Int = 1): List<Track> = api.tracks(page)

    suspend fun loadLyric(trackGuid: String): String? = runCatching { api.lyric(trackGuid) }.getOrNull()

    /** 服务端转码：按 codec/bitrate 起 HLS 任务；失败返回 false（上层自动降档） */
    suspend fun transcode(trackGuid: String, codec: String, bitrate: Int): Boolean =
        runCatching { api.transcode(trackGuid, codec, bitrate) }.getOrDefault(false)

    suspend fun transcodeHeartbeat(trackGuid: String): Boolean =
        runCatching { api.transcodeHeartbeat(trackGuid) }.getOrDefault(false)

    suspend fun transcodeQuit(trackGuid: String): Boolean =
        runCatching { api.transcodeQuit(trackGuid) }.getOrDefault(false)

    suspend fun loadFavoriteIds(): Set<String> = runCatching { api.favoriteIds() }.getOrDefault(emptySet())

    /** 服务端播放历史（无时间戳，只用于判断「听过哪些」） */
    suspend fun loadHistory(): List<Track> = runCatching { api.playHistory(200) }.getOrDefault(emptyList())

    suspend fun setFavorite(trackGuid: String, on: Boolean): Boolean =
        runCatching { api.setFavorite(trackGuid, on) }.getOrDefault(false)

    /** 有会话时静默恢复，失败不打扰（下次打开再试） */
    suspend fun tryRestoreTracks(): List<Track> = runCatching { api.tracks() }.getOrDefault(emptyList())

    /** 上次保存的 NAS 地址 / 账号（连接页预填与显示用；登出后仍保留，密码从不落盘） */
    fun savedHost(): String = prefs?.getString("host", "").orEmpty()
    fun savedUser(): String = prefs?.getString("user", "").orEmpty()

    fun logout() {
        api.clearToken()
        prefs?.edit()?.remove("token")?.apply()
        host = ""
        username = ""
    }
}
