package com.qingning.tvmusic.ui

import android.content.Context
import android.util.Log
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.qingning.eco.client.loadAllTrackPages
import com.qingning.tvmusic.data.AudioCache
import com.qingning.tvmusic.data.LibraryCache
import com.qingning.tvmusic.data.LibraryRepository
import com.qingning.tvmusic.data.Lrc
import com.qingning.tvmusic.data.LyricLine
import com.qingning.tvmusic.data.OnlineAssets
import com.qingning.tvmusic.data.PlayLog
import com.qingning.tvmusic.data.Recommender
import com.qingning.tvmusic.data.model.LinkState
import com.qingning.tvmusic.data.model.groupByArtist
import com.qingning.tvmusic.data.model.Track
import com.qingning.tvmusic.playback.PlayMode
import com.qingning.tvmusic.playback.PlaybackBridge
import com.qingning.tvmusic.ui.components.formatBytes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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

/** 曲库还没加载完时的占位曲目：界面各处都能安全读 [TvViewModel.current]，不会崩也不会显示假歌名 */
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
 * 车机端唯一状态容器。
 * 播放类方法先改 UI 状态再落到 [PlaybackBridge]，两者用 [lastCommandAt] 防抖，
 * 避免轮询把过期的播放器位置/下标写回界面。
 */
class TvViewModel : ViewModel() {

    /**
     * 有会话时首帧就按「已连接」算：否则每次冷启动都会先闪一帧连接页（看起来像掉登录 / 要重新载入），
     * 等 LaunchedEffect 里的 restoreSession 把 link 改回 Online 才切回来。
     * LibraryRepository.init 在 FnTvApp.onCreate 里已经跑过，这里读 hasSession 是安全的。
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

    /** 收藏曲目 id（来自 NAS /favorite-track/list，增删实时同步服务端） */
    var favorites by mutableStateOf<Set<String>>(emptySet())
        private set

    /** 播放模式：列表循环 / 单曲循环 / 随机播放；落盘到 SharedPreferences，重启后保持 */
    var playMode by mutableStateOf(PlayMode.ListLoop)
        private set

    /** 落盘用（Toast 提示与读写模式偏好），connect / restoreSession 时拿到 */
    private var appContext: Context? = null

    private companion object {
        const val PREF_PLAY_MODE = "fncar_play_mode"
        const val KEY_PLAY_MODE = "mode"

        /** 会话快照：进程被杀后回到 App 能接着上次那首、那个位置播，而不是重新洗牌 */
        const val PREF_SESSION = "fncar_session"
        const val KEY_SESSION_TRACK = "track"
        const val KEY_SESSION_POS = "pos"
        const val KEY_SESSION_PLAYING = "playing"
        const val KEY_SESSION_REC = "rec"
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
    }

    /** 退到后台（Home / 切到别的应用 / 息屏）时暂停播放；回到前台不自动续播 */
    fun pauseIfPlaying() {
        if (!playing) return
        playing = false
        markCommand()
        persistSession()
        if (PlaybackBridge.ready) PlaybackBridge.pause()
    }

    /** 启动首屏是否就绪：已有曲库（快照/拉到数据），或未登录（该显示连接页） */
    val bootReady: Boolean
        get() = tracks.isNotEmpty() || link !is LinkState.Online

    // ---- 设置页「清除缓存」----

    var clearingCache by mutableStateOf(false)
        private set

    /** 清理完成的计数：设置页 remember 它来刷新占用大小 */
    var cacheClearedTick by mutableStateOf(0)
        private set

    // ---- 自动降级：直连失败/高风险格式 → 服务端转码 HLS（优先高音质）----

    /** 转码档位（从高到低）：flac 无损 → mp3 320 → mp3 128；逐档试到成功为止 */
    private val transcodeTiers = listOf(
        "flac" to 320,
        "mp3" to 320,
        "mp3" to 128,
    )

    /** 非高风险曲目直连失败过、之后改走 HLS 的曲目 id（进队列签名，变了要重建媒体源） */
    private var forceHlsIds = emptySet<String>()

    /** 本次会话已成功建好转码任务的曲目 → 档位下标；该曲目若再报错就降到下一档 */
    private val transcodeTier = HashMap<String, Int>()

    private var transcodeJob: Job? = null
    private var heartbeatJob: Job? = null

    /** 正在服务端转码（持有 HLS 任务）的曲目 id；离开这首时发 quit */
    private var activeTranscodeId: String? = null

    // ---- 导航 ----

    /**
     * 最近一次页面切换是否来自侧栏导航：true 时目标页面不自动把焦点跳到首个内容项，
     * 让焦点留在刚点的侧栏图标上（想继续切栏目直接上下移动即可）；按右键再进入内容区。
     */
    var navFromRail by mutableStateOf(false)
        private set

    /** 最近一次被关闭的覆盖层（播放页用来决定关闭队列 / 歌词页后把焦点还给哪个按钮） */
    var lastClosedOverlay: Overlay? = null
        private set

