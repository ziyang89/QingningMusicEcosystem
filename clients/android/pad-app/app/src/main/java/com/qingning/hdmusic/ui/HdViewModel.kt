package com.qingning.hdmusic.ui

import android.content.Context
import android.util.Log
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.MediaItem
import com.qingning.hdmusic.data.AudioCache
import com.qingning.hdmusic.data.LibraryCache
import com.qingning.hdmusic.data.LibraryRepository
import com.qingning.hdmusic.data.Lrc
import com.qingning.hdmusic.data.LyricLine
import com.qingning.hdmusic.data.OnlineAssets
import com.qingning.hdmusic.data.PlayLog
import com.qingning.hdmusic.data.Recommender
import com.qingning.eco.client.CastLast
import com.qingning.eco.client.CastQueueInfo
import com.qingning.eco.client.CastState
import com.qingning.eco.client.CastStatusInfo
import com.qingning.eco.client.CastStopOutcome
import com.qingning.eco.client.Playlist
import com.qingning.eco.client.PlaylistDetail
import com.qingning.eco.client.loadAllTrackPages
import com.qingning.eco.client.stopCastWithTimeout
import com.qingning.hdmusic.data.model.LinkState
import com.qingning.hdmusic.data.model.groupByArtist
import com.qingning.hdmusic.data.model.Track
import com.qingning.hdmusic.playback.CastControl
import com.qingning.hdmusic.playback.CastShadow
import com.qingning.hdmusic.playback.PlayMode
import com.qingning.hdmusic.playback.PlaybackBridge
import com.qingning.hdmusic.ui.components.formatBytes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

enum class Dest(val label: String) {
    Home("首页"),
    Library("音乐库"),
    Search("搜索"),
    Settings("设置"),
}

/**
 * 全屏/半屏覆盖层。
 * [PlayerQueue] 表示「播放页上弹出的队列」：底下的 PlayerScreen 保持可见不重建，
 * 收起队列只回到播放页，而不是掉回首页。
 */
enum class Overlay { None, Player, Queue, PlayerQueue, Lyrics }

/** 「最近添加」分类最多列多少首（曲库本身按 createdAt desc 返回，取前 N 就是最近添加） */
private const val RECENT_LIMIT = 50

/** 音乐库排序（点排序胶囊在四种间轮换） */
enum class LibrarySort(val label: String) {
    Recent("按最近添加"),
    Title("按歌名"),
    Artist("按歌手"),
    Duration("按时长");

    fun next(): LibrarySort = values()[(ordinal + 1) % values().size]
}

/** 曲库还没加载完时的占位曲目：界面各处都能安全读 [HdViewModel.current]，不会崩也不会显示假歌名 */
private val Placeholder = Track(
    id = "",
    title = "暂无曲目",
    artist = "青柠音乐",
    album = "",
    albumId = "",
    durationMs = 0L,
    palette = 0,
    format = "",
)

/**
 * 平板端唯一状态容器。
 * 播放类方法先改 UI 状态再落到 [PlaybackBridge]，两者用 [lastCommandAt] 防抖，
 * 避免轮询把过期的播放器位置/下标写回界面。
 */
class HdViewModel : ViewModel() {

    /**
     * 有会话时首帧就按「已连接」算：否则每次冷启动都会先闪一帧连接页（看起来像掉登录 / 要重新载入），
     * 等 LaunchedEffect 里的 restoreSession 把 link 改回 Online 才切回来。
     * LibraryRepository.init 在 FnHdApp.onCreate 里已经跑过，这里读 hasSession 是安全的。
     */
    var link by mutableStateOf<LinkState>(
        if (LibraryRepository.hasSession) {
            LinkState.Online(LibraryRepository.host, LibraryRepository.username)
        } else {
            LinkState.Disconnected
        }
    )
        private set

    var dest by mutableStateOf(Dest.Home)
    var overlay by mutableStateOf(Overlay.None)

    /** 真实曲库（全量 5112 首）；连接前为空 */
    var tracks by mutableStateOf<List<Track>>(emptyList())
        private set

    /** 当前播放队列（载入曲库时随机打乱，所以每次打开第一首都不一样） */
    var queue by mutableStateOf<List<Track>>(emptyList())
        private set
    var index by mutableStateOf(0)
        private set

    var playing by mutableStateOf(false)
        private set
    var positionMs by mutableStateOf(0L)
        private set

    /** 播放器上报的真实时长；为 0 时回落到曲目元数据 */
    var playerDurationMs by mutableStateOf(0L)
        private set

    /** 收藏曲目 id（来自服务端 /api/v1/favorites，增删实时同步服务端） */
    var favorites by mutableStateOf<Set<String>>(emptySet())
        private set

    // ---- 歌单（服务端 0.3.10）----

    /** 我的歌单（按最近更新倒序）；音乐库「歌单」分类展示 */
    var playlists by mutableStateOf<List<Playlist>>(emptyList())
        private set

    /** 当前打开的歌单详情；非 null 时音乐库右侧整页显示歌单详情 */
    var playlistDetail by mutableStateOf<PlaylistDetail?>(null)
        private set

    /** 歌单操作进行中（删除 / 移出等防重复点击） */
    var playlistBusy by mutableStateOf(false)
        private set

    /** 要添加到歌单的曲目（非 null 时显示「添加到歌单」弹窗） */
    var playlistPickerTrack by mutableStateOf<Track?>(null)
        private set

    /** 播放模式：列表循环 / 单曲循环 / 随机播放；落盘到 SharedPreferences，重启后保持 */
    var playMode by mutableStateOf(PlayMode.ListLoop)
        private set


    /** 定时关闭：截止时间戳（0 = 未开启）；[sleepAfterTrack] = 播完当前歌曲后退出应用 */
    var sleepUntilMs by mutableStateOf(0L)
        private set

    /** 定时关闭：本次定时总时长（毫秒，弹窗进度条用） */
    var sleepTotalMs by mutableStateOf(0L)
        private set

    /** 定时关闭：剩余毫秒（轮询里更新，弹窗倒计时实时显示） */
    var sleepLeftMs by mutableStateOf(0L)
        private set

    /** 定时关闭：选中的分钟数（快捷时长高亮用；0 = 非定时模式） */
    var sleepPresetMin by mutableStateOf(0)
        private set

    /** 定时关闭：是否为自定义时长（「开始」按钮显示「使用中」，快捷时长不高亮） */
    var sleepCustom by mutableStateOf(false)
        private set

    /** 定时关闭：自定义步进值（分钟，1–720；−/+ 每次 5 分钟，也可直接输入） */
    var sleepCustomMin by mutableStateOf(45)
        private set

    /** 定时关闭：播完当前歌曲后退出应用（跟踪目标曲目 id；手动切歌后改为跟踪新曲，自然播完才触发） */
    var sleepAfterTrack by mutableStateOf(false)
        private set

    /** 定时关闭：剩余分钟数（取整显示用） */
    var sleepRemainMin by mutableStateOf(0)
        private set

    /** 定时关闭是否生效中（任一模式） */
    val sleepTimerOn: Boolean get() = sleepUntilMs > 0L || sleepAfterTrack

    /** 定时关闭到点退出应用的请求计数：AppRoot 观察到它变化后结束 Activity */
    var exitAppTick by mutableStateOf(0)
        private set

    /** 定时关闭「播完当前歌曲」当前跟踪的曲目 id（开启时那首；手动切歌后更新为新曲） */
    private var sleepTrackId: String? = null

    /** 落盘用（Toast 提示与读写模式偏好），connect / restoreSession 时拿到 */
    private var appContext: Context? = null

    private companion object {
        const val PREF_PLAY_MODE = "fncar_play_mode"
        const val KEY_PLAY_MODE = "mode"

        /** 会话快照：进程被杀后回到 App 能接着上次那首、那个位置播，而不是重新洗牌 */
        const val PREF_SESSION = "fncar_session"
        const val KEY_SESSION_TRACK = "track"
        const val KEY_CAST_BG_ASK = "castBgAskAt"
        /** 位置读数连续多久不前进就判为「冻结 = 已暂停」（有的型号按键 / 语音暂停后仍回报播放中）；按时间计 */
        const val CAST_FROZEN_MS = 4000L
        const val KEY_SESSION_POS = "pos"
        const val KEY_SESSION_PLAYING = "playing"
        const val KEY_SESSION_REC = "rec"

        /** 定时关闭：自定义时长范围（分钟） */
        const val SLEEP_MIN_MINUTES = 1
        const val SLEEP_MAX_MINUTES = 720

        /** 定时关闭退出前停掉小爱流转的等待上限：超时未确认则明确提示，不假装已停 */
        const val CAST_STOP_TIMEOUT_MS = 5_000L
    }

    private fun loadPlayMode(ctx: Context) {
        appContext = ctx.applicationContext
        val saved = appContext!!.getSharedPreferences(PREF_PLAY_MODE, Context.MODE_PRIVATE)
            .getString(KEY_PLAY_MODE, null)
        playMode = PlayMode.fromName(saved)
    }

    private fun persistPlayMode() {
        appContext?.getSharedPreferences(PREF_PLAY_MODE, Context.MODE_PRIVATE)
            ?.edit()?.putString(KEY_PLAY_MODE, playMode.name)?.apply()
    }

    // ---- 小爱音箱流转（服务端代理米家音箱：平板只发指令，声音从音箱出；绑定/选音箱在网页端完成）----

    /** 是否处于流转模式：本机静音，播放/暂停/上下首/进度都跟小爱音箱同步 */
    var castOn by mutableStateOf(false)
        private set

    /** 流转模式下音箱是否在播 */
    var castPlaying by mutableStateOf(false)
        private set

    /** 目标音箱名（来自服务端 /api/v1/cast/status 或推送返回） */
    var castDeviceName by mutableStateOf("")
        private set

    /** 流转弹层是否打开（左栏 / 播放页的「流转到小爱」胶囊共用） */
    var castSheetOpen by mutableStateOf(false)
        private set

    /** 服务端流转快照（账号是否登录 / 选中的音箱 / 占用锁）；打开弹层时拉一次 */
    var castState by mutableStateOf<CastState?>(null)
        private set

    /** 当前账号是否允许流转到小爱音箱（管理员可在网页端账号管理按账号关闭；默认允许，拉取失败保留上次值） */
    var castAllowed by mutableStateOf(true)
        private set

    /** 弹层里的提示 / 失败原因 */
    var castMessage by mutableStateOf("")
        private set

    /** 推送请求进行中 */
    var castBusy by mutableStateOf(false)
        private set

    /** 弹层正在读取服务端状态 */
    var castLoading by mutableStateOf(false)
        private set

    /** 小爱音箱音量 0–100（null = 还没读到）；拖动音量条时本地先行，松手后提交给服务端 */
    var castVolume by mutableStateOf<Int?>(null)
        private set

    /** 正在拖音量条（拖动期间不被轮询回报 / 提交结果覆盖） */
    var castVolumeDragging by mutableStateOf(false)
        private set

    /** 本机媒体音量 0–100（流转弹窗「本机」模式下的音量条；映射系统 STREAM_MUSIC 档位） */
    var localVolume by mutableStateOf(50)
        private set

    // 流转同步基线：token 防串台（上一条推流的探测结果不套到新曲上）；位置 = posBase + (now - at)，
    // 音箱回报的位置有变化才重新对齐（回报滞后/冻结时沿本地时钟推进）
    private var castToken = ""
    /** 服务端托管流转队列是否生效：生效时自动切歌交给服务端，本端只同步队列与跟随换曲 */
    var castQueueManaged by mutableStateOf(false)
        private set
    private var lastExitCastAt = 0L
    private var castPosBase = 0L          // 已播位置（可冻结歌曲时钟的当前位置）
    private var castAt = 0L               // 对应 castPosBase 的本机时间（只用于界面平滑显示）
    private var castSrvAt = 0L            // 对应 castPosBase 的服务端时间戳（推进时钟用，避免设备时钟偏差）
    private var castAnchored = false      // 是否已经确认起播（确认前时钟不走）
    private var castLastRepPos = 0L       // 上一次音箱回报的位置读数
    private var castPosMoved = false      // 是否观察到位置前进过（判「位置冻结 = 按键暂停」用）
    private var castLastRepAt = 0L        // 位置读数上一次变化的时刻（本机时间；按时间判位置冻结，不看轮询次数）
    private var castFrozen = false        // 位置冻结判定为暂停（有的型号按键暂停后仍回报播放中）
    private var castDurationMs = 0L
    private var castFails = 0
    private var castGen = 0
    private var castPushSeq = 0
    private var castEndedToken = ""
    private var castSyncJob: Job? = null
    private var castVolumeSeq = 0
    private var castVolumeSending = false
    private var castStatusGeneration = 0

    /** 是否已「忽略电池优化 / 后台无限制」：息屏流转要持续轮询切歌，深度休眠会冻结网络与定时器 */
    var batteryExempt by mutableStateOf(true)
        private set

    /** 进入流转时若未允许后台运行，自增一次让 AppRoot 拉起系统授权弹窗 */
    var castBgAskTick by mutableStateOf(0)
        private set

    /** 刷新电池优化状态（回前台 / 连接后刷新设置页显示） */
    fun refreshBatteryExempt() {
        appContext?.let { batteryExempt = PlaybackBridge.isIgnoringBatteryOptimizations(it) }
    }

