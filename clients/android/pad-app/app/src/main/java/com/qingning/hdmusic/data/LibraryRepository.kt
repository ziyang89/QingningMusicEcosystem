package com.qingning.hdmusic.data

import android.content.Context
import com.qingning.eco.client.CastLive
import com.qingning.eco.client.CastPushResult
import com.qingning.eco.client.CastState
import com.qingning.eco.client.CastStatusInfo
import com.qingning.eco.client.LibraryCacheCodec
import com.qingning.eco.client.Playlist
import com.qingning.eco.client.PlaylistDetail
import com.qingning.eco.client.QnBackend
import com.qingning.eco.client.QnRouter
import com.qingning.eco.client.SessionRecord
import com.qingning.hdmusic.data.model.Track
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import com.qingning.eco.client.TrackEnrich

/**
 * 会话与音乐库访问层（M2：底层是共享模块 qn-client，单后端 = 青柠音乐服务端）。
 *
 *  - 连接：用户输入地址 → `GET /api/v1/health` 探测确认是青柠音乐服务端 → 登录拿 token →
 *    `QnRouter` 拉 `/api/v1/network` 端点并并行探测选最快线路。
 *  - 选路 / 端点缓存 / 换域名 / 换服务端 / 连续失败剔除：全部由 [QnRouter] 负责；
 *    这里只做 Android 侧持久化（[PrefsSessionStore] / [PrefsEndpointStore]）与生命周期衔接。
 *  - 媒体请求（播放器 / 封面 / 缓存下载）经 [Net.insecureClient] 拦截器读取 [mediaBase] / [authToken]，
 *    选路切换端点后 Track 里的虚拟域名地址无需重建。
 */
object LibraryRepository {

    private var appContext: Context? = null
    private var sessionStore: PrefsSessionStore? = null
    private val netScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Application context（init 时拿到）；曲库快照读取需要 */
    val context: Context? get() = appContext

    /** 选路器（端点探测 / 缓存 / 换域名检测），init 后可用 */
    lateinit var router: QnRouter
        private set

    /** 青柠音乐服务端后端，init 后可用 */
    lateinit var qn: QnBackend
        private set

    /** 服务端展示名（首页/设置页文案用） */
    val serverLabel: String
        get() = if (::qn.isInitialized) qn.serverName.ifBlank { qn.label } else "青柠音乐"

    /**
     * 曲库快照的稳定键：按 serverId 归属（`qn:<serverId>`）
     * （选路切换端点后 host 会变，但仍是同一台服务端，快照不该作废）。
     */
    fun cacheKey(): String = LibraryCacheCodec.keyOf(if (::qn.isInitialized) qn.serverId else "", host)

    @Volatile
    var host: String = ""
        private set
    @Volatile
    var username: String = ""
        private set

    val hasSession: Boolean get() = ::qn.isInitialized && qn.isReady

    /** 当前选中的端点基地址（媒体虚拟域名改写目标） */
    val mediaBase: String
        get() = if (::qn.isInitialized) qn.host else ""

    /** 当前 token（播放器 / 封面 / 缓存下载附加鉴权用） */
    val authToken: String?
        get() = if (::qn.isInitialized) qn.token else null

    /** 当前线路（设置页展示选路结果用）："局域网直连" / "公网连接" / "" */
    val routeLabel: String
        get() = when {
            !::router.isInitialized -> ""
            router.current?.kind == "lan" -> "局域网直连"
            router.current != null -> "公网连接"
            else -> ""
        }

    fun init(context: Context) {
        appContext = context.applicationContext
        if (sessionStore != null) return
        val ctx = context.applicationContext
        val store = PrefsSessionStore(ctx)
        sessionStore = store
        router = QnRouter(
            store = PrefsEndpointStore(ctx),
            onPersist = { persistSession() },
            onServerChanged = { handleServerChanged() },
        )
        qn = QnBackend(router)
        val rec = store.load() ?: return
        if (rec.host.isBlank()) return
        username = rec.username
        qn.restoreSession(
            serverId = rec.serverId,
            name = rec.serverName,
            endpoints = rec.endpoints,
            currentUrl = rec.currentUrl.ifBlank { rec.host },
            token = rec.token,
        )
        host = qn.host.ifBlank { rec.host }
    }