    fun select(target: Dest) {
        dest = target
        overlay = Overlay.None
        lyricsBack = Overlay.None
        navFromRail = true
    }

    fun openLibrary(filter: String) {
        libraryFilter = filter
        dest = Dest.Library
        overlay = Overlay.None
        navFromRail = false
    }

    fun openPlayer() {
        lastClosedOverlay = null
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

    /** 歌词页从哪来：从播放页进的，退出歌词页要回播放页；从底部播放条进的，回主界面 */
    private var lyricsBack: Overlay = Overlay.None

    /** 关闭当前覆盖层；播放页上的队列 / 歌词页只收起当前层，回退到上一层 */
    fun closeOverlay() {
        val from = overlay
        lastClosedOverlay = from
        overlay = when (from) {
            Overlay.PlayerQueue -> Overlay.Player
            Overlay.Lyrics -> lyricsBack.also { lyricsBack = Overlay.None }
            else -> Overlay.None
        }
        // 覆盖层关闭回到主界面属于「返回」，页面照常把焦点收回首个内容项（不算侧栏导航）
        if (overlay == Overlay.None) navFromRail = false
    }

    /** 全屏歌词页（电视端替代车机驾驶模式） */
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
        startCurrent()
    }

    /**
     * 播放一整份列表（首页三宫格「全部歌曲 / 最近添加 / 收藏」、音乐库的「播放全部」）：
     * 这份列表整份成为新队列，从第一首开始放。空列表直接忽略，不会把正在放的歌停掉。
     */
    fun playAll(list: List<Track>) {
        if (list.isEmpty()) return
        queue = list
        index = 0
        startCurrent()
    }

    /** 随机播一首：整库重新洗牌后从头播，同时把播放模式切到「随机播放」 */
    fun playShuffled() {
        if (tracks.isEmpty()) return
        applyPlayMode(PlayMode.Shuffle, notify = false)
        queue = tracks.shuffled()
        index = 0
        startCurrent()
    }

    /**
     * 从队列第 [i] 首起播（可带断点位置）—— 手动点歌 / 上一首 / 下一首 / 曲库就绪都走这里。
     * 播放器还没挂上时只改界面状态，等 [attachPlayer] 就绪后由 [onLibraryReady] 补一次。
     */
    private fun startAt(i: Int, position: Long = 0L, rebuildQueue: Boolean = true) {
        index = i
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
        playing = !playing
        markCommand()
        persistSession()
        if (PlaybackBridge.ready) PlaybackBridge.toggle()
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
        startAt(stepIndex(forward = true))
    }

    /**
     * 上一首：直接切到前一首。
     * 之前播放超过 3 秒会先「回到开头」，用户点了看起来像没反应/切不动 —— 去掉这个规则。
     */
    fun previous() {
        if (queue.isEmpty()) return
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
        if (notify && changed) {
            appContext?.let { Toast.makeText(it, mode.label, Toast.LENGTH_SHORT).show() }
        }
    }

    fun seekTo(fraction: Float) {
        val target = (durationMs * fraction.coerceIn(0f, 1f)).toLong()
        seekToMs(target)
    }

    fun seekToMs(ms: Long) {
        positionMs = ms
        markCommand()
        if (PlaybackBridge.ready) PlaybackBridge.seekTo(ms)
    }