    /** 进入流转时提醒一次：未允许后台运行（忽略电池优化）时，息屏后系统可能冻结轮询导致播完不切歌 */
    private fun maybePromptCastBackground() {
        val ctx = appContext ?: return
        refreshBatteryExempt()
        if (batteryExempt) return
        val sp = ctx.getSharedPreferences(PREF_SESSION, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        if (now - sp.getLong(KEY_CAST_BG_ASK, 0L) < 12 * 60 * 60 * 1000L) return
        sp.edit().putLong(KEY_CAST_BG_ASK, now).apply()
        castBgAskTick++
    }

    /** 用户点设置页「去设置」：打开系统后台运行 / 忽略电池优化授权页 */
    fun openBatteryGuardSettings() {
        appContext?.let { PlaybackBridge.openBatterySettings(it) }
    }

    /** 系统媒体会话（状态栏 / 锁屏 / 蓝牙媒体键）的流转影子状态与指令回调：挂到 [PlaybackBridge]，VM 清理时解绑 */
    private val castShadowHook: () -> CastShadow? = { castShadow() }
    private val castControlHook: (CastControl) -> Unit = { handleCastControl(it) }

    /** 当前曲目封面落盘后的回调：通知栏 / 锁屏媒体卡片按本地封面重取图 */
    private val coverReadyHook: (String) -> Unit = { id ->
        if (current.id == id) PlaybackBridge.notifyArtworkChanged()
    }

    /** 已经在确保本地封面的曲目 id（轮询里曲目变了才触发一次下载） */
    private var coverEnsuredId = ""

    /** 曲库是否已经装上播放器（冷启动自动随机播放的开关） */
    private var libraryLoaded = false

    /** 队列是从「上一次会话」接回来的（不是新建的），重挂播放器时沿用断点与播放状态 */
    private var sessionRestored = false

    /** 当前曲目歌词；按 guid 缓存，来回切歌不重复请求 */
    var lyrics by mutableStateOf<List<LyricLine>>(emptyList())
        private set

    /** 歌词内存缓存：最多留 24 首（LRU），听久了不会无限涨内存 */
    private val lyricCache = object : LinkedHashMap<String, List<LyricLine>>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<LyricLine>>?) =
            size > 24
    }

    /** 音乐库左侧分类：all / fav / artist:<名字> */
    var libraryFilter by mutableStateOf("all")

    var search by mutableStateOf("")

    /** 音乐库排序方式（按最近添加 / 歌名 / 歌手 / 时长） */
    var librarySort by mutableStateOf(LibrarySort.Recent)

    /** 设置页「重新扫描」进行中（按钮显示「扫描中…」并防重复点） */
    var scanning by mutableStateOf(false)
        private set

    val current: Track
        get() = queue.getOrElse(index) { tracks.firstOrNull() ?: Placeholder }

    val durationMs: Long
        get() = playerDurationMs.takeIf { it > 0L } ?: current.durationMs

    val progress: Float
        get() = (positionMs.toFloat() / durationMs.coerceAtLeast(1L)).coerceIn(0f, 1f)

    /** 最近添加：/track/list 本来就按 createdAt,desc 返回，前 10 首就是 */
    val recentTracks: List<Track>
        get() = tracks.take(10)

    /** 「最近添加」整个分类（首页三宫格播全部 / 音乐库该分类列表共用同一份，最多 50 首） */
    val recentLibrary: List<Track>
        get() = tracks.take(RECENT_LIMIT)

    /** 收藏曲目（按曲库全量顺序取，保证队列里每一首都能对应上） */
    val favoriteTracks: List<Track>
        get() = tracks.filter { it.id in favorites }

    /** For You 30 首：本地播放记录 + 服务端历史 + 收藏 打分得出，每次「换一批」重算 */
    var recommended by mutableStateOf<List<Track>>(emptyList())
        private set

    /**
     * 当前播放队列是否就是 For You 推荐队列。
     * 队列是推荐列表本身（引用相同）才算 —— 首页 For You 卡据此跟随推荐队列的当前曲，
     * 播完自动切到下一首推荐时卡片也跟着换，而不是一直显示第一首。
     */
    val recQueue: Boolean
        get() = queue.isNotEmpty() && queue === recommended

    /** 服务端历史缓存，打分时作为「听过」的弱信号 */
    private var serverHistory: List<Track> = emptyList()

    private var recSeed = 0L

    fun refreshRecommended() {
        if (tracks.isEmpty()) return
        recSeed = System.currentTimeMillis()
        recommended = Recommender.build(
            library = tracks,
            favorites = favorites,
            localStats = PlayLog.all(),
            serverHistory = serverHistory,
            limit = 30,
            seed = recSeed,
        )
    }

    /** 后台线程算推荐（几千首打分在主线程做会卡启动首帧），算完回主线程赋值；界面点击「换一批」仍走上面那个同步版 */
    private suspend fun refreshRecommendedAsync() {
        if (tracks.isEmpty()) return
        val seed = System.currentTimeMillis()
        recSeed = seed
        val lib = tracks
        val fav = favorites
        val stats = PlayLog.all()
        val hist = serverHistory
        val result = withContext(Dispatchers.Default) {
            Recommender.build(
                library = lib,
                favorites = fav,
                localStats = stats,
                serverHistory = hist,
                limit = 30,
                seed = seed,
            )
        }
        recommended = result
    }

    /** 上一次主动播放操作的时间，用于屏蔽轮询回来的旧下标 */
    private var lastCommandAt = 0L
    private var playerHooked = false

    /** 曲库/队列是否已经恢复过（Activity 重建导致的重复 restoreSession 直接跳过） */
    private var restoreStarted = false

    /**
     * 恢复会话后播放器还在 prepare，这段时间 currentPosition 是 0，
     * 轮询会把它写回界面（进度条先跳到 0 再跳回断点）。这段时间直接不采信。
     */
    private var suppressSyncUntil = 0L

    /** 进度落盘的节流时间（每 5 秒一次，够进程被杀时接着播） */
    private var lastPersistAt = 0L

    /** App 是否在前台：后台时把进度轮询从 300ms 降到 1.5s，回前台立刻恢复 */
    @Volatile
    private var appInForeground = true

    fun setAppForeground(on: Boolean) {
        appInForeground = on
        if (on) {
            refreshCastAllowed()
            refreshBatteryExempt()
            // 从系统「省电策略 / 后台配置」页返回时，白名单写入可能略有延迟：稍后再读一次，设置页状态及时更新
            viewModelScope.launch {
                delay(800)
                refreshBatteryExempt()
            }
        }
    }

    /** 刷新「当前账号是否允许流转」（/cast/status 的 castAllowed）；拉取失败保留上次值 */
    fun refreshCastAllowed() {
        if (!LibraryRepository.hasSession) return
        val generation = ++castStatusGeneration
        viewModelScope.launch {
            val st = runCatching { LibraryRepository.castStatus() }.getOrNull() ?: return@launch
            if (generation != castStatusGeneration) return@launch
            castAllowed = st.castAllowed
            if (!st.castAllowed && castOn) {
                // 管理员刚关闭了本账号的流转权限：退出流转接回本机（服务端已自动停掉音箱并释放占用）
                castFallbackToLocal("当前账号未开启小爱流转，已切回本机播放", castPosMs(), autoPlay = true)
            }
            val qInfo = st.queue
            if (st.castAllowed && !castOn && qInfo != null && qInfo.active && st.castLock.mine) {
                val lc = st.lastCast
                if (lc != null && lc.token.isNotBlank() && tracks.isNotEmpty()
                    && System.currentTimeMillis() - lastExitCastAt > 10_000L
                ) {
                    adoptServerManagedQueue(qInfo, lc, st.deviceName)
                }
            }
        }
    }

    // ---- 设置页「清除缓存」----

    var clearingCache by mutableStateOf(false)
        private set

    /** 清理完成的计数：设置页 remember 它来刷新占用大小 */
    var cacheClearedTick by mutableStateOf(0)
        private set

    // ---- 自动降级：直连失败/高风险格式 → 服务端转码 progressive 直链（优先高音质）----

    /** 转码档位（从高到低）：flac 无损 → mp3 320 → mp3 128；逐档试到成功为止 */
    private val transcodeTiers = listOf(
        "flac" to 320,
        "mp3" to 320,
        "mp3" to 128,
    )

    /** 非高风险曲目直连失败过、之后改走转码的曲目 id（进队列签名，变了要重建媒体源） */
    private var forceHlsIds = emptySet<String>()

    /** 本次会话已成功转码的曲目 → 档位下标；该曲目若再报错就降到下一档 */
    private val transcodeTier = HashMap<String, Int>()

    private var transcodeJob: Job? = null

    /** 正在走服务端转码的曲目 id；离开这首时清掉其转码档位 */
    private var activeTranscodeId: String? = null

    // ---- 导航 ----

    fun select(target: Dest) {
        if (target != Dest.Library) playlistDetail = null
        dest = target
        overlay = Overlay.None
    }

    fun openLibrary(filter: String) {
        if (filter != "playlists") playlistDetail = null
        libraryFilter = filter
        dest = Dest.Library
        overlay = Overlay.None
    }

    fun openPlayer() {
        overlay = Overlay.Player
    }

    /**
     * 打开播放队列：
     *  - 在播放页里点队列 → [Overlay.PlayerQueue]，队列浮在播放页上方，关闭后回到播放页；
     *  - 在首页/左栏点队列 → [Overlay.Queue]，队列浮在主页上方，关闭后回主页。
     */
    fun openQueue() {
        overlay = when (overlay) {
            Overlay.Player, Overlay.PlayerQueue -> Overlay.PlayerQueue
            else -> Overlay.Queue
        }
    }

    /** 歌词页从哪来：从播放页进的，退出歌词页要回播放页 */
    private var lyricsBack: Overlay = Overlay.None

    /** 关闭当前覆盖层；播放页上的队列 / 歌词页只收起当前层，回退到上一层 */
    fun closeOverlay() {
        overlay = when (overlay) {
            Overlay.PlayerQueue -> Overlay.Player
            Overlay.Lyrics -> lyricsBack.also { lyricsBack = Overlay.None }
            else -> Overlay.None
        }
    }

    /** 沉浸歌词页：从播放页进入，关闭后回到播放页 */
    fun openLyrics() {
        lyricsBack = if (overlay == Overlay.Player || overlay == Overlay.PlayerQueue) Overlay.Player else Overlay.None
        overlay = Overlay.Lyrics
    }

    // ---- 播放（先同步 UI，再交给播放器）----

    private fun markCommand() {
        lastCommandAt = System.currentTimeMillis()
    }

    /**
     * 播一首歌：
     *  - 传了明确的列表（歌手页/收藏页）→ 这份列表成为新队列
     *  - 默认列表、当前队列里没有 → 回落成整个曲库，并把播放位置对到这首歌
     * 之前的写法在「不在队列里」时只改了 UI 状态、没通知播放器，表现为点了没反应。
     */
    fun playTrack(track: Track, list: List<Track> = queue) {
        if (list !== queue) {
            val base = if (list.any { it.id == track.id }) list else list + track
            queue = base
            index = base.indexOfFirst { it.id == track.id }.coerceAtLeast(0)
        } else {
            val found = queue.indexOfFirst { it.id == track.id }
            if (found >= 0) {
                index = found
            } else {
                val base = tracks.ifEmpty { queue }
                    .let { if (it.any { t -> t.id == track.id }) it else it + track }
                queue = base
                index = base.indexOfFirst { it.id == track.id }.coerceAtLeast(0)
            }
        }
        if (castOn) castStartTrack(index) else startCurrent()
    }

    /**
     * 播放一整份列表（首页三宫格「全部歌曲 / 最近添加 / 收藏」、音乐库的「播放全部」）：
     * 这份列表整份成为新队列，从第一首开始放。空列表直接忽略，不会把正在放的歌停掉。
     */
    fun playAll(list: List<Track>) {
        if (list.isEmpty()) return
        queue = list
        index = 0
        if (castOn) castStartTrack(0) else startCurrent()
    }

    /** 随机播一首：整库重新洗牌后从头播，同时把播放模式切到「随机播放」 */
    fun playShuffled() {
        if (tracks.isEmpty()) return
        applyPlayMode(PlayMode.Shuffle, notify = false)
        queue = tracks.shuffled()
        index = 0
        if (castOn) castStartTrack(0) else startCurrent()
    }

    /**
     * 从队列第 [i] 首起播（可带断点位置）—— 手动点歌 / 上一首 / 下一首 / 曲库就绪都走这里。
     * 播放器还没挂上时只改界面状态，等 [attachPlayer] 就绪后由 [onLibraryReady] 补一次。
     */
    private fun startAt(i: Int, position: Long = 0L, rebuildQueue: Boolean = true) {
        index = i
        retargetSleepAfterTrack()
        positionMs = position
        playerDurationMs = 0L
        playing = true
        markCommand()
        notePlay()
        if (!PlaybackBridge.ready) return
        if (rebuildQueue) PlaybackBridge.setQueue(queue, forceHlsIds)
        PlaybackBridge.playIndex(i, position)
    }

    private fun startCurrent() = startAt(index)

    /**
     * 切到某一首时调用：只记「播过」（刷新时间），不算一次收听。
     * 播够 30 秒由 [syncFromPlayer] 补记 [PlayLog.listen]。
     */
    private fun notePlay() {
        val id = queue.getOrNull(index)?.id ?: return
        // 切到别的歌：放弃还在进行的转码，并结束上一首的转码任务
        transcodeJob?.cancel()
        transcodeJob = null
        if (activeTranscodeId != null && activeTranscodeId != id) stopActiveTranscode()
        listenedId = ""
        PlayLog.touch(id)
        // 自动缓存：命中就刷新 LRU，没命中且开关打开则后台下载原文件
        queue.getOrNull(index)?.let { AudioCache.onPlayed(it) }
    }

    /** 已经算过「有效收听」的曲目 id（每首歌只算一次） */
    private var listenedId = ""

    /** 上一次轮询到的播放位置，用来识别单曲循环的重播 */
    private var lastSyncPos = 0L

    fun toggle() {
        if (castOn) {
            castTogglePlay()
            return
        }
        playing = !playing
        markCommand()
        persistSession()
        if (PlaybackBridge.ready) PlaybackBridge.toggle()
    }

    // ---- 定时关闭（播放页顶栏收藏图标左侧的定时图标 → 居中玻璃弹窗；到点自动退出应用） ----

    /** 定时关闭：N 分钟后退出应用（minutes ≤ 0 取消；超出 1–720 自动钳制） */
    fun setSleepTimer(minutes: Int) {
        sleepAfterTrack = false
        sleepTrackId = null
        sleepCustom = false
        if (minutes <= 0) {
            resetSleepState()
            return
        }
        val m = minutes.coerceIn(SLEEP_MIN_MINUTES, SLEEP_MAX_MINUTES)
        val total = m * 60_000L
        sleepUntilMs = System.currentTimeMillis() + total
        sleepTotalMs = total
        sleepLeftMs = total
        sleepPresetMin = m
        sleepRemainMin = m
        appContext?.let { Toast.makeText(it, "将在 $m 分钟后退出青柠音乐", Toast.LENGTH_SHORT).show() }
    }

    /** 定时关闭：用自定义分钟数开始计时（「开始」按钮；不传则用步进值 [sleepCustomMin]） */
    fun startSleepCustom(minutes: Int = sleepCustomMin) {
        setSleepTimer(minutes)
        sleepCustom = true
    }

    /** 定时关闭：播完当前歌曲后退出应用 */
    fun setSleepAfterCurrent() {
        sleepUntilMs = 0L
        sleepTotalMs = 0L
        sleepLeftMs = 0L
        sleepPresetMin = 0
        sleepRemainMin = 0
        sleepCustom = false
        sleepAfterTrack = true
        sleepTrackId = queue.getOrNull(index)?.id
        appContext?.let { Toast.makeText(it, "将在当前歌曲播完后退出青柠音乐", Toast.LENGTH_SHORT).show() }
    }

    /** 定时关闭：取消 */
    fun cancelSleepTimer() {
        val wasOn = sleepTimerOn
        resetSleepState()
        if (wasOn) appContext?.let { Toast.makeText(it, "已取消定时关闭", Toast.LENGTH_SHORT).show() }
    }

    /** 定时关闭：自定义时长 −/+ 步进（每次 5 分钟，钳制在 1–720） */
    fun stepSleepCustom(deltaMin: Int) {
        sleepCustomMin = (sleepCustomMin + deltaMin).coerceIn(SLEEP_MIN_MINUTES, SLEEP_MAX_MINUTES)
    }

    /** 定时关闭：直接输入自定义分钟数（钳制在 1–720） */
    fun setSleepCustomMinutes(minutes: Int) {
        sleepCustomMin = minutes.coerceIn(SLEEP_MIN_MINUTES, SLEEP_MAX_MINUTES)
    }

    private fun resetSleepState() {
        sleepUntilMs = 0L
        sleepTotalMs = 0L
        sleepLeftMs = 0L
        sleepPresetMin = 0
        sleepRemainMin = 0
        sleepCustom = false
        sleepAfterTrack = false
        sleepTrackId = null
    }

    /**
     * 轮询里调用：倒计时到点 → 退出应用。
     * 「播完当前歌曲」不在这里靠进度跳变猜，而是由播放器自然结束回调 [onNaturalTrackEnded]
     * 或流转自然结束 [castDoEnded] 触发，这样手动切歌 / 拖进度条都不会误判。
     */
    private fun checkSleepTimer() {
        if (sleepUntilMs > 0L) {
            val left = sleepUntilMs - System.currentTimeMillis()
            if (left <= 0L) {
                exitForSleep()
            } else {
                sleepLeftMs = left
                sleepRemainMin = ((left + 59_999L) / 60_000L).toInt().coerceAtLeast(1)
            }
        }
    }

    /**
     * 播放器自然播完一首（仅自动续播 / 单曲循环重播时回调；手动切歌不会进来）。
     * 定时关闭在等「播完当前歌曲」且播完的正是跟踪曲目 → 退出应用。
     */
    private fun onNaturalTrackEnded(mediaId: String) {
        if (!sleepAfterTrack) return
        if (mediaId == sleepTrackId) exitForSleep()
    }

    /** 定时关闭「播完当前歌曲」：切到新曲后把目标改到新曲（手动切歌不触发退出，等新曲播完） */
    private fun retargetSleepAfterTrack() {
        if (sleepAfterTrack) sleepTrackId = queue.getOrNull(index)?.id
    }

    /**
     * 定时关闭到点：停止播放并退出应用。
     *  - 正在流转小爱音箱：先调 castStop 停掉音箱并释放占用（最多等 [CAST_STOP_TIMEOUT_MS]）；
     *    成功 / 失败 / 超时三种结果显式区分，失败或超时时提示用户音箱可能仍在播放，不假装已停止；
     *  - 本机：落盘「暂停」状态（下次打开从断点继续，不自动开播）→ 停播并释放播放服务 / 通知；
     *  - 最后 [exitAppTick]++，由 AppRoot 结束任务退出。
     */
    private fun exitForSleep() {
        resetSleepState()
        val wasCasting = castOn
        val pos = if (wasCasting) castPosMs() else positionMs
        if (wasCasting) exitCastMode()
        positionMs = pos.coerceAtLeast(0L)
        playing = false
        markCommand()
        suppressSyncUntil = System.currentTimeMillis() + 10_000L
        persistSession()
        Log.i("FnHd", "sleep timer fired -> exit app (cast=$wasCasting pos=$positionMs)")
        viewModelScope.launch {
            if (wasCasting) {
                val outcome = stopCastWithTimeout(CAST_STOP_TIMEOUT_MS) { LibraryRepository.castStop() }
                if (outcome != CastStopOutcome.Stopped) {
                    val why = if (outcome == CastStopOutcome.Timeout) "超时未确认" else "请求失败"
                    Log.w("FnHd", "sleep timer: castStop $outcome ($why); exiting local app, speaker may still be playing")
                    appContext?.let {
                        Toast.makeText(it, "已退出青柠音乐，但未能确认小爱音箱已停止（$why），请检查音箱", Toast.LENGTH_LONG).show()
                    }
                }
            }
            PlaybackBridge.shutdown()
            exitAppTick++
        }
    }

    /**
     * 计算下一首/上一首在队列里的下标：
     * 随机播放走 ExoPlayer 的 shuffle 顺序（与自动续播同一份乱序）；
     * 列表循环 / 单曲循环手动切歌按自然顺序首尾相接。
     */
    private fun stepIndex(forward: Boolean): Int {
        val size = queue.size
        if (playMode == PlayMode.Shuffle) {
            val candidate = if (forward) PlaybackBridge.nextIndex else PlaybackBridge.previousIndex
            if (candidate in queue.indices && candidate != index) return candidate
        }
        return if (forward) (index + 1) % size else (index - 1 + size) % size
    }

    /** 下一首曲目（播放页「下一首」预览）：随机模式下按 shuffle 顺序，其余按队列顺序 */
    val nextTrack: Track?
        get() = if (queue.isEmpty()) null else queue.getOrNull(stepIndex(forward = true))

    /** 下一首：自己算下标（走到末尾绕回第一首），不再依赖播放器的 seekToNext */
    fun next() {
        if (queue.isEmpty()) return
        if (castOn) {
            castStartTrack(castStepIndex(forward = true))
            return
        }
        startAt(stepIndex(forward = true))
    }

    /**
     * 上一首：直接切到前一首。
     * 之前播放超过 3 秒会先「回到开头」，用户点了看起来像没反应/切不动 —— 去掉这个规则。
     */
    fun previous() {
        if (queue.isEmpty()) return
        if (castOn) {
            castStartTrack(castStepIndex(forward = false))
            return
        }
        startAt(stepIndex(forward = false))
    }

    /** 点模式键：列表循环 → 单曲循环 → 随机播放 → 列表循环 */
    fun cyclePlayMode() {
        applyPlayMode(playMode.nextMode())
    }

    private fun applyPlayMode(mode: PlayMode, notify: Boolean = true) {
        val changed = mode != playMode
        playMode = mode
        PlaybackBridge.applyPlayMode(mode)
        persistPlayMode()
        if (castOn && castQueueManaged && queue.isNotEmpty()) {
            val ids = queue.map { it.id }
            val idx = index
            val tid = queue.getOrNull(idx)?.id.orEmpty()
            val m = castModeParam()
            viewModelScope.launch {
                runCatching { LibraryRepository.castQueue(ids, idx, tid, m, false) }
            }
        }
        if (notify && changed) {
            appContext?.let { Toast.makeText(it, mode.label, Toast.LENGTH_SHORT).show() }
        }
    }

    fun seekTo(fraction: Float) {
        val target = (durationMs * fraction.coerceIn(0f, 1f)).toLong()
        seekToMs(target)
    }

    fun seekToMs(ms: Long) {
        if (castOn) {
            // 小爱音箱由服务端推流播放，暂不支持远程拖动进度：把进度条拉回音箱真实位置
            positionMs = castPosMs()
            appContext?.let { Toast.makeText(it, "小爱音箱播放时暂不支持拖动进度", Toast.LENGTH_SHORT).show() }
            return
        }
        positionMs = ms
        markCommand()
        if (PlaybackBridge.ready) PlaybackBridge.seekTo(ms)
    }

    /** 由 [attachPlayer] 的轮询循环调用，把播放器的真实状态拉回 UI */
    fun syncFromPlayer(position: Long, duration: Long, isPlaying: Boolean, mediaIndex: Int) {
        // 流转模式：本机播放器已静音暂停，进度与播放状态由小爱音箱轮询驱动，别让本机读数覆盖
        if (castOn) return
        // 刚恢复会话、播放器还在 prepare：此时读到的是 0，别让它把断点冲掉
        if (System.currentTimeMillis() < suppressSyncUntil) return
        // 刚下发的切歌指令还在路上：这期间播放器报的是旧值，别拿它覆盖界面
        if (System.currentTimeMillis() - lastCommandAt < 500L) return
        if (mediaIndex in queue.indices && mediaIndex != index) {
            // 自动续播 / 媒体键切的歌也走这里，别让推荐只统计手动切歌
            index = mediaIndex
            retargetSleepAfterTrack()
            notePlay()
        }
        // 播够 30 秒才算一次「真的听了」，快速划过的歌不抬高偏好分
        val id = queue.getOrNull(index)?.id.orEmpty()
        if (id.isNotBlank() && id != listenedId && position >= 30_000L) {
            listenedId = id
            PlayLog.listen(id)
        }
        // 单曲循环：位置从末尾跳回开头，把「已记」标记清掉，下一轮再算一次
        if (isPlaying && position + 2_000L < lastSyncPos) {
            listenedId = ""
        }
        lastSyncPos = position
        positionMs = position
        playerDurationMs = duration
        if (playing != isPlaying) playing = isPlaying
        // 每 5 秒把「在放哪首、放到哪」落盘一次：后台被系统杀进程后回来还能接着放
        val now = System.currentTimeMillis()
        if (now - lastPersistAt > 5_000L) {
            lastPersistAt = now
            persistSession()
        }
    }

    // ---- 会话恢复：不打断正在放的歌 ----

    /**
     * 把播放器里**已经装好的队列**接回界面。
     *
     * 场景：退到后台后 Activity 被系统回收（ViewModel 一起没了），但前台播放服务还在，
     * 歌一直放着。新 Activity 重建时如果按老逻辑「重新洗牌 + playIndex(0)」，
     * 用户看到的就是「切回前台自己换了一首」——队列重建把正在放的那首顶掉了。
     * 这里直接按播放器的 mediaId 顺序还原队列与下标，不碰播放器。
     */
    private fun adoptPlayerQueue(): Boolean {
        if (!PlaybackBridge.ready) return false
        val ids = PlaybackBridge.mediaIds
        if (ids.isEmpty()) return false
        val byId = tracksById()
        val rebuilt = ArrayList<Track>(ids.size)
        for (id in ids) rebuilt += byId[id] ?: return false // 曲库变了对不上：交给下面重新建队列
        queue = rebuilt
        index = PlaybackBridge.mediaIndex.coerceIn(0, rebuilt.lastIndex)
        positionMs = PlaybackBridge.positionMs
        playerDurationMs = PlaybackBridge.durationMs
        playing = PlaybackBridge.isPlaying
        libraryLoaded = true
        sessionRestored = true
        lastSyncPos = positionMs
        listenedId = if (positionMs >= 30_000L) current.id else ""
        // 正在播的就是推荐队列：把 recommended 指回同一份列表，首页 For You 卡继续跟着当前曲
        if (readSessionRec() && sameTrackSet(rebuilt, recommended)) recommended = rebuilt
        Log.i("FnHd", "adopt player queue: ${rebuilt.size} 首 · index=$index · pos=$positionMs · playing=$playing")
        return true
    }

    /** 歌手分组按曲库引用缓存：音乐库左栏与搜索页「按歌手浏览」共用，切页不重复分组几千首 */
    private var artistGroupsCache: Pair<List<Track>, List<Pair<String, List<Track>>>>? = null
    fun artistGroups(): List<Pair<String, List<Track>>> {
        val cached = artistGroupsCache
        if (cached != null && cached.first === tracks) return cached.second
        val groups = tracks.groupByArtist()
        artistGroupsCache = tracks to groups
        return groups
    }

    /** tracks 的 id→Track 索引按曲库引用缓存：接回队列 / 快照时不用重复 associateBy 几千首 */
    private var byIdCache: Pair<List<Track>, Map<String, Track>>? = null
    private fun tracksById(): Map<String, Track> {
        val cached = byIdCache
        if (cached != null && cached.first === tracks) return cached.second
        val map = tracks.associateBy { it.id }
        byIdCache = tracks to map
        return map
    }

    /** 冷启动（进程整个被杀）：按上次落盘的曲目 id + 位置恢复，而不是随机换一首 */
    private fun restoreSavedSession(applyToPlayer: Boolean = true): Boolean {
        val ctx = appContext ?: return false
        val sp = ctx.getSharedPreferences(PREF_SESSION, Context.MODE_PRIVATE)
        val id = sp.getString(KEY_SESSION_TRACK, null)?.takeIf { it.isNotBlank() } ?: return false
        val track = tracks.firstOrNull { it.id == id } ?: return false
        val pos = sp.getLong(KEY_SESSION_POS, 0L).coerceAtLeast(0L)
        val wasPlaying = sp.getBoolean(KEY_SESSION_PLAYING, false)

        // 队列以这首打头，后面接一份新的乱序 —— 上次的完整顺序本来就没意义，位置和曲目才是
        val rest = tracks.filter { it.id != id }.shuffled()
        queue = listOf(track) + rest
        index = 0
        positionMs = pos
        playerDurationMs = 0L
        playing = wasPlaying
        libraryLoaded = true
        sessionRestored = true
        listenedId = if (pos >= 30_000L) id else ""
        suppressSyncUntil = System.currentTimeMillis() + 1_500L

        if (applyToPlayer && PlaybackBridge.ready && PlaybackBridge.setQueue(queue, forceHlsIds)) {
            PlaybackBridge.playIndex(0, pos, autoPlay = wasPlaying)
        }
        Log.i("FnHd", "restore session: ${track.title} · pos=$pos · playing=$wasPlaying")
        return true
    }

    private fun readSessionRec(): Boolean =
        appContext?.getSharedPreferences(PREF_SESSION, Context.MODE_PRIVATE)
            ?.getBoolean(KEY_SESSION_REC, false) ?: false

    private fun sameTrackSet(a: List<Track>, b: List<Track>): Boolean =
        a.size == b.size && a.isNotEmpty() && a.map { it.id }.toSet() == b.map { it.id }.toSet()

    /** 落盘「在放哪首、放到哪、是否在放」。只在主线程调用（轮询循环 / 开关播放 / onStop） */
    fun persistSession() {
        val ctx = appContext ?: return
        val t = queue.getOrNull(index) ?: return
        ctx.getSharedPreferences(PREF_SESSION, Context.MODE_PRIVATE).edit()
            .putString(KEY_SESSION_TRACK, t.id)
            .putLong(KEY_SESSION_POS, positionMs.coerceAtLeast(0L))
            .putBoolean(KEY_SESSION_PLAYING, playing)
            .putBoolean(KEY_SESSION_REC, recQueue)
            .apply()
    }

    /**
     * 启动时挂上播放器：等 MediaController ready 后装载队列（若曲库已就绪）并进入同步轮询。
     * 曲库比播放器晚就绪时由 [onLibraryReady] 接手装载。
     */
    fun attachPlayer() {
        if (playerHooked) return
        playerHooked = true
        // 系统媒体会话（状态栏 / 锁屏 / 通知卡片 / 蓝牙媒体键）：流转影子状态 + 流转控制指令
        PlaybackBridge.castShadow = castShadowHook
        PlaybackBridge.onCastControl = castControlHook
        OnlineAssets.onCoverReady = coverReadyHook
        viewModelScope.launch {
            var waited = 0
            while (!PlaybackBridge.ready && waited < 80) {
                delay(100)
                waited++
            }
            if (!PlaybackBridge.ready) return@launch
            PlaybackBridge.applyPlayMode(playMode)
            PlaybackBridge.onPlaybackError = { idx, code -> handlePlaybackError(idx, code) }
            PlaybackBridge.onTrackEnded = { mediaId -> onNaturalTrackEnded(mediaId) }
            if (libraryLoaded && queue.isNotEmpty() &&
                PlaybackBridge.setQueue(queue, forceHlsIds)
            ) {
                if (sessionRestored) {
                    // 会话已经恢复过：沿用断点与播放状态，别从头播
                    markCommand()
                    PlaybackBridge.playIndex(index, positionMs, autoPlay = playing)
                } else {
                    startAt(index, rebuildQueue = false)
                }
            }
            while (true) {
                // 当前曲目（本机 / 流转）的封面确保落盘：系统媒体卡片只认本地文件，落盘后经 onCoverReady 刷新通知封面
                val curTrack = current
                if (curTrack.id.isNotBlank() && curTrack.id != coverEnsuredId) {
                    coverEnsuredId = curTrack.id
                    OnlineAssets.ensureLocalCover(curTrack)
                }
                if (castOn) {
                    // 流转模式：进度按音箱时钟平滑推进（轮询每秒校准一次），播放状态跟着音箱走
                    positionMs = castPosMs()
                    if (playing != castPlaying) playing = castPlaying
                } else {
                    syncFromPlayer(
                        PlaybackBridge.positionMs,
                        PlaybackBridge.durationMs,
                        PlaybackBridge.isPlaying,
                        PlaybackBridge.mediaIndex,
                    )
                }
                checkSleepTimer()
                if (appInForeground) {
                    // 暂停时没必要 300ms 拉一次（省跨进程调用与 CPU）；播放中保持 300ms 让进度条跟手
                    delay(if (playing) 300L else 700L)
                } else {
                    // 后台 / 息屏：降到 1.5s 一次；分小步睡，回到前台 250ms 内就恢复高频
                    var waited = 0L
                    while (!appInForeground && waited < 1_500L) {
                        delay(250L)
                        waited += 250L
                    }
                }
            }
        }
    }

    private fun onLibraryReady() {
        if (!PlaybackBridge.ready || queue.isEmpty()) return
        if (PlaybackBridge.setQueue(queue, forceHlsIds)) startAt(index, rebuildQueue = false)
    }

    override fun onCleared() {
        // 只解绑自己挂上去的回调（Activity 重建时新 VM 可能已经重新挂过）
        if (PlaybackBridge.castShadow === castShadowHook) {
            PlaybackBridge.castShadow = null
            // 让会话回到本机状态并释放流转唤醒锁
            PlaybackBridge.notifyCastChanged()
        }
        if (PlaybackBridge.onCastControl === castControlHook) PlaybackBridge.onCastControl = null
        if (OnlineAssets.onCoverReady === coverReadyHook) OnlineAssets.onCoverReady = null
        super.onCleared()
    }

    // ---- 自动降级：服务端转码 ----

    /**
     * 播放器报错回调（主线程）：可能来自
     *  - 直连格式解不了（E-AC3 / 冷门编码），或
     *  - 高风险格式/上次失败曲目改走转码档位后仍出错（服务端未启用转码 / 上游异常）。
     * 统一处理：当前曲目改走服务端转码，档位从高到低试，成功后重建媒体源并从断点续播。
     */
    private fun handlePlaybackError(mediaIndex: Int, code: String) {
        if (queue.isEmpty()) return
        if (transcodeJob?.isActive == true) return
        val i = mediaIndex.takeIf { it in queue.indices } ?: index
        // 刚下发切歌 / 重建队列指令还在路上（setQueue 会先把当前项重置为第 0 首并 prepare）：
        // 播放器可能先准备第 0 首并报错（如第 0 首是 ALAC），这不是用户要播的曲目，忽略
        if (i != index && System.currentTimeMillis() - lastCommandAt < 800L) return
        val resumeAt = if (i == index) positionMs.coerceAtLeast(0L) else 0L
        if (i != index) {
            index = i
            positionMs = 0L
            playerDurationMs = 0L
            notePlay()
        }
        Log.i("FnTranscode", "player error idx=$i code=$code -> fallback")
        fallbackToTranscode(resumeAt)
    }

    private fun fallbackToTranscode(resumeAt: Long) {
        val track = queue.getOrNull(index) ?: return
        if (track.streamUri.isNullOrBlank()) return

        val prevTier = transcodeTier[track.id]
        val startTier = if (prevTier == null) 0 else prevTier + 1
        if (startTier >= transcodeTiers.size) {
            failPlayback(track)
            return
        }
        // 直连失败过的非高风险曲目：之后这首也走转码（换源要重建队列媒体项）
        if (track.id !in forceHlsIds) forceHlsIds = forceHlsIds + track.id

        transcodeJob?.cancel()
        transcodeJob = viewModelScope.launch {
            var tier = startTier
            var ok = false
            while (tier < transcodeTiers.size) {
                val (codec, bitrate) = transcodeTiers[tier]
                ok = LibraryRepository.transcode(track.id, codec, bitrate)
                Log.i("FnTranscode", "transcode ${track.id} tier=$tier $codec/$bitrate ok=$ok")
                if (ok) break
                tier++
            }
            if (!ok) {
                failPlayback(track)
                return@launch
            }
            // 转码期间用户切走了：结果作废，顺手退出这个任务
            if (queue.getOrNull(index)?.id != track.id) {
                viewModelScope.launch { LibraryRepository.transcodeQuit(track.id) }
                return@launch
            }
            transcodeTier[track.id] = tier
            // 恢复会话时可能是「暂停着恢复」的：重建媒体源只定位、不要顺手把歌放起来。
            // 用 playWhenReady（报错不会清它）而不是 isPlaying（报错后已经是 false）
            val resumePlaying = PlaybackBridge.playWhenReady
            playing = resumePlaying
            positionMs = resumeAt
            markCommand()
            PlaybackBridge.setQueue(queue, forceHlsIds, force = true)
            PlaybackBridge.playIndex(index, resumeAt, autoPlay = resumePlaying)
            activeTranscodeId = track.id
        }
    }

    /** 离开转码曲目：清本地档位记录（再回来会重新从最高档试），并清掉后端记录的档位 */
    private fun stopActiveTranscode() {
        val id = activeTranscodeId ?: return
        activeTranscodeId = null
        transcodeTier.remove(id)
        viewModelScope.launch { runCatching { LibraryRepository.transcodeQuit(id) } }
    }

    private fun failPlayback(track: Track) {
        playing = false
        transcodeJob = null
        stopActiveTranscode()
        Log.w("FnTranscode", "give up ${track.id} ${track.title}")
        appContext?.let {
            Toast.makeText(it, "无法播放：${track.title}", Toast.LENGTH_SHORT).show()
        }
    }

    // ---- 收藏 ----

    fun isFavorite(trackId: String): Boolean = trackId in favorites

    /** 乐观更新：先改界面，失败再回滚 */
    fun toggleFavorite(track: Track) {
        if (track.id.isBlank()) return
        val adding = track.id !in favorites
        favorites = if (adding) favorites + track.id else favorites - track.id
        if (!LibraryRepository.hasSession) return
        viewModelScope.launch {
            val ok = runCatching { LibraryRepository.setFavorite(track.id, adding) }.getOrDefault(false)
            if (!ok) {
                favorites = if (adding) favorites - track.id else favorites + track.id
            }
        }
    }

    // ---- 歌单（服务端 0.3.10）----

    fun toast(msg: String) {
        appContext?.let { Toast.makeText(it, msg, Toast.LENGTH_SHORT).show() }
    }

    /** 拉我的歌单（静默失败保留旧值） */
    fun loadPlaylists() {
        if (!LibraryRepository.hasSession) return
        viewModelScope.launch {
            val list = runCatching { LibraryRepository.playlists() }.getOrNull() ?: return@launch
            playlists = list
        }
    }

    /** 歌单详情请求代次：快速切换 / 关闭时让旧请求的响应作废，避免串到别的歌单 */
    private var playlistOpenSeq = 0

    /** 打开歌单详情：先用列表里的摘要占位，再拉完整曲目 */
    fun openPlaylist(id: String) {
        if (id.isBlank()) return
        val seq = ++playlistOpenSeq
        libraryFilter = "playlists"
        dest = Dest.Library
        overlay = Overlay.None
        playlists.firstOrNull { it.id == id }?.let { p ->
            playlistDetail = PlaylistDetail(p.id, p.name, p.description, p.trackCount, p.coverTrackId, p.coverUri, p.createdAt, p.updatedAt, emptyList())
        }
        playlistBusy = true
        viewModelScope.launch {
            val d = runCatching { LibraryRepository.playlist(id) }.getOrNull()
            // 返回时校验目标：期间已点开另一个歌单或已关闭 → 丢弃过期响应，不覆盖当前详情
            if (seq != playlistOpenSeq) return@launch
            playlistBusy = false
            if (d != null && d.id == id) {
                playlistDetail = d
                playlists = playlists.map { p ->
                    if (p.id == d.id) p.copy(
                        name = d.name,
                        description = d.description,
                        trackCount = d.trackCount,
                        coverTrackId = d.coverTrackId,
                        coverUri = d.coverUri,
                        updatedAt = d.updatedAt,
                    ) else p
                }
            } else {
                toast("读取歌单失败，请检查连接")
            }
        }
    }

    /** 关闭歌单详情，回到歌单列表 */
    fun closePlaylist() {
        playlistOpenSeq++
        playlistBusy = false
        playlistDetail = null
    }

    /** 歌单改名（名称已由输入框校验）；返回时校验目标仍是当前歌单 */
    fun renamePlaylist(name: String, onDone: (Boolean, String) -> Unit = { _, _ -> }) {
        val d = playlistDetail ?: return
        val n = name.trim()
        if (n.isEmpty()) return
        if (playlistBusy) { onDone(false, "正在处理中，请稍候再试"); return }
        val targetId = d.id
        playlistBusy = true
        viewModelScope.launch {
            runCatching { LibraryRepository.updatePlaylist(targetId, name = n) }
                .onSuccess { p ->
                    playlistBusy = false
                    playlists = playlists.map { if (it.id == p.id) p else it }
                    if (playlistDetail?.id == targetId) {
                        playlistDetail = playlistDetail?.copy(name = p.name, updatedAt = p.updatedAt)
                    }
                    onDone(true, p.name)
                }
                .onFailure { e ->
                    playlistBusy = false
                    onDone(false, e.message ?: "修改名称失败")
                }
        }
    }

    /**
     * 调整歌单内曲目顺序：[index] 与相邻位置（[delta] = -1 上移 / +1 下移）互换。
     * 先乐观更新界面，服务端重排失败则回滚；返回时校验目标仍是同一歌单。
     */
    fun movePlaylistTrack(index: Int, delta: Int) {
        val d = playlistDetail ?: return
        val to = index + delta
        if (index !in d.tracks.indices || to !in d.tracks.indices) return
        if (playlistBusy) return
        val targetId = d.id
        val ids = d.tracks.map { it.id }.toMutableList()
        val movedId = ids.removeAt(index)
        ids.add(to, movedId)
        val reordered = d.tracks.toMutableList()
        val movedTrack = reordered.removeAt(index)
        reordered.add(to, movedTrack)
        playlistDetail = d.copy(tracks = reordered)
        playlistBusy = true
        viewModelScope.launch {
            runCatching { LibraryRepository.reorderPlaylistTracks(targetId, ids) }
                .onSuccess { p ->
                    playlistBusy = false
                    playlists = playlists.map { if (it.id == p.id) it.copy(trackCount = p.trackCount, updatedAt = p.updatedAt) else it }
                    if (playlistDetail?.id == targetId) {
                        playlistDetail = playlistDetail?.copy(updatedAt = p.updatedAt)
                    }
                }
                .onFailure { e ->
                    playlistBusy = false
                    // 返回前已切走 / 关闭歌单：不要动当前详情；仍是同一歌单则回滚视图顺序
                    if (playlistDetail?.id == targetId) playlistDetail = d
                    toast(e.message ?: "调整顺序失败")
                }
        }
    }

    /** 新建歌单（名称已由输入框校验）；成功后插到列表最前 */
    fun createPlaylist(name: String, onDone: (Boolean, String) -> Unit = { _, _ -> }) {
        val n = name.trim()
        if (n.isEmpty() || playlistBusy) return
        playlistBusy = true
        viewModelScope.launch {
            runCatching { LibraryRepository.createPlaylist(n) }
                .onSuccess { p ->
                    playlistBusy = false
                    playlists = listOf(p) + playlists.filter { it.id != p.id }
                    onDone(true, p.name)
                }
                .onFailure { e ->
                    playlistBusy = false
                    onDone(false, e.message ?: "创建歌单失败")
                }
        }
    }

    /** 删除歌单（界面已确认过）；歌单内曲目一起清掉，曲库不受影响 */
    fun deletePlaylist(id: String) {
        if (id.isBlank() || playlistBusy) return
        playlistBusy = true
        viewModelScope.launch {
            val ok = runCatching { LibraryRepository.deletePlaylist(id) }.isSuccess
            playlistBusy = false
            if (ok) {
                playlists = playlists.filter { it.id != id }
                if (playlistDetail?.id == id) playlistDetail = null
                toast("已删除歌单")
            } else {
                toast("删除歌单失败，请检查连接")
            }
        }
    }

    /** 点歌曲行「＋」：打开「添加到歌单」弹窗（顺手刷新歌单列表） */
    fun openPlaylistPicker(track: Track) {
        if (track.id.isBlank()) return
        playlistPickerTrack = track
        loadPlaylists()
    }

    fun closePlaylistPicker() {
        playlistPickerTrack = null
    }

    /** 把某首加到某歌单（弹窗里点歌单）；已在该歌单里时提示并在服务端静默忽略 */
    fun addToPlaylist(playlistId: String, track: Track, onDone: (Boolean, String) -> Unit = { _, _ -> }) {
        if (playlistId.isBlank() || track.id.isBlank()) return
        val plName = playlists.firstOrNull { it.id == playlistId }?.name.orEmpty()
        viewModelScope.launch {
            runCatching { LibraryRepository.addPlaylistTracks(playlistId, listOf(track.id)) }
                .onSuccess { added ->
                    val msg = if (added > 0) "已添加到歌单「$plName」" else "这首歌已在歌单「$plName」里"
                    toast(msg)
                    if (added > 0) {
                        playlists = playlists.map { if (it.id == playlistId) it.copy(trackCount = it.trackCount + added) else it }
                    }
                    if (playlistDetail?.id == playlistId) {
                        // 返回时再校验一次：请求期间可能已切到别的歌单 / 关闭
                        runCatching { LibraryRepository.playlist(playlistId) }.getOrNull()
                            ?.takeIf { it.id == playlistId && playlistDetail?.id == playlistId }
                            ?.let { playlistDetail = it }
                    }
                    onDone(true, msg)
                }
                .onFailure { e ->
                    val msg = e.message ?: "添加失败"
                    toast(msg)
                    onDone(false, msg)
                }
        }
    }

    /** 新建歌单并把这首歌加进去（选择弹窗 →「新建歌单并添加」） */
    fun createPlaylistWithTrack(name: String, track: Track, onDone: (Boolean, String) -> Unit = { _, _ -> }) {
        val n = name.trim()
        if (n.isEmpty() || track.id.isBlank()) return
        viewModelScope.launch {
            val created = runCatching { LibraryRepository.createPlaylist(n) }.getOrElse { e ->
                val msg = e.message ?: "创建歌单失败"
                onDone(false, msg)
                return@launch
            }
            playlists = listOf(created) + playlists.filter { it.id != created.id }
            runCatching { LibraryRepository.addPlaylistTracks(created.id, listOf(track.id)) }
                .onSuccess {
                    val msg = "已添加到歌单「${created.name}」"
                    toast(msg)
                    playlists = playlists.map { if (it.id == created.id) it.copy(trackCount = it.trackCount + 1) else it }
                    onDone(true, msg)
                }
                .onFailure { e ->
                    val msg = e.message ?: "添加失败"
                    toast(msg)
                    onDone(false, msg)
                }
        }
    }

    /** 从当前打开的歌单里移出一首 */
    fun removeFromPlaylist(trackId: String) {
        val d = playlistDetail ?: return
        if (trackId.isBlank() || playlistBusy) return
        val targetId = d.id
        playlistBusy = true
        viewModelScope.launch {
            val ok = runCatching { LibraryRepository.removePlaylistTrack(targetId, trackId) }.getOrDefault(false)
            val fresh = if (ok) runCatching { LibraryRepository.playlist(targetId) }.getOrNull() else null
            playlistBusy = false
            if (ok && fresh != null) {
                // 返回时校验仍是同一歌单：期间切走 / 关闭则不覆盖当前详情
                if (playlistDetail?.id == targetId) playlistDetail = fresh
                playlists = playlists.map { p ->
                    if (p.id == fresh.id) p.copy(
                        trackCount = fresh.trackCount,
                        coverTrackId = fresh.coverTrackId,
                        coverUri = fresh.coverUri,
                        updatedAt = fresh.updatedAt,
                    ) else p
                }
                toast("已移出歌单")
            } else {
                toast("移出失败，请检查连接")
            }
        }
    }

    /** 播放当前歌单：整份曲目成为新队列，从第一首开始 */
    fun playPlaylist() {
        val d = playlistDetail ?: return
        if (d.tracks.isEmpty()) return
        playAll(d.tracks)
    }

    // ---- 歌词 ----

    /**
     * 切歌时调用：有缓存直接上，没有就后台拉。
     * 来源优先级：内存 → 本机落盘缓存 → 服务端歌词接口（本地 .lrc / 服务端缓存 / 服务端在线补全，成功落盘）。
     * 公开接口取到的歌词同样缓存在本机，下次离线也能显示。
     */
    fun loadLyric() {
        val track = current
        val id = track.id
        lyricCache[id]?.let {
            lyrics = it
            return
        }
        lyrics = emptyList()
        viewModelScope.launch {
            // 读文件、解析 LRC、网络请求全部放 IO 线程，别在主线程切歌时啃文件
            val lines = withContext(Dispatchers.IO) {
                var l = Lrc.parse(OnlineAssets.cachedLyric(id), track.title)
                if (l.isEmpty() && LibraryRepository.hasSession) {
                    // 歌词统一由服务端提供（本地 .lrc → 服务端缓存 → 服务端在线补全），客户端不再直连公开接口
                    val text = runCatching { LibraryRepository.loadLyric(id) }.getOrNull()
                    l = Lrc.parse(text, track.title)
                    if (l.isNotEmpty() && text != null) OnlineAssets.saveLyric(id, text)
                }
                l
            }
            lyricCache[id] = lines
            if (current.id == id) lyrics = lines
        }
    }

    // ---- 小爱音箱流转 ----

    /** 打开流转弹层：拉一次服务端快照（账号是否登录 / 音箱 / 占用锁），并刷新本机媒体音量 */
    fun openCastSheet() {
        castSheetOpen = true
        castMessage = ""
        castLoading = true
        refreshLocalVolume()
        viewModelScope.launch {
            val st = runCatching { LibraryRepository.castStatus() }.getOrNull()
            castLoading = false
            if (st != null) {
                castState = st
                castAllowed = st.castAllowed
                if (!st.castAllowed) {
                    castSheetOpen = false
                    toast("当前账号未开启小爱流转，请联系管理员")
                    return@launch
                }
                if (st.deviceName.isNotBlank()) castDeviceName = st.deviceName
                // 快照里带了上次读到的音箱音量：流转中且当前没值/没在拖动时先用上，不用等下一轮轮询
                val v = st.status?.volume ?: -1
                if (castOn && v >= 0 && castVolume == null && !castVolumeDragging && !castVolumeSending) {
                    castVolume = v
                }
            } else if (castState == null) {
                castMessage = "读取小爱音箱状态失败，请检查服务端连接"
            }
        }
    }

    fun closeCastSheet() {
        castSheetOpen = false
    }

    /** 读取本机媒体音量（0–100 映射系统档位），打开流转弹窗时调用 */
    fun refreshLocalVolume() {
        val am = appContext?.getSystemService(Context.AUDIO_SERVICE) as? android.media.AudioManager ?: return
        val max = am.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC)
        val cur = am.getStreamVolume(android.media.AudioManager.STREAM_MUSIC)
        localVolume = if (max > 0) (cur * 100f / max).roundToInt().coerceIn(0, 100) else 0
    }

    /** 拖动「本机」音量条：直接改系统媒体音量（0–100 → 系统档位；flags=0 不弹系统音量面板） */
    fun onLocalVolumeChange(v: Int) {
        val p = v.coerceIn(0, 100)
        localVolume = p
        val am = appContext?.getSystemService(Context.AUDIO_SERVICE) as? android.media.AudioManager ?: return
        val max = am.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC)
        if (max <= 0) return
        val idx = (p * max / 100f).roundToInt().coerceIn(0, max)
        runCatching { am.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, idx, 0) }
    }

    /** 拖动流转弹层里的音量条：只改本地显示，不发请求（松手时由 [onCastVolumeDragEnd] 提交） */
    fun onCastVolumeDrag(v: Int) {
        if (!castOn) return
        castVolumeDragging = true
        castVolume = v.coerceIn(0, 100)
    }

    /** 松开音量条：把最终音量提交给服务端（`POST /api/v1/cast/volume`） */
    fun onCastVolumeDragEnd() {
        if (!castOn) return
        castVolumeDragging = false
        val v = castVolume ?: return
        sendCastVolume(v)
    }

    private fun sendCastVolume(v: Int) {
        val seq = ++castVolumeSeq
        castVolumeSending = true
        viewModelScope.launch {
            val r = runCatching { LibraryRepository.castVolume(v) }
            if (seq == castVolumeSeq) castVolumeSending = false
            if (!castOn || seq != castVolumeSeq) return@launch
            r.onSuccess { actual ->
                // 期间用户又拖了就不覆盖本地值
                if (!castVolumeDragging) castVolume = actual
                Log.i("FnCast", "volume set -> $actual")
            }.onFailure { e ->
                Log.w("FnCast", "volume set failed: ${e.message}")
                if (!castVolumeDragging) {
                    appContext?.let {
                        Toast.makeText(it, "调节小爱音量失败：${e.message ?: "请稍后重试"}", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }

    /** 流转模式下当前播放位置（按可冻结歌曲时钟推算，夹在 [0, 时长] 内；仅用于界面显示与接回本机） */
    private fun castPosMs(): Long {
        val base = castPosBase
        val pos = if (castPlaying && castAnchored && castSrvAt > 0L) base + (System.currentTimeMillis() - castAt) else base
        val dur = castDurationMs.takeIf { it > 0L } ?: current.durationMs
        return pos.coerceAtLeast(0L).let { if (dur > 0L) it.coerceAtMost(dur) else it }
    }

    /** 流转模式下的下一首/上一首下标（随机模式直接随机挑一首，不依赖本机播放器的 shuffle 顺序） */
    private fun castStepIndex(forward: Boolean): Int {
        val size = queue.size
        if (size <= 1) return 0
        if (playMode == PlayMode.Shuffle) {
            var r = kotlin.random.Random.nextInt(size)
            if (r == index) r = (r + 1) % size
            return r
        }
        return if (forward) (index + 1) % size else (index - 1 + size) % size
    }

    /**
     * 给系统媒体会话（状态栏 / 锁屏 / 通知卡片）看的流转影子状态；未流转返回 null（会话走本机 ExoPlayer 真实状态）。
     * 流转时本机 ExoPlayer 已暂停静音，不这样做系统媒体卡片只会显示「已暂停、没有进度」。
     */
    private fun castShadow(): CastShadow? {
        if (!castOn) return null
        val t = queue.getOrNull(index) ?: return null
        val dur = castDurationMs.takeIf { it > 0L } ?: t.durationMs
        return CastShadow(
            playing = castPlaying,
            index = index,
            positionMs = castPosMs(),
            durationMs = dur,
            item = castItemFor(t),
            serverManaged = castQueueManaged,
        )
    }

    private fun castModeParam(): String = when (playMode) {
        PlayMode.RepeatOne -> "one"
        PlayMode.Shuffle -> "shuffle"
        else -> "list"
    }

    private suspend fun requestCastQueuePlay(targetIndex: Int): com.qingning.eco.client.CastPushResult {
        val ids = queue.map { it.id }
        val tid = queue.getOrNull(targetIndex)?.id.orEmpty()
        return LibraryRepository.castQueue(ids, targetIndex, tid, castModeParam(), true)
    }

    /** 服务端托管队列把歌切到了另一首：更新本地队列下标与流转时钟，不自行推流 */
    private fun adoptServerCastTrack(lc: CastLast, qInfo: CastQueueInfo?) {
        val idx = when {
            qInfo != null && qInfo.index in queue.indices && queue[qInfo.index].id == lc.trackId -> qInfo.index
            else -> queue.indexOfFirst { it.id == lc.trackId }
        }
        if (idx >= 0) index = idx
        castEndedToken = ""
        castToken = lc.token
        castDurationMs = if (lc.durationMs > 0L) lc.durationMs else queue.getOrNull(index)?.durationMs ?: 0L
        castPosBase = 0L
        castAt = System.currentTimeMillis()
        castSrvAt = 0L
        castAnchored = false
        castPlaying = true
        castFails = 0
        castLastRepPos = 0L
        castPosMoved = false
        castLastRepAt = 0L
        castFrozen = false
        positionMs = 0L
        playing = true
        markCommand()
        PlaybackBridge.notifyCastChanged()
    }

    /** 流转曲目的媒体项（标题 / 歌手 / 封面，系统媒体卡片显示用）；同一首的元数据没变就复用 */
    private var castItemCache: Pair<String, MediaItem>? = null
    private fun castItemFor(t: Track): MediaItem {
        val key = t.id + "|" + OnlineAssets.mediaArtworkUri(t).orEmpty()
        castItemCache?.let { if (it.first == key) return it.second }
        val item = PlaybackBridge.mediaItemFor(t)
        castItemCache = key to item
        return item
    }

    /** 系统媒体控件（通知卡片 / 锁屏 / 蓝牙媒体键）在流转期间下发的指令：转给流转控制，不碰本机静音中的播放器 */
    private fun handleCastControl(control: CastControl) {
        if (!castOn) return
        when (control) {
            CastControl.Play -> if (!castPlaying) castTogglePlay()
            CastControl.Pause -> if (castPlaying) castTogglePlay()
            CastControl.Next -> next()
            CastControl.Previous -> previous()
            // 停止键（含划掉通知）：与桌面端一致，播放中则暂停流转（不误停占用、也不把声音接回本机）
            CastControl.Stop -> if (castPlaying) castTogglePlay()
            CastControl.SeekBlocked -> appContext?.let {
                Toast.makeText(it, "小爱音箱播放时暂不支持拖动进度", Toast.LENGTH_SHORT).show()
            }
        }
    }

    /** 弹层里点「推送到小爱音箱」：把当前曲推给音箱，进入流转模式（本机静音） */
    fun castPushCurrent() {
        if (castBusy) return
        val t = current
        if (t.id.isBlank()) {
            castMessage = "还没有播放中的歌曲"
            return
        }
        val st = castState
        if (st != null) {
            if (!st.loggedIn) {
                castMessage = if (st.configured || st.account.isNotBlank()) {
                    "小米账号登录已失效，请到网页端「设置 → 小爱音箱」重新登录或扫码"
                } else {
                    "请先在网页端「设置 → 小爱音箱」扫码绑定小米账号"
                }
                return
            }
            if (st.deviceName.isBlank()) {
                castMessage = "还没有选择音箱，请先在网页端「设置 → 小爱音箱」选一台小爱音箱"
                return
            }
            val lock = st.castLock
            if (lock.busy && !lock.mine) {
                castMessage = "小爱音箱正由「${lock.name.ifBlank { "其他用户" }}」推送中，等对方结束推送后再试"
                return
            }
        }

        val already = castOn
        val wasLocalPlaying = playing
        val localPos = positionMs
        castMessage = ""
        castBusy = true
        val seq = ++castPushSeq
        val gen = ++castGen
        castEndedToken = ""
        castToken = ""
        castFails = 0
        castLastRepPos = 0L
        castPosMoved = false
        castLastRepAt = 0L
        castFrozen = false
        castAnchored = false
        castSrvAt = 0L
        castDurationMs = t.durationMs
        castPosBase = 0L
        castAt = System.currentTimeMillis()
        if (!already) {
            // 进入流转模式：本机静音（暂停本地播放器，不出声），界面进度/播放状态改由音箱驱动
            castOn = true
            if (PlaybackBridge.ready) PlaybackBridge.pauseLocal()
        }
        castPlaying = true
        playing = true
        positionMs = 0L
        playerDurationMs = 0L
        markCommand()
        PlaybackBridge.notifyCastChanged()

        viewModelScope.launch {
            val r = runCatching { requestCastQueuePlay(index) }
            if (gen != castGen || seq != castPushSeq) {
                if (seq == castPushSeq) castBusy = false
                return@launch
            }
            castBusy = false
            r.onSuccess { res ->
                castToken = res.lastCast?.token.orEmpty()
                castQueueManaged = res.queue?.active == true
                if (!castQueueManaged) {
                    castMessage = "当前服务端不支持托管流转，循环模式由本机控制"
                }
                if (res.deviceName.isNotBlank()) castDeviceName = res.deviceName
                castDurationMs = res.lastCast?.durationMs?.takeIf { it > 0L } ?: t.durationMs
                castPosBase = 0L
                castAt = System.currentTimeMillis()
                castSrvAt = 0L
                castAnchored = false // 等轮询确认音箱真的在播我们的流后，时钟才开始走
                castPlaying = true
                castFails = 0
                castLastRepPos = 0L
                castPosMoved = false
                castLastRepAt = 0L
                castFrozen = false
                castSheetOpen = false
                Log.i("FnCast", "push ok: ${t.title} device=$castDeviceName token=${castToken.take(6)} transcode=${res.transcode} format=${res.format}")
                if (!already && !castQueueManaged) maybePromptCastBackground()
                val extra = if (res.transcode) "（已转为 ${res.format.uppercase()}）" else ""
                appContext?.let {
                    Toast.makeText(it, "已推送到「${castDeviceName.ifBlank { "小爱音箱" }}」：${t.title}$extra", Toast.LENGTH_SHORT).show()
                }
                startCastSync()
                PlaybackBridge.notifyCastChanged()
            }.onFailure { e ->
                val msg = e.message ?: "推送失败"
                if (!already) {
                    // 从本机发起的推送失败：退回本机，恢复原来的进度与播放状态
                    castFallbackToLocal("推送到小爱失败：$msg", localPos, autoPlay = wasLocalPlaying)
                } else {
                    castPlaying = false
                    castToken = ""
                    castMessage = "推送到小爱失败：$msg"
                    PlaybackBridge.notifyCastChanged()
                    appContext?.let { Toast.makeText(it, "推送到小爱失败：$msg", Toast.LENGTH_SHORT).show() }
                }
            }
        }
    }

    /** 流转模式下切歌：本机静音不动，只把新曲推给音箱并更新界面 */
    private fun castStartTrack(i: Int) {
        if (queue.isEmpty()) return
        val safe = i.coerceIn(0, queue.lastIndex)
        val t = queue[safe]
        index = safe
        retargetSleepAfterTrack()
        positionMs = 0L
        playerDurationMs = 0L
        playing = true
        markCommand()
        notePlay()
        castEndedToken = ""
        val seq = ++castPushSeq
        val gen = ++castGen
        castToken = ""
        castFails = 0
        castLastRepPos = 0L
        castPosMoved = false
        castLastRepAt = 0L
        castFrozen = false
        castAnchored = false
        castSrvAt = 0L
        castDurationMs = t.durationMs
        castPosBase = 0L
        castAt = System.currentTimeMillis()
        castPlaying = true
        castBusy = true
        PlaybackBridge.notifyCastChanged()
        viewModelScope.launch {
            val r = runCatching { requestCastQueuePlay(safe) }
            if (gen != castGen || seq != castPushSeq) {
                if (seq == castPushSeq) castBusy = false
                return@launch
            }
            castBusy = false
            r.onSuccess { res ->
                castToken = res.lastCast?.token.orEmpty()
                castQueueManaged = res.queue?.active == true
                if (!castQueueManaged) {
                    castMessage = "当前服务端不支持托管流转，循环模式由本机控制"
                }
                if (res.deviceName.isNotBlank()) castDeviceName = res.deviceName
                castDurationMs = res.lastCast?.durationMs?.takeIf { it > 0L } ?: t.durationMs
                castPosBase = 0L
                castAt = System.currentTimeMillis()
                castSrvAt = 0L
                castAnchored = false // 等轮询确认音箱真的在播我们的流后，时钟才开始走
                castPlaying = true
                castFails = 0
                castLastRepPos = 0L
                castPosMoved = false
                castLastRepAt = 0L
                castFrozen = false
                if (res.transcode) {
                    appContext?.let { Toast.makeText(it, "已转为 ${res.format.uppercase()} 并推送到小爱音箱", Toast.LENGTH_SHORT).show() }
                }
                startCastSync()
                PlaybackBridge.notifyCastChanged()
            }.onFailure { e ->
                castPlaying = false
                castToken = ""
                PlaybackBridge.notifyCastChanged()
                appContext?.let { Toast.makeText(it, "推送到小爱失败：${e.message ?: "未知错误"}", Toast.LENGTH_SHORT).show() }
                // 失败可能是被其他用户占用：刷新一次占用状态，弹层里给出占用者
                viewModelScope.launch {
                    runCatching { LibraryRepository.castStatus() }.getOrNull()?.let { castState = it }
                }
            }
        }
    }

    /** 流转模式下的播放/暂停：发给小爱音箱（乐观更新，失败回滚） */
    private fun castTogglePlay() {
        if (!castOn) return
        if (castToken.isBlank()) {
            // 上次推送没成功：重推当前曲
            castStartTrack(index)
            return
        }
        val wasPlaying = castPlaying
        val target = !wasPlaying
        if (wasPlaying) castPosBase = castPosMs()
        castPlaying = target
        castAnchored = true
        castSrvAt = 0L // 以接下来第一次 live 的服务端时间为新锚点，不补算指令在途 / 暂停期间
        castAt = System.currentTimeMillis()
        castLastRepPos = 0L
        castPosMoved = false
        castLastRepAt = 0L
        castFrozen = false
        playing = target
        positionMs = castPosMs()
        markCommand()
        persistSession()
        PlaybackBridge.notifyCastChanged()
        viewModelScope.launch {
            val r = runCatching { if (wasPlaying) LibraryRepository.castPause() else LibraryRepository.castResume() }
            if (!castOn) return@launch
            r.onSuccess { st ->
                castPlaying = target
                castAnchored = true
                castSrvAt = 0L
                castAt = System.currentTimeMillis()
                if (st.positionMs > 0L) castPosBase = st.positionMs
                castLastRepPos = 0L
                castPosMoved = false
                castLastRepAt = 0L
                castFrozen = false
                playing = target
                positionMs = castPosMs()
                PlaybackBridge.notifyCastChanged()
            }.onFailure { e ->
                castPlaying = wasPlaying
                castSrvAt = 0L
                castAt = System.currentTimeMillis()
                playing = wasPlaying
                PlaybackBridge.notifyCastChanged()
                appContext?.let { Toast.makeText(it, "控制小爱音箱失败：${e.message ?: "未知错误"}", Toast.LENGTH_SHORT).show() }
            }
        }
    }

    /** 状态轮询：约 1 秒问一次 /api/v1/cast/live，把音箱的真实状态、进度套回界面 */
    private fun startCastSync() {
        castSyncJob?.cancel()
        val gen = castGen
        castSyncJob = viewModelScope.launch {
            var wait = 900L
            while (castOn && gen == castGen) {
                delay(wait)
                if (!castOn || gen != castGen) break
                if (castBusy) {
                    wait = 400L
                    continue
                }
                val token = castToken
                if (token.isBlank()) {
                    wait = 400L
                    continue
                }
                val liveRes = runCatching { LibraryRepository.castLive() }
                val live = liveRes.getOrNull()
                if (!castOn || gen != castGen) break
                if (live == null) {
                    // 管理员关闭了本账号的流转权限（403 未开启小爱流转）：立即退出流转接回本机，不再重试
                    if (liveRes.exceptionOrNull()?.message?.contains("小爱流转") == true) {
                        castAllowed = false
                        castFallbackToLocal("当前账号未开启小爱流转，已切回本机播放", castPosMs(), autoPlay = true)
                        break
                    }
                    castFails++
                    if (castFails >= 4) {
                        // 网络失败不能证明音箱已停止；继续保持本机静音，避免音箱仍播时双播。
                        castPlaying = false
                        playing = false
                        castMessage = "无法确认小爱音箱状态，本机保持静音以避免双播；可手动切回本机"
                        PlaybackBridge.notifyCastChanged()
                        appContext?.let { Toast.makeText(it, castMessage, Toast.LENGTH_LONG).show() }
                        break
                    }
                    wait = 1500L
                    continue
                }
                if (castToken != token) {
                    // 新的推流在途：这一轮结果属于旧曲，下轮再对齐
                    wait = 500L
                    continue
                }
                val lc = live.lastCast
                if (lc == null) {
                    // 服务端已没有本次流转会话（管理员强制结束 / 服务重启）：退出流转，本机接着放
                    castFallbackToLocal("小爱推送已被结束，已切回本机播放", castPosMs(), autoPlay = true)
                    break
                }
                val srvQueue = live.queue
                val srvManaged = srvQueue?.active == true
                if (castQueueManaged != srvManaged) {
                    castQueueManaged = srvManaged
                    PlaybackBridge.notifyCastChanged()
                }
                if (lc.token.isNotBlank() && lc.token != token) {
                    if (castQueueManaged) {
                        // 服务端托管队列自动切歌了：接管新歌显示与进度，本端不推流
                        adoptServerCastTrack(lc, srvQueue)
                    }
                    // 非托管时另一边（网页 / 平板）重新推了别的歌：本轮跳过，下一轮再处理
                    wait = 500L
                    continue
                }
                castFails = 0
                applyCastLive(live.status, lc, live.serverNow)
                wait = if (castPlaying) 900L else 1800L
            }
        }
    }

    /**
     * 把一次实时探测结果套到流转状态与界面。
     *
     * 判定核心是「可冻结的歌曲时钟」：
     *  - 时钟只在确认音箱在播我们推的流时走；暂停 / 小爱语音打断 / 按键暂停 / 位置冻结 / 尚未起播时停住；
     *  - 推进用服务端时间戳 serverNow 的差值，不看本机时钟与服务端时钟的偏差；
     *  - 只有时钟走到曲尾（或停止时已在曲尾附近）才算自然播完；中途停下只当暂停，绝不切歌。
     */
    private fun applyCastLive(stt: CastStatusInfo, lc: CastLast, serverNow: Long) {
        if (!castOn) return
        val now = System.currentTimeMillis()
        val T = if (serverNow > 0L) serverNow else now
        val elapsed = if (castSrvAt > 0L && T >= castSrvAt) T - castSrvAt else 0L
        castSrvAt = T
        if (stt.durationMs in 5000L..10_800_000L) castDurationMs = stt.durationMs
        val dur = castDurationMs.takeIf { it > 0L } ?: current.durationMs
        val reportedPos = stt.positionMs.coerceAtLeast(0L)
        val ours = stt.playing && stt.isOurs
        val clamp = { v: Long -> if (dur > 0L) v.coerceIn(0L, dur) else v.coerceAtLeast(0L) }
        val wasPlaying = castPlaying
        var reanchor = false
        val posUsable = reportedPos > 0L && (dur <= 0L || reportedPos <= dur + 5000L)
        val curPos = if (posUsable) reportedPos else 0L
        val prevRepPos = castLastRepPos
        if (ours && posUsable) {
            if (reportedPos != castLastRepPos) {
                castFrozen = false
                castLastRepPos = reportedPos
                castLastRepAt = now
            } else if (castLastRepPos > 0L && !castFrozen && castLastRepAt > 0L && now - castLastRepAt >= CAST_FROZEN_MS) {
                castFrozen = true
            }
        }
        val frozen = castFrozen && ours
        if (castPlaying && castAnchored && !frozen) castPosBase += elapsed
        if (ours && !frozen) {
            if (!castAnchored) {
                castAnchored = true
                castPlaying = true
                castPosBase = curPos
                castLastRepPos = curPos
                castLastRepAt = if (curPos > 0L) now else 0L
            } else if (!castPlaying) {
                castPlaying = true
                castFrozen = false
                castLastRepPos = curPos
                castLastRepAt = if (curPos > 0L) now else 0L
                if (curPos > 0L) castPosBase = clamp(curPos)
            } else if (posUsable && reportedPos != prevRepPos) {
                if (kotlin.math.abs(reportedPos - castPosBase) > 1500L) reanchor = true
                castPosBase = reportedPos
            }
            // 墙上时钟最多领先实测位置 1.5s：防止位置卡住但 4s 冻结阈值未到期间多走越界误切歌
            if (posUsable && curPos > 0L) castPosBase = minOf(castPosBase, curPos + 1500L)
            castAt = now
            if (dur > 0L && castPosBase >= dur + 1500L) {
                castDoEnded(lc)
                return
            }
        } else if (frozen) {
            if (curPos > 0L) castPosBase = curPos
            if (dur > 0L && castPosBase >= dur + 1500L) {
                castDoEnded(lc)
                return
            }
            castPlaying = false
            castAnchored = true
            castAt = now
        } else if (stt.status == 2) {
            castPlaying = false
            castAnchored = true
            castAt = now
            if (curPos > 0L) castPosBase = clamp(curPos)
            castLastRepPos = 0L
            castLastRepAt = 0L
            castFrozen = false
        } else if (stt.playing && !stt.isOurs) {
            castFallbackToLocal("小爱音箱开始播放其它内容，已切回本机播放", castPosMs(), autoPlay = true)
            return
        } else {
            if (!castAnchored) {
                castAt = now
            } else if (castPlaying) {
                val ended = dur > 0L && (castPosBase >= dur - 1500L || (reportedPos > 0L && reportedPos >= dur - 1500L))
                if (ended) {
                    castDoEnded(lc)
                    return
                }
                castPlaying = false
                castAt = now
                castLastRepPos = 0L
                castLastRepAt = 0L
                castFrozen = false
            } else {
                castAt = now
                castLastRepPos = 0L
                castLastRepAt = 0L
                castFrozen = false
            }
        }
        playing = castPlaying
        positionMs = castPosMs()
        if (dur > 0L) playerDurationMs = dur
        if (wasPlaying != castPlaying || reanchor) PlaybackBridge.notifyCastChanged()
        if (stt.volume >= 0 && !castVolumeDragging && !castVolumeSending) castVolume = stt.volume
    }

    /** 这一首自然放完：按播放模式自动续播下一首（单曲循环重推同一首） */
    private fun castDoEnded(lc: CastLast) {
        if (!castOn) return
        val token = lc.token
        if (token.isNotBlank() && castEndedToken == token) return
        castEndedToken = token
        // 定时关闭「播完当前歌曲」：音箱自然放完的正是跟踪曲目 → 退出（手动切歌走 castStartTrack 不会进这里）
        if (sleepAfterTrack && lc.trackId == sleepTrackId) {
            exitForSleep()
            return
        }
        if (queue.isEmpty()) {
            castPlaying = false
            playing = false
            PlaybackBridge.notifyCastChanged()
            return
        }
        if (castQueueManaged) {
            // 服务端托管连播：切下一首由服务端完成，本端停本地时钟等下一次轮询的新 token
            castPlaying = false
            playing = false
            PlaybackBridge.notifyCastChanged()
            return
        }
        val nextIdx = when {
            playMode == PlayMode.RepeatOne -> index
            queue.size <= 1 -> 0
            else -> castStepIndex(forward = true)
        }
        Log.i("FnCast", "track ended token=${token.take(6)} mode=$playMode -> next index=$nextIdx ${queue.getOrNull(nextIdx)?.title}")
        castStartTrack(nextIdx)
    }

    /** 退出流转模式（不碰播放器；调用方负责把本机播放接回来或清空状态） */
    /** 冷启动/回前台发现服务端托管队列正在连播（本机杀后台、关网页后服务端仍在推）：直接接回显示与控制，不重复推流 */
    private fun adoptServerManagedQueue(qInfo: CastQueueInfo, lc: CastLast, deviceName: String) {
        val byId = tracks.associateBy { it.id }
        val rebuilt = qInfo.trackIds.mapNotNull { byId[it] }
        if (rebuilt.isEmpty()) return
        val idx = when {
            rebuilt.getOrNull(qInfo.index)?.id == lc.trackId -> qInfo.index
            rebuilt.indexOfFirst { it.id == lc.trackId } >= 0 -> rebuilt.indexOfFirst { it.id == lc.trackId }
            else -> 0
        }
        if (PlaybackBridge.ready) PlaybackBridge.pauseLocal()
        queue = rebuilt
        index = idx
        libraryLoaded = true
        castQueueManaged = true
        castOn = true
        castEndedToken = ""
        castToken = lc.token
        if (deviceName.isNotBlank()) castDeviceName = deviceName
        castDurationMs = if (lc.durationMs > 0L) lc.durationMs else rebuilt[idx].durationMs
        castPosBase = lc.pausedMs.coerceAtLeast(0L)
        castAt = System.currentTimeMillis()
        castSrvAt = 0L
        castAnchored = false
        castPlaying = true
        playing = true
        castFails = 0
        castLastRepPos = 0L
        castPosMoved = false
        castLastRepAt = 0L
        castFrozen = false
        positionMs = castPosBase
        markCommand()
        PlaybackBridge.notifyCastChanged()
        startCastSync()
        Log.i("FnCast", "adopt server-managed queue on open: ${rebuilt.size} tracks index=$idx track=${rebuilt[idx].title}")
    }

    private fun exitCastMode() {
        lastExitCastAt = System.currentTimeMillis()
        castOn = false
        castQueueManaged = false
        castPlaying = false
        castToken = ""
        castGen++
        castSyncJob?.cancel()
        castSyncJob = null
        castBusy = false
        castEndedToken = ""
        castFails = 0
        castLastRepPos = 0L
        castPosMoved = false
        castLastRepAt = 0L
        castFrozen = false
        castAnchored = false
        castSrvAt = 0L
        castSheetOpen = false
        castVolumeSeq++
        castVolumeSending = false
        castVolumeDragging = false
        castVolume = null
        // 退出流转：系统媒体会话改回显示本机 ExoPlayer 的真实状态
        PlaybackBridge.notifyCastChanged()
    }

    /** 弹层里点「取消推送（回到本机）」：停止音箱播放、释放占用，本机从当前进度接着放 */
    fun castCancel() {
        if (!castOn) return
        val pos = castPosMs()
        viewModelScope.launch {
            val stopped = runCatching { LibraryRepository.castStop() }.isSuccess
            if (stopped) {
                castFallbackToLocal("已取消推送，切回本机播放", pos, autoPlay = true)
            } else {
                castMessage = "暂时无法确认音箱已停止，本机保持静音；请重试取消"
                appContext?.let { Toast.makeText(it, castMessage, Toast.LENGTH_LONG).show() }
            }
        }
    }

    /** 退出流转并把本机播放接回来（取消推送 / 推送失败 / 音箱被占用 / 连接失败共用） */
    private fun castFallbackToLocal(message: String?, pos: Long, autoPlay: Boolean) {
        if (!castOn) return
        exitCastMode()
        appContext?.let { if (!message.isNullOrBlank()) Toast.makeText(it, message, Toast.LENGTH_SHORT).show() }
        positionMs = pos.coerceAtLeast(0L)
        playerDurationMs = 0L
        playing = autoPlay
        markCommand()
        suppressSyncUntil = System.currentTimeMillis() + 900L
        if (PlaybackBridge.ready && queue.isNotEmpty()) {
            val rebuilt = PlaybackBridge.setQueue(queue, forceHlsIds)
            Log.i("FnCast", "fallback to local: track=${current.title} index=$index pos=$positionMs rebuilt=$rebuilt autoPlay=$autoPlay")
            PlaybackBridge.playIndex(index, positionMs, autoPlay = autoPlay)
        }
    }

    // ---- 连接 ----

    /**
     * 连接 / 续连的共同前置：读播放模式（顺带拿到 appContext）与播放记录。
     * 曲库会话、音频缓存、在线资源已经在 FnHdApp.onCreate 里 init 过，这里不再重复。
     */
    private fun prepare(context: Context) {
        loadPlayMode(context)
        PlayLog.init(context)
    }

    /** 真实连接：登录 → 拉全量曲目 → 随机队列并开播 */
    fun connect(context: Context, host: String, user: String, password: String) {
        link = LinkState.Connecting
        prepare(context)
        viewModelScope.launch {
            try {
                LibraryRepository.connect(host, user, password)
                link = LinkState.Online(LibraryRepository.host, LibraryRepository.username)
                restoreStarted = true // 已经由这里接管，Activity 重建时 restoreSession 不再重跑
                val first = LibraryRepository.loadTracks(1)
                if (first.isNotEmpty()) tracks = first
                finishLoadingLibrary(first)
                refreshCastAllowed()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                link = LinkState.Failed(e.message ?: "连接失败")
            }
        }
    }

    /** 扫码登录（服务端 0.3.12）：手机上确认后，用服务端签发的一次性会话 token 登录（密码不经过本机） */
    /** 修改自己的登录密码（旧密码 + 新密码）；成功后其他设备被踢下线、当前会话保留 */
    fun changePassword(oldPassword: String, newPassword: String, onDone: (Boolean, String) -> Unit) {
        viewModelScope.launch {
            runCatching { LibraryRepository.changePassword(oldPassword, newPassword) }
                .onSuccess { revoked ->
                    val msg = if (revoked > 0) "密码已修改，其他 $revoked 个设备已退出登录" else "密码已修改"
                    appContext?.let { Toast.makeText(it, msg, Toast.LENGTH_SHORT).show() }
                    onDone(true, msg)
                }
                .onFailure { e -> onDone(false, e.message ?: "修改失败") }
        }
    }

    fun connectWithToken(context: Context, host: String, token: String, user: String) {
        link = LinkState.Connecting
        prepare(context)
        viewModelScope.launch {
            try {
                LibraryRepository.connectWithToken(host, token, user)
                link = LinkState.Online(LibraryRepository.host, LibraryRepository.username)
                restoreStarted = true // 已经由这里接管，Activity 重建时 restoreSession 不再重跑
                val first = LibraryRepository.loadTracks(1)
                if (first.isNotEmpty()) tracks = first
                finishLoadingLibrary(first)
                refreshCastAllowed()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                link = LinkState.Failed(e.message ?: "扫码登录失败")
            }
        }
    }

    /**
     * 启动时静默续连（AppRoot 每次进入都会调）。
     *
     * - 已经恢复过（VM 还活着、只是 Activity 重建）→ 直接返回，别把 11 页再拉一遍；
     * - 构造函数已经吃过本地快照（[bootSnapshot]）→ 曲库首帧就有，这里只补「队列接回 / 续播」和后台静默刷新；
     * - 没有快照（首次 / 刚升级 / 换了 NAS）→ 走原来的「拉全量 → 接回队列 / 随机开播」。
     */
    fun restoreSession(context: Context) {
        prepare(context)
        if (!LibraryRepository.hasSession) return
        if (restoreStarted) return
        restoreStarted = true
        link = LinkState.Online(LibraryRepository.host, LibraryRepository.username)
        if (tracks.isNotEmpty()) {
            // 快照已在 init 里装上：首帧就有内容，这里只接回队列/续播，再后台刷新
            viewModelScope.launch {
                val t0 = System.currentTimeMillis()
                restoreQueue()
                Log.i(
                    "FnHd",
                    "snapshot restore: ${tracks.size} 首 · queue=${queue.size} · ${System.currentTimeMillis() - t0}ms",
                )
                // 已经首屏可用了，后台静默刷新等启动动画过去再跑，不和首屏渲染抢资源
                delay(1_500L)
                refreshLibrary()
                refreshCastAllowed()
            }
            return
        }
        viewModelScope.launch {
            try {
                val first = LibraryRepository.tryRestoreTracks()
                if (first.isNotEmpty()) tracks = first
                finishLoadingLibrary(first)
                refreshCastAllowed()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // 网络/分页失败不能当作空曲库，也不覆盖本地落盘快照
                Log.w("FnHd", "restore library failed: ${e.message}")
            }
        }
    }

    /**
     * 决定播放队列：① 播放器里还有活着的队列（Activity 重建、服务还在放）→ 原样接回
     * ② 快照路径在 init 里已按落盘会话装好（sessionRestored）→ 不再重复读
     * ③ 进程被杀过但 init 没走 ②（当时播放器恰好还在、后来没了）→ 再按落盘恢复一次
     * ④ 首次使用 / 断开重连 → 整库随机新建并开播
     */
    private fun restoreQueue() {
        if (adoptPlayerQueue()) return
        if (sessionRestored) return
        if (restoreSavedSession()) return
        queue = tracks.shuffled()
        index = 0
        positionMs = 0L
        playerDurationMs = 0L
        libraryLoaded = true
        onLibraryReady()
    }

    /**
     * 拉全量曲目（实测 11 页 / 5112 首约 1 秒），然后决定播放队列。
     *
     * 队列的优先级：**接回上次的** > 随机新建。
     * 老逻辑是无条件 `acc.shuffled()` + playIndex(0)，于是「退后台再回前台」时
     * Activity 重建、服务还在放歌，队列被顶掉，听起来就是自己换了一首歌。
     */
    private suspend fun finishLoadingLibrary(first: List<Track>) {
        val previousTracks = tracks
        val acc = try {
            loadAllTracks(first)
        } catch (e: Exception) {
            // 逐页进度可能已经临时写入 tracks：失败时回滚，保留原曲库且不写快照
            tracks = previousTracks
            throw e
        }
        if (acc.isNotEmpty()) tracks = acc
        // 收藏与历史都要在算推荐之前就位；请求失败保留旧状态，成功空结果才清空
        runCatching { LibraryRepository.loadFavoriteIds() }.onSuccess { favorites = it }
        runCatching { LibraryRepository.loadHistory() }.onSuccess { serverHistory = it }
        runCatching { LibraryRepository.playlists() }.onSuccess { playlists = it }
        refreshRecommendedAsync()
        if (acc.isEmpty()) return
        saveSnapshot(acc)
        // ① 播放器里还有队列（Activity 被系统回收、前台服务还在放）→ 原样接回来
        // ② 上次会话落盘过（进程整个被杀）→ 同一首、同一位置接着放
        // ③ 都不是（首次使用 / 断开重连）→ 随机新建队列并开播
        restoreQueue()
    }

    /** 把当前曲库/收藏/历史/推荐写进本地快照（IO 线程）—— 下次冷启动先读它，不用重新拉 11 页 */
    private suspend fun saveSnapshot(tracks: List<Track>) {
        val ctx = appContext ?: return
        val key = LibraryRepository.cacheKey()
        val fav = favorites
        val hist = serverHistory
        val rec = recommended
        withContext(Dispatchers.IO) { LibraryCache.save(ctx, key, tracks, fav, hist, rec) }
    }

    /**
     * 逐页拉全量曲目；[progressive] 为 true 时边拉边更新 tracks，首屏不用等全部页。
     * 任意一页失败都会抛错（由 [finishLoadingLibrary] 回滚 / [refreshLibrary] 保留旧数据）。
     */
    private suspend fun loadAllTracks(first: List<Track>, progressive: Boolean = true): List<Track> =
        loadAllTrackPages(
            first = first,
            idOf = { it.id },
            pageSize = 500,
            fetch = { page, size -> LibraryRepository.loadTracks(page, size) },
            onProgress = { next -> if (progressive) tracks = next },
        )

    /**
     * 后台刷新曲库 / 收藏 / 历史 / 推荐，刷新完写快照。
     * **不动正在播放的队列**（跟「重新扫描」同一套规则），队列为空时才建队列。
     * 任一请求失败时保留本地已有状态并返回 false，绝不用不完整结果覆盖快照。
     * 数据都没变时不重算推荐、不重写快照（[force] 为 true 时无论如何都重算，供「重新扫描」用）。
     */
    private suspend fun refreshLibrary(force: Boolean = false): Boolean {
        val first = try {
            LibraryRepository.loadTracks(1)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("FnHd", "refresh library failed: ${e.message}")
            return false
        }
        val fresh = try {
            loadAllTracks(first, progressive = false)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("FnHd", "refresh library pages failed: ${e.message}")
            return false
        }
        var changed = false
        if (fresh.isNotEmpty() && fresh != tracks) {
            tracks = fresh
            changed = true
            if (queue.isEmpty()) {
                queue = fresh.shuffled()
                index = 0
                libraryLoaded = true
                onLibraryReady()
            }
        }
        runCatching { LibraryRepository.loadFavoriteIds() }.onSuccess { newFav ->
            if (newFav != favorites) {
                favorites = newFav
                changed = true
            }
        }
        runCatching { LibraryRepository.loadHistory() }.onSuccess { newHist ->
            if (newHist != serverHistory) {
                serverHistory = newHist
                changed = true
            }
        }
        if (changed || force) refreshRecommendedAsync()
        if (fresh.isNotEmpty() && (changed || force)) saveSnapshot(fresh)
        return true
    }

    /**
     * 设置页「重新扫描」：重拉曲库 / 收藏 / 历史并重算推荐；
     * **不动正在播放的队列**（正在听的那首不打断），曲库为空时才建队列。
     */
    fun rescanLibrary() {
        if (!LibraryRepository.hasSession || scanning) return
        scanning = true
        viewModelScope.launch {
            try {
                val ok = refreshLibrary(force = true)
                appContext?.let {
                    val msg = if (ok) "重新扫描完成 · 曲库 ${tracks.size} 首" else "重新扫描失败，已保留本地曲库"
                    Toast.makeText(it, msg, Toast.LENGTH_SHORT).show()
                }
            } finally {
                scanning = false
            }
        }
    }

    /** 音乐库排序胶囊：按最近添加 → 歌名 → 歌手 → 时长轮换 */
    fun cycleLibrarySort() {
        librarySort = librarySort.next()
    }

    /**
     * 设置页「清除缓存」：音频缓存 + 歌词/封面缓存全清。
     * 只动 filesDir 下这三类可再生的缓存 —— 登录态、播放记录与播放模式都不碰。
     * 正在放的这首即使是从本地缓存读的也不受影响（播放器已持有句柄），
     * 下次装队列会自然回退到在线流，随后按需重新下载。
     */
    fun clearCache() {
        if (clearingCache) return
        clearingCache = true
        viewModelScope.launch {
            val freed = withContext(Dispatchers.IO) {
                AudioCache.clearAll() + OnlineAssets.clearFiles()
            }
            // 内存索引必须在主线程清（covers 是 SnapshotStateMap，界面靠它刷新）
            OnlineAssets.forgetIndex()
            coverEnsuredId = ""
            lyricCache.clear()
            loadLyric() // 当前这首的歌词重新取一次，歌词区不会空着
            // 播放器队列里可能还挂着刚删掉的本地文件地址：重建媒体源，当前曲从断点接着放
            // （流转中本机播放器静音不动，退出流转时 setQueue 会按缓存变化自动重建）
            if (!castOn && queue.isNotEmpty()) {
                val pos = positionMs
                val wasPlaying = PlaybackBridge.playWhenReady
                suppressSyncUntil = System.currentTimeMillis() + 1_200L
                markCommand()
                if (PlaybackBridge.ready && PlaybackBridge.setQueue(queue, forceHlsIds, force = true)) {
                    PlaybackBridge.playIndex(index, pos, autoPlay = wasPlaying)
                }
            }
            cacheClearedTick++
            clearingCache = false
            appContext?.let {
                Toast.makeText(it, "已清除 ${formatBytes(freed)} 缓存", Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun disconnect() {
        resetSleepState()
        if (castOn) {
            // 断开连接顺手取消推送、释放音箱占用
            viewModelScope.launch { runCatching { LibraryRepository.castStop() } }
            exitCastMode()
        }
        transcodeJob?.cancel()
        transcodeJob = null
        stopActiveTranscode()
        PlaybackBridge.stopAndClear()
        forceHlsIds = emptySet()
        transcodeTier.clear()
        LibraryRepository.logout()
        link = LinkState.Disconnected
        tracks = emptyList()
        queue = emptyList()
        index = 0
        positionMs = 0L
        playerDurationMs = 0L
        playing = false
        favorites = emptySet()
        playlists = emptyList()
        playlistDetail = null
        playlistBusy = false
        playlistPickerTrack = null
        lyrics = emptyList()
        recommended = emptyList()
        serverHistory = emptyList()
        byIdCache = null
        artistGroupsCache = null
        lyricCache.clear()
        libraryLoaded = false
        sessionRestored = false
        restoreStarted = false
        libraryFilter = "all"
        librarySort = LibrarySort.Recent
        // 断开连接就把会话快照清掉，下次连上按「首次」随机开播
        appContext?.getSharedPreferences(PREF_SESSION, Context.MODE_PRIVATE)?.edit()?.clear()?.apply()
        // 曲库本地快照一起清：换了服务端或断了线，下次启动不该还显示旧库
        appContext?.let { LibraryCache.clear(it) }
    }

    // ---- 本地快照（放在类末尾：init 在 Kotlin 里按声明顺序执行，必须排在所有属性初始化之后，否则会被后面的初始值覆盖）----

    /**
     * 本地曲库快照：构造 VM 时同步读（实测 4000 首约 70ms），首帧就有曲库 / 收藏 / 推荐 / 当前曲，
     * 不会先闪一帧「暂无曲目」、占位三宫格和占位推荐卡。读不到（首次 / 换了 NAS / 版本变了）就是 null。
     */
    private val bootSnapshot: LibraryCache.Snapshot? =
        if (LibraryRepository.hasSession) {
            LibraryRepository.context?.let { LibraryCache.load(it, LibraryRepository.cacheKey()) }
        } else {
            null
        }

    init {
        appContext = LibraryRepository.context
        bootSnapshot?.takeIf { it.tracks.isNotEmpty() }?.let { snap ->
            tracks = snap.tracks
            favorites = snap.favorites
            serverHistory = snap.history
            recommended = snap.recommended
            // 进程被杀过：先把落盘的「上次那首 + 位置」直接装进界面，首帧就是对的歌，
            // 不会先闪一下曲库第一首再跳过去。只改 UI 状态不改播放器（attachPlayer 就绪后再开播）。
            // 播放器还活着（服务在放）时不能这么做 —— 队列以播放器为准，交给 restoreSession 里的 adoptPlayerQueue。
            if (!PlaybackBridge.ready) restoreSavedSession(applyToPlayer = false)
        }
    }
}
