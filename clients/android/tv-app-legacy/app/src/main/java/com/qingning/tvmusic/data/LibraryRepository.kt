package com.qingning.tvmusic.data

import android.content.Context
import android.content.SharedPreferences
import com.qingning.tvmusic.data.model.Track
import com.qingning.eco.client.Endpoint
import com.qingning.eco.client.SessionRecord
import com.qingning.eco.client.SessionStore
import com.qingning.eco.client.EndpointStore
import com.qingning.eco.client.CachedEndpoint
import java.util.UUID
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import com.qingning.eco.client.TrackEnrich

/**
 * 会话与音乐库访问层：负责 host/token 的持久化，以及一次连接后的库加载。
 * 只保存 host、user、token、deviceId；密码永不落盘。
 */
object LibraryRepository {

    private var prefs: SharedPreferences? = null
    private var appContext: Context? = null

    private var sessionStore: SessionStore? = null
    private var endpointStore: EndpointStore? = null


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
        val app = context.applicationContext
        prefs = app.getSharedPreferences("fncar", Context.MODE_PRIVATE)
        val store = app.getSharedPreferences("qn_session", Context.MODE_PRIVATE)
        val sessions = app.getSharedPreferences("fncar", Context.MODE_PRIVATE)
        if (store.getString("host", "").isNullOrBlank() && sessions.getString("backend", null) == "qn") {
            val oldHost = sessions.getString("host", "").orEmpty()
            val oldToken = sessions.getString("token", "").orEmpty()
            if (oldHost.isNotBlank() && oldToken.isNotBlank()) {
                store.edit()
                    .putString("host", oldHost)
                    .putString("user", sessions.getString("user", "").orEmpty())
                    .putString("token", oldToken)
                    .putString("serverId", sessions.getString("serverId", "").orEmpty())
                    .putString("serverName", sessions.getString("serverName", "").orEmpty())
                    .putString("endpoints", normalizeEndpoints(sessions.getString("endpoints", "").orEmpty()))
                    .putString("currentUrl", oldHost)
                    .apply()
            }
        }
        sessionStore = AndroidSessionStore(app)
        endpointStore = AndroidEndpointStore(app)
        val rec = sessionStore?.load()
        api.backend.router.setStore(endpointStore ?: AndroidEndpointStore(app))
        host = rec?.host.orEmpty()
        username = rec?.username.orEmpty()
        if (!rec?.token.isNullOrBlank() && host.isNotBlank()) {
                api.restoreSession(rec?.serverId.orEmpty(), rec?.serverName.orEmpty(), rec?.endpoints.orEmpty(), rec?.currentUrl?.ifBlank { host } ?: host, rec?.token)
        } else if (host.isNotBlank()) {
            api.configure(host, null)
        }
    }

    private fun deviceId(): String = sessionStore?.deviceId() ?: UUID.randomUUID().toString().replace("-", "")

    private fun normalizeEndpoints(raw: String): String {
        if (raw.isBlank()) return "[]"
        return runCatching {
            val endpoints = Json { ignoreUnknownKeys = true }
                .decodeFromString(ListSerializer(Endpoint.serializer()), raw)
            Json { encodeDefaults = true }.encodeToString(ListSerializer(Endpoint.serializer()), endpoints)
        }.getOrDefault("[]")
    }

    /** 登录并保存会话；失败抛异常（消息可直接展示给用户） */
    suspend fun connect(hostInput: String, user: String, password: String) {
        val h = FnMusicApi.normalizeHost(hostInput)
        require(h.isNotBlank()) { "请填写服务器地址" }
        require(com.qingning.eco.client.QnBackend.probeHealth(h)) {
            "未找到青柠音乐服务端（请检查地址与端口，默认 58300）"
        }
        api.backend.router.setStore(endpointStore ?: AndroidEndpointStore(appContext ?: error("LibraryRepository.init must run first")))
        api.configure(h, null)
        val token = api.login(user, password, deviceId())
        val backend = api.backend
        sessionStore?.save(
            SessionRecord(
                host = backend.host,
                username = user,
                token = token,
                serverId = backend.serverId,
                serverName = backend.serverName,
                endpoints = backend.endpoints,
                currentUrl = backend.host,
            )
        )
        sessionStore?.load()?.let { saved ->
            endpointStore?.save(saved.serverId, backend.router.cachedEndpoints())
        }
        host = backend.host
        username = user
    }

    /**
     * 扫码登录（服务端统一扫码登录）：手机端在「我的 → 扫一扫」确认后，服务端给电视签发一次性会话 token；
     * 这里用它与 [connect] 相同的收尾接管会话（账号名来自轮询返回的 user；密码不经过电视）。
     */
    suspend fun connectWithToken(hostInput: String, token: String, user: String) {
        val h = FnMusicApi.normalizeHost(hostInput)
        require(h.isNotBlank()) { "请填写服务器地址" }
        require(com.qingning.eco.client.QnBackend.probeHealth(h)) {
            "未找到青柠音乐服务端（请检查地址与端口，默认 58300）"
        }
        api.backend.router.setStore(endpointStore ?: AndroidEndpointStore(appContext ?: error("LibraryRepository.init must run first")))
        api.configure(h, null)
        val t = api.loginWithToken(h, token)
        val backend = api.backend
        sessionStore?.save(
            SessionRecord(
                host = backend.host,
                username = user,
                token = t,
                serverId = backend.serverId,
                serverName = backend.serverName,
                endpoints = backend.endpoints,
                currentUrl = backend.host,
            )
        )
        sessionStore?.load()?.let { saved ->
            endpointStore?.save(saved.serverId, backend.router.cachedEndpoints())
        }
        host = backend.host
        username = user
    }

    suspend fun loadTracks(page: Int = 1, size: Int = 500): List<Track> = api.tracks(page, size)

    suspend fun loadLyric(trackGuid: String): String? = runCatching { api.lyric(trackGuid) }.getOrNull()

    /** 单曲按需补全（封面 / 歌词）：由服务端在线匹配；失败返回 null */
    suspend fun enrichTrack(trackId: String): TrackEnrich? =
        runCatching { api.enrichTrack(trackId) }.getOrNull()

    /** 服务端转码：按 codec/bitrate 起 HLS 任务；失败返回 false（上层自动降档） */
    suspend fun transcode(trackGuid: String, codec: String, bitrate: Int): Boolean =
        runCatching { api.transcode(trackGuid, codec, bitrate) }.getOrDefault(false)

    suspend fun transcodeHeartbeat(trackGuid: String): Boolean =
        runCatching { api.transcodeHeartbeat(trackGuid) }.getOrDefault(false)

    suspend fun transcodeQuit(trackGuid: String): Boolean =
        runCatching { api.transcodeQuit(trackGuid) }.getOrDefault(false)

    suspend fun loadFavoriteIds(): Set<String> = api.favoriteIds()

    /** 服务端播放历史（无时间戳，只用于判断「听过哪些」） */
    suspend fun loadHistory(): List<Track> = api.playHistory(200)

    suspend fun setFavorite(trackGuid: String, on: Boolean): Boolean =
        runCatching { api.setFavorite(trackGuid, on) }.getOrDefault(false)

    /** 上次保存的服务器地址 / 账号（连接页预填与显示用；登出后仍保留） */
    fun savedHost(): String = sessionStore?.load()?.host.orEmpty()
    fun savedUser(): String = sessionStore?.load()?.username.orEmpty()

    /** 有会话时静默恢复，失败不打扰（下次打开再试） */
    suspend fun tryRestoreTracks(): List<Track> = api.tracks()

    fun logout() {
        api.clearToken()
        sessionStore?.clearToken()
        host = ""
        username = ""
    }

    private class AndroidSessionStore(private val app: Context) : SessionStore {
        private val store = app.getSharedPreferences("qn_session", Context.MODE_PRIVATE)
        private val fallback = app.getSharedPreferences("fncar", Context.MODE_PRIVATE)

        override fun load(): SessionRecord? {
            val h = store.getString("host", "").orEmpty()
            if (h.isBlank()) return null
            val endpoints = runCatching {
                Json { ignoreUnknownKeys = true }.decodeFromString(
                    ListSerializer(Endpoint.serializer()), store.getString("endpoints", "[]").orEmpty()
                )
            }.getOrDefault(emptyList())
            return SessionRecord(
                host = h,
                username = store.getString("user", "").orEmpty(),
                token = store.getString("token", "")?.takeIf { it.isNotBlank() },
                serverId = store.getString("serverId", "").orEmpty(),
                serverName = store.getString("serverName", "").orEmpty(),
                endpoints = endpoints,
                currentUrl = store.getString("currentUrl", "").orEmpty(),
            )
        }

        override fun save(record: SessionRecord) {
            store.edit()
                .putString("host", record.host)
                .putString("user", record.username)
                .putString("token", record.token.orEmpty())
                .putString("serverId", record.serverId)
                .putString("serverName", record.serverName)
                .putString("endpoints", Json { encodeDefaults = true }.encodeToString(ListSerializer(Endpoint.serializer()), record.endpoints))
                .putString("currentUrl", record.currentUrl)
                .apply()
        }

        override fun clearToken() { store.edit().putString("token", "").apply() }

        override fun deviceId(): String {
            fallback.getString("deviceId", null)?.takeIf { it.isNotBlank() }?.let { return it }
            val id = UUID.randomUUID().toString().replace("-", "")
            fallback.edit().putString("deviceId", id).apply()
            return id
        }
    }

    private class AndroidEndpointStore(context: Context) : EndpointStore {
        private val prefs = context.applicationContext.getSharedPreferences("qn_endpoints", Context.MODE_PRIVATE)

        override fun load(serverId: String): List<CachedEndpoint> {
            if (serverId.isBlank()) return emptyList()
            return runCatching {
                Json { ignoreUnknownKeys = true }.decodeFromString(
                    ListSerializer(CachedEndpoint.serializer()), prefs.getString("ep:$serverId", "[]").orEmpty()
                )
            }.getOrDefault(emptyList())
        }

        override fun save(serverId: String, entries: List<CachedEndpoint>) {
            if (serverId.isBlank()) return
            val text = Json { encodeDefaults = true }.encodeToString(ListSerializer(CachedEndpoint.serializer()), entries)
            prefs.edit().putString("ep:$serverId", text).apply()
        }
    }
}