    /** 由 [attachPlayer] 的轮询循环调用，把播放器的真实状态拉回 UI */
    fun syncFromPlayer(position: Long, duration: Long, isPlaying: Boolean, mediaIndex: Int) {
        // 刚恢复会话、播放器还在 prepare：此时读到的是 0，别让它把断点冲掉
        if (System.currentTimeMillis() < suppressSyncUntil) return
        // 刚下发的切歌指令还在路上：这期间播放器报的是旧值，别拿它覆盖界面
        if (System.currentTimeMillis() - lastCommandAt < 500L) return
        if (mediaIndex in queue.indices && mediaIndex != index) {
            // 自动续播 / 方向盘按键切的歌也走这里，别让推荐只统计手动切歌
            index = mediaIndex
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
        Log.i("FnCar", "adopt player queue: ${rebuilt.size} 首 · index=$index · pos=$positionMs · playing=$playing")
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
        Log.i("FnCar", "restore session: ${track.title} · pos=$pos · playing=$wasPlaying")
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
        viewModelScope.launch {
            var waited = 0
            while (!PlaybackBridge.ready && waited < 80) {
                delay(100)
                waited++
            }
            if (!PlaybackBridge.ready) return@launch
            PlaybackBridge.applyPlayMode(playMode)
            PlaybackBridge.onPlaybackError = { idx, code -> handlePlaybackError(idx, code) }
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
                syncFromPlayer(
                    PlaybackBridge.positionMs,
                    PlaybackBridge.durationMs,
                    PlaybackBridge.isPlaying,
                    PlaybackBridge.mediaIndex,
                )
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

    // ---- 自动降级：服务端转码（HLS） ----

    /**
     * 播放器报错回调（主线程）：可能来自
     *  - 直连格式解不了（E-AC3 / 冷门编码），或
     *  - 高风险格式/上次失败曲目走 HLS 但还没建转码任务（m3u8 返回 resource not found），或
     *  - 已转码档位的 HLS 流本身出错。
     * 统一处理：当前曲目改走服务端转码，档位从高到低试，成功后重建媒体源并从断点续播。
     */
    private fun handlePlaybackError(mediaIndex: Int, code: String) {
        if (queue.isEmpty()) return
        if (transcodeJob?.isActive == true) return
        val i = mediaIndex.takeIf { it in queue.indices } ?: index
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
        // 直连失败过的非高风险曲目：之后这首也走 HLS（换源要重建队列媒体项）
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
            startHeartbeat(track.id)
        }
    }

    /** 转码任务存活心跳：Web 端每 10s 一发，播放期间保持 */
    private fun startHeartbeat(id: String) {
        heartbeatJob?.cancel()
        activeTranscodeId = id
        heartbeatJob = viewModelScope.launch {
            while (true) {
                delay(10_000L)
                if (activeTranscodeId != id) break
                LibraryRepository.transcodeHeartbeat(id)
            }
        }
    }

    /** 离开转码曲目：停心跳、清档位记录（再回来会重新从最高档试）、通知服务端退出任务 */
    private fun stopActiveTranscode() {
        val id = activeTranscodeId ?: return
        activeTranscodeId = null
        heartbeatJob?.cancel()
        heartbeatJob = null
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

    // ---- 连接 ----

    /**
     * 连接 / 续连的共同前置：读播放模式（顺带拿到 appContext）与播放记录。
     * 曲库会话、音频缓存、在线资源已经在 FnTvApp.onCreate 里 init 过，这里不再重复。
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
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                link = LinkState.Failed(e.message ?: "连接失败")
            }
        }
    }

    /** 扫码登录（服务端统一扫码登录）：手机上确认后，用服务端签发的一次性会话 token 登录（密码不经过电视） */
    fun connectWithToken(context: Context, host: String, token: String, user: String) {
        link = LinkState.Connecting
        prepare(context)
        viewModelScope.launch {
            try {
                LibraryRepository.connectWithToken(host, token, user)
                link = LinkState.Online(LibraryRepository.host, LibraryRepository.username)
                restoreStarted = true
                val first = LibraryRepository.loadTracks(1)
                if (first.isNotEmpty()) tracks = first
                finishLoadingLibrary(first)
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
                    "FnCar",
                    "snapshot restore: ${tracks.size} 首 · queue=${queue.size} · ${System.currentTimeMillis() - t0}ms",
                )
                // 已经首屏可用了，后台静默刷新等启动动画过去再跑，不和首屏渲染抢资源
                delay(1_500L)
                refreshLibrary()
            }
            return
        }
        viewModelScope.launch {
            try {
                val first = LibraryRepository.tryRestoreTracks()
                if (first.isNotEmpty()) tracks = first
                finishLoadingLibrary(first)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // 网络/分页失败不能当作空曲库，也不覆盖本地落盘快照
                Log.w("FnTvLegacy", "restore library failed: ${e.message}")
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
        val host = LibraryRepository.host
        val fav = favorites
        val hist = serverHistory
        val rec = recommended
        withContext(Dispatchers.IO) { LibraryCache.save(ctx, host, tracks, fav, hist, rec) }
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
            Log.w("FnTvLegacy", "refresh library failed: ${e.message}")
            return false
        }
        val fresh = try {
            loadAllTracks(first, progressive = false)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("FnTvLegacy", "refresh library pages failed: ${e.message}")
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
            lyricCache.clear()
            loadLyric() // 当前这首的歌词重新取一次，歌词区不会空着
            // 播放器队列里可能还挂着刚删掉的本地文件地址：重建媒体源，当前曲从断点接着放
            if (queue.isNotEmpty()) {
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
        transcodeJob?.cancel()
        transcodeJob = null
        stopActiveTranscode()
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
        // 曲库本地快照一起清：换了 NAS 或断了线，下次启动不该还显示旧库
        appContext?.let { LibraryCache.clear(it) }
    }

    // ---- 本地快照（放在类末尾：init 在 Kotlin 里按声明顺序执行，必须排在所有属性初始化之后，否则会被后面的初始值覆盖）----

    /**
     * 本地曲库快照：构造 VM 时同步读（实测 4000 首约 70ms），首帧就有曲库 / 收藏 / 推荐 / 当前曲，
     * 不会先闪一帧「暂无曲目」、占位三宫格和占位推荐卡。读不到（首次 / 换了 NAS / 版本变了）就是 null。
     */
    private val bootSnapshot: LibraryCache.Snapshot? =
        if (LibraryRepository.hasSession) {
            LibraryRepository.context?.let { LibraryCache.load(it, LibraryRepository.host) }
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