    /** 把当前会话 / 端点写回 SharedPreferences（router 选路变化与业务登录后调用） */
    private fun persistSession() {
        val store = sessionStore ?: return
        if (!::qn.isInitialized) return
        host = qn.host.ifBlank { host }
        store.save(
            SessionRecord(
                host = qn.host,
                username = username,
                token = qn.token,
                serverId = qn.serverId,
                serverName = qn.serverName,
                endpoints = qn.endpoints,
                currentUrl = qn.host,
            )
        )
    }

    /** 发现 serverId 变成另一台服务端（同一地址换了服务 / 域名被抢注）：旧 token 立即作废 */
    private fun handleServerChanged() {
        if (::qn.isInitialized) qn.clearToken()
        sessionStore?.clearToken()
    }

    /** 登录并保存会话；失败抛异常（消息可直接展示给用户） */
    suspend fun connect(hostInput: String, user: String, password: String) {
        val raw = hostInput.trim()
        require(raw.isNotBlank()) { "请填写服务器地址" }
        val base = QnBackend.candidateBase(raw)
        require(base.isNotBlank()) { "服务器地址格式不正确" }
        if (!QnBackend.probeHealth(base)) {
            throw IllegalStateException("未找到青柠音乐服务端（请检查地址与端口，默认 58300）")
        }
        val dev = sessionStore?.deviceId() ?: "qnhd-android"
        val prevUser = username
        username = user
        qn.configure(base, null)
        qn.clearToken()
        try {
            qn.login(user, password, dev)
        } catch (e: Exception) {
            username = prevUser
            throw e
        }
        host = qn.host
        persistSession()
    }

    /**
     * 扫码登录（服务端 0.3.12）：手机端在「扫一扫」里确认后，服务端给本端签发一次性会话 token；
     * 这里用它与 [connect] 相同的收尾接管会话（账号名来自轮询返回的 user；密码不经过本机）。
     */
    suspend fun connectWithToken(hostInput: String, token: String, user: String) {
        val raw = hostInput.trim()
        require(raw.isNotBlank()) { "请填写服务器地址" }
        val base = QnBackend.candidateBase(raw)
        require(base.isNotBlank()) { "服务器地址格式不正确" }
        val prevUser = username
        username = user
        qn.configure(base, null)
        qn.clearToken()
        try {
            // 统一入口：探测服务端 → 拉端点 → 写入扫码换来的 token → 选路 → 落盘（qn-client）
            qn.connectWithLoginToken(base, token)
        } catch (e: Exception) {
            username = prevUser
            throw e
        }
        host = qn.host
        persistSession()
    }

    /** 自助修改登录密码（服务端 0.3.10）：成功后该账号其他会话失效，当前会话保留；返回被踢下线会话数 */
    suspend fun changePassword(oldPassword: String, newPassword: String): Int = qn.changePassword(oldPassword, newPassword)

    suspend fun loadTracks(page: Int = 1, size: Int = 500): List<Track> = qn.tracks(page, size)

    suspend fun loadLyric(trackId: String): String? = runCatching { qn.lyric(trackId) }.getOrNull()

    /** 单曲按需补全（封面 / 歌词）：由服务端在线匹配；失败返回 null */
    suspend fun enrichTrack(trackId: String): TrackEnrich? =
        runCatching { qn.enrichTrack(trackId) }.getOrNull()

    /** 服务端转码：记录档位（progressive 直链）；失败返回 false（上层自动降档） */
    suspend fun transcode(trackId: String, codec: String, bitrate: Int): Boolean =
        runCatching { qn.prepareTranscode(trackId, codec, bitrate) != null }.getOrDefault(false)

    /** 当前曲目的转码播放地址（progressive transcode 直链，虚拟媒体域名） */
    fun transcodePlayUrl(trackId: String): String? = qn.transcodePlayUrl(trackId)

    suspend fun transcodeQuit(trackId: String): Boolean =
        runCatching { qn.transcodeQuit(trackId) }.getOrDefault(false)

    /** 收藏 ID：失败直接抛错，调用方据此保留旧状态（不能把失败当空收藏） */
    suspend fun loadFavoriteIds(): Set<String> = qn.favoriteIds()

    /** 服务端播放历史（只用于判断「听过哪些」）；失败直接抛错，调用方保留旧历史 */
    suspend fun loadHistory(): List<Track> = qn.playHistory(200)

    suspend fun setFavorite(trackId: String, on: Boolean): Boolean =
        runCatching { qn.setFavorite(trackId, on) }.getOrDefault(false)

    /** 有会话时静默恢复，失败不打扰（下次打开再试） */
    /** 恢复已有会话时先拉首页；失败直接抛错，由调用方保留本地快照（不能当作空曲库） */
    suspend fun tryRestoreTracks(): List<Track> = qn.tracks(1, 500)

    /** 上次保存的服务器地址 / 账号（连接页预填与显示用；登出后仍保留，密码从不落盘） */
    fun savedHost(): String = sessionStore?.load()?.host.orEmpty()
    fun savedUser(): String = sessionStore?.load()?.username.orEmpty()

    // ---- 小爱音箱流转（服务端代理米家音箱：绑定/选音箱在网页端「设置 → 小爱音箱」完成）----

    /** 本地快照：小米账号是否已登录、选中的音箱、占用锁、最近流转 */
    suspend fun castStatus(): CastState = qn.castStatus()

    /** 实时探测音箱（流转模式下约 1 秒一次；占用者调用同时续占用心跳） */
    suspend fun castLive(): CastLive = qn.castLive()

    /** 把某首推给小爱音箱（被其他用户占用时抛 Conflict 异常，消息可直接展示） */
    suspend fun castPlay(trackId: String): CastPushResult = qn.castPlay(trackId)

    /** 上传/同步服务端托管队列；playNow=true 推当前曲并开启服务端自动切歌（旧服务端自动回退单机推流） */
    suspend fun castQueue(trackIds: List<String>, index: Int, currentTrackId: String, mode: String, playNow: Boolean): CastPushResult =
        qn.castQueue(trackIds, index, currentTrackId, mode, playNow)

    suspend fun castPause(): CastStatusInfo = qn.castPause()
    suspend fun castResume(): CastStatusInfo = qn.castResume()
    suspend fun castStop(): CastStatusInfo = qn.castStop()

    suspend fun castVolume(volume: Int): Int = qn.castVolume(volume)

    // ---- 歌单（服务端 0.3.10）----

    suspend fun playlists(): List<Playlist> = qn.playlists()
    suspend fun playlist(id: String): PlaylistDetail = qn.playlist(id)
    suspend fun createPlaylist(name: String, description: String? = null): Playlist = qn.createPlaylist(name, description)
    suspend fun updatePlaylist(id: String, name: String? = null, description: String? = null): Playlist =
        qn.updatePlaylist(id, name, description)
    suspend fun deletePlaylist(id: String) = qn.deletePlaylist(id)
    suspend fun addPlaylistTracks(id: String, trackIds: List<String>): Int = qn.addPlaylistTracks(id, trackIds)
    suspend fun removePlaylistTrack(id: String, trackId: String): Boolean = qn.removePlaylistTrack(id, trackId)
    suspend fun reorderPlaylistTracks(id: String, trackIds: List<String>): Playlist =
        qn.reorderPlaylistTracks(id, trackIds)

    /** 系统网络变化（Wi-Fi ↔ 蜂窝）/ 回前台：重新发现与选路（后台进行，不阻塞） */
    fun onNetworkChanged() {
        if (!hasSession) return
        netScope.launch { runCatching { qn.onNetworkChanged() } }
    }

    fun logout() {
        qn.clearToken()
        sessionStore?.clearToken()
        host = ""
        username = ""
    }
}
