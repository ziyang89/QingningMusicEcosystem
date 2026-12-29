package com.qingning.phonemusic.playback

import com.qingning.phonemusic.data.OnlineAssets
import android.content.ComponentName
import android.content.Context
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.qingning.phonemusic.data.AudioCache
import com.qingning.phonemusic.data.LibraryRepository
import com.qingning.phonemusic.data.model.Track

/** 系统媒体控件（通知卡片 / 锁屏 / 蓝牙媒体键）在流转期间下发的控制指令 */
enum class CastControl { Play, Pause, Next, Previous, Stop, SeekBlocked }

/**
 * 流转（小爱音箱）影子状态：本机 ExoPlayer 暂停静音期间，系统媒体会话（状态栏 / 锁屏 / 通知卡片）
 * 改按这份状态显示播放中 / 进度 / 当前曲目。由 VM 的 [PlaybackBridge.castShadow] 提供，未流转时为 null。
 */
data class CastShadow(
    val playing: Boolean,
    val index: Int,
    val positionMs: Long,
    val durationMs: Long,
    val item: MediaItem,
    /** 服务端托管连播中（服务端负责切歌）：手机无需持有唤醒锁，息屏也不影响音箱连播 */
    val serverManaged: Boolean = false,
)

/**
 * UI 与播放服务之间的唯一桥。所有播放动作最终落到 PlaybackService 的 ExoPlayer，
 * 因此屏幕、后台、息屏、标准媒体键走的是同一条链路。
 *
 * 队列由 [setQueue] 整份装入，只有内容、顺序或走转码的曲目集合真的变了才重建
 * （用签名比较），这样切歌（[playIndex]）不会意外重建队列、打断播放。
 *
 * 源选择：普通曲目直连 /api/v1/stream（原声）；高风险格式（ALAC 的 m4a 解析会打满堆、DSD 无解码器）
 * 与直连播放报错的曲目改走服务端转码 progressive 直链（/api/v1/transcode/<id>?codec=&bitrate=）。
 * 播放报错经 [onPlaybackError] 交给 VM 降档重试。
 */
object PlaybackBridge {

    private const val TAG = "PlaybackBridge"
    private const val DEMO_AUDIO = "demo_loop"

    private var controller: MediaController? = null
    private var appContext: Context? = null

    /**
     * 流转影子状态提供者（VM 设置，主线程调用）：返回 null 表示未流转，系统媒体会话走本机 ExoPlayer 的真实状态。
     * 见 [CastAwarePlayer]：流转时状态栏进度 / 播放中状态 / 后台保持前台服务都靠它。
     */
    @Volatile
    var castShadow: (() -> CastShadow?)? = null

    /** 系统媒体控件在流转期间下发的控制指令（VM 设置） */
    @Volatile
    var onCastControl: ((CastControl) -> Unit)? = null

    /** 由 [PlaybackService] 注册：把系统媒体会话的状态立即按当前流转/本机状态刷新 */
    @Volatile
    private var castNotifier: (() -> Unit)? = null

    /** 由 [PlaybackService] 注册：直接暂停本机 ExoPlayer（绕过流转影子拦截） */
    @Volatile
    private var localPauseAction: (() -> Unit)? = null

    /** 由 [PlaybackService] 注册：当前曲目封面落盘后让系统媒体卡片重取封面 */
    @Volatile
    private var metadataNotifier: (() -> Unit)? = null

    fun setCastNotifier(notifier: (() -> Unit)?) {
        castNotifier = notifier
    }

    fun setLocalPause(action: (() -> Unit)?) {
        localPauseAction = action
    }

    fun setMetadataNotifier(notifier: (() -> Unit)?) {
        metadataNotifier = notifier
    }

    /** 流转状态变化后调用（主线程）：通知栏 / 锁屏 / 系统媒体卡片立即刷新 */
    fun notifyCastChanged() {
        castNotifier?.invoke()
    }

    /** 当前曲目封面落盘后调用（主线程）：通知栏 / 锁屏媒体卡片立即重取封面，不用重建队列 */
    fun notifyArtworkChanged() {
        metadataNotifier?.invoke()
    }

    /** 系统媒体控件指令转发（主线程） */
    fun dispatchCastControl(control: CastControl) {
        onCastControl?.invoke(control)
    }

    /**
     * 只暂停本机播放器（进入流转时把本机静音用）：绕过流转影子，否则流转中会被当成「暂停音箱」指令。
     * 未流转时与 [pause] 等价。
     */
    fun pauseLocal() {
        val action = localPauseAction
        if (action != null) action() else controller?.pause()
    }

    /** 流转期间持有的 CPU 唤醒锁 + Wi-Fi 锁（息屏后轮询 / 网络都不能停，否则播完不会自动续播下一首） */
    private var castWakeLock: android.os.PowerManager.WakeLock? = null
    private var castWifiLock: android.net.wifi.WifiManager.WifiLock? = null
    private var castAwakeHeld = false

    /**
     * 流转期间保持 CPU 唤醒 + Wi-Fi 不休眠：流转时本机不出声（没有音频硬件持有唤醒锁），
     * 息屏 / 后台后 CPU 休眠或 Wi-Fi 休眠会让流转状态轮询停摆，一首放完就不会自动切下一首。
     * 由 [CastAwarePlayer.notifyCastStateChanged] 在整个流转期间切换（暂停态也保持，等音箱恢复）。
     */
    fun setCastAwake(on: Boolean) {
        val ctx = appContext ?: return
        if (on == castAwakeHeld) return
        castAwakeHeld = on
        if (on) {
            val pm = ctx.getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager
            if (pm != null) {
                val wl = castWakeLock ?: pm.newWakeLock(
                    android.os.PowerManager.PARTIAL_WAKE_LOCK,
                    "QingningMusic:cast",
                ).also {
                    it.setReferenceCounted(false)
                    castWakeLock = it
                }
                // 非引用计数：重复 acquire 只刷新超时（12 小时上限兜底，退出流转 / 服务销毁时释放）
                wl.acquire(12 * 60 * 60 * 1000L)
            }
            try {
                val wm = ctx.getSystemService(Context.WIFI_SERVICE) as? android.net.wifi.WifiManager
                if (wm != null) {
                    val wifi = castWifiLock ?: wm.createWifiLock(
                        android.net.wifi.WifiManager.WIFI_MODE_FULL_HIGH_PERF,
                        "QingningMusic:cast",
                    ).also {
                        it.setReferenceCounted(false)
                        castWifiLock = it
                    }
                    wifi.acquire()
                }
            } catch (e: Exception) {
                Log.w(TAG, "获取 WifiLock 失败: ${e.message}")
            }
        } else {
            runCatching { castWakeLock?.let { if (it.isHeld) it.release() } }
            runCatching { castWifiLock?.let { if (it.isHeld) it.release() } }
        }
    }

    /** 当前是否已「忽略电池优化 / 后台无限制」：息屏后要持续轮询切歌，深度休眠会冻结网络与定时器 */
    fun isIgnoringBatteryOptimizations(ctx: Context): Boolean {
        val pm = ctx.applicationContext.getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager ?: return true
        return runCatching { pm.isIgnoringBatteryOptimizations(ctx.applicationContext.packageName) }.getOrDefault(true)
    }

    /** 打开系统的「忽略电池优化 / 后台无限制」授权页（优先直接弹本应用的授权确认） */
    fun openBatterySettings(context: Context) {
        val app = context.applicationContext
        val pm = app.getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager
        val ignored = runCatching { pm?.isIgnoringBatteryOptimizations(app.packageName) ?: true }.getOrDefault(true)
        if (!ignored) {
            try {
                val it = android.content.Intent(
                    android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    android.net.Uri.parse("package:${app.packageName}"),
                ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(it)
                return
            } catch (_: Exception) { /* 落到系统列表页 */ }
        }
        try {
            val it = android.content.Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(it)
        } catch (_: Exception) { /* ignore */ }
    }

    /** 当前已装进播放器的队列签名（曲目顺序 + 走转码集合） */
    private var queueSignature: Int? = null

    /**
     * 上次 setQueue 的快速路径缓存：队列引用、转码集合、缓存计数一致时直接返回 false，
     * 不用每次切歌都把几千首重新拼一遍签名（原实现每按一次下一首就 joinToString + 逐首 stat 本地缓存）。
     */
    private var lastQueueRef: List<Track>? = null
    private var lastForceHls: Set<String>? = null
    private var lastCacheRev = -1
    private var lastSig: Int? = null

    /** 上次装进播放器的曲目 id 顺序：接回队列时不用逐个跨进程 getMediaItemAt（4000 次 binder 调用） */
    private var lastQueueIds: List<String>? = null

    var ready by mutableStateOf(false)
        private set

    /** 播放器报错回调：主线程调用，参数为出错时的 mediaItemIndex 与错误码名 */
    var onPlaybackError: ((index: Int, code: String) -> Unit)? = null

    /**
     * 曲目**自然播完**回调：主线程调用，参数为播完那首的 mediaId。
     * 只在播放器自己走到曲尾自动续播（AUTO）或单曲循环重播（REPEAT）时触发；
     * 手动切歌 / 上一首 / 点列表 / 跳转与重排队列都不会触发。
     * 事件来自 [PlaybackService] 里真实 ExoPlayer 的监听（MediaController 收不到单曲循环的
     * onMediaItemTransition），经 [dispatchTrackEnded] 转给这里。
     * 定时关闭「播完当前歌曲」用它判断，不再靠轮询进度跳变猜。
     */
    @Volatile
    var onTrackEnded: ((mediaId: String) -> Unit)? = null

    /** 由 [PlaybackService] 在真实 ExoPlayer 检测到自然播完时调用 */
    fun dispatchTrackEnded(mediaId: String) {
        onTrackEnded?.invoke(mediaId)
    }

    fun connect(context: Context) {
        val app = context.applicationContext
        appContext = app
        if (controller != null || ready) return
        val token = SessionToken(app, ComponentName(app, PlaybackService::class.java))
        val future = MediaController.Builder(app, token).buildAsync()
        future.addListener({
            runCatching { future.get() }
                .onSuccess {
                    val ctl = it
                    controller = ctl
                    ctl.setRepeatMode(Player.REPEAT_MODE_ALL)
                    ctl.addListener(object : Player.Listener {
                        override fun onPlayerError(error: PlaybackException) {
                            onPlaybackError?.invoke(ctl.currentMediaItemIndex, error.errorCodeName)
                        }
                    })
                    ready = true
                }
                .onFailure { Log.w(TAG, "连接播放服务失败: ${it.message}") }
        }, ContextCompat.getMainExecutor(app))
    }

    val positionMs: Long get() = controller?.currentPosition?.coerceAtLeast(0L) ?: 0L
    val durationMs: Long get() = controller?.duration?.takeIf { it > 0L } ?: 0L
    val isPlaying: Boolean get() = controller?.isPlaying == true
    val mediaIndex: Int get() = controller?.currentMediaItemIndex ?: 0

    /**
     * 「用户想不想放」：playWhenReady 不会因为报错/缓冲/解码失败而被清掉，
     * 而 [isPlaying] 会。重建媒体源（转码降级、恢复会话）时用它决定要不要自动开播，
     * 否则暂停着恢复会被顺手放起来。
     */
    val playWhenReady: Boolean get() = controller?.playWhenReady == true

    /**
     * 客户端直连有风险的格式（跳过原声，直接走服务端转码）：
     *  - alac（部分 m4a 的 moov 内嵌 1.7MB udta，Media3 解析时在 Java 堆里累积到 OOM）
     *  - dsd*（.dsf 客户端无解码器）
     * E-AC3 等其余格式先试直连，失败再由 VM 自动降级转码。
     */
    fun needsServerTranscode(t: Track): Boolean {
        val c = t.codec.lowercase()
        return c == "alac" || c.startsWith("dsd")
    }

    /** 转码播放地址：青柠服务端 progressive 直链（/api/v1/transcode/<id>?codec=&bitrate=，虚拟媒体域名） */
    fun transcodeUrl(t: Track): String? = LibraryRepository.transcodePlayUrl(t.id)

    private fun useHls(t: Track, forceHlsIds: Set<String>): Boolean =
        t.streamUri != null && (t.id in forceHlsIds || needsServerTranscode(t))

    /**
     * 把队列装进播放器；返回 true 表示确实重建了（调用方随后要 [playIndex]）。
     * 队列内容、顺序与转码集合都没变时直接返回 false —— 只是切歌不会打断当前播放。
     * [force]：同一集合但服务端分片内容换了（降级到另一档），强制重建媒体源。
     */
    fun setQueue(
        tracks: List<Track>,
        forceHlsIds: Set<String> = emptySet(),
        force: Boolean = false,
    ): Boolean {
        val ctl = controller ?: return false
        val ctx = appContext ?: return false
        if (tracks.isEmpty()) return false

        val cacheRev = AudioCache.revision
        // 队列还是同一份、转码集合与缓存状态都没变、播放器项数也对得上：不用重算签名，直接返回
        if (!force && tracks === lastQueueRef && forceHlsIds == lastForceHls &&
            cacheRev == lastCacheRev && lastSig != null && ctl.mediaItemCount == tracks.size
        ) {
            return false
        }
        // 签名带上「哪些曲目已有本地缓存」：自动缓存下载完成后下一次装队列会切到本地文件
        val sig = tracks.joinToString("|") { t ->
            t.id + (if (!useHls(t, forceHlsIds) && AudioCache.cachedUri(t) != null) "+" else "")
        }.hashCode() * 31 + forceHlsIds.hashCode()
        lastQueueRef = tracks
        lastForceHls = forceHlsIds
        lastCacheRev = cacheRev
        lastSig = sig
        if (!force && ctl.mediaItemCount == tracks.size && queueSignature == sig) return false

        val fallback = "android.resource://${ctx.packageName}/raw/$DEMO_AUDIO"
        ctl.setMediaItems(
            tracks.map { t ->
                val hls = useHls(t, forceHlsIds)
                // 自动缓存命中：直接播本地文件，断网也能放
                val local = if (hls) null else AudioCache.cachedUri(t)
                val uri = when {
                    hls -> transcodeUrl(t) ?: t.streamUri ?: fallback
                    local != null -> local
                    else -> t.streamUri ?: fallback
                }
                mediaItemFor(t, uri)
            }
        )
        ctl.prepare()
        queueSignature = sig
        lastQueueIds = tracks.map { it.id }
        return true
    }

    /**
     * 构造媒体项（队列媒体源与流转影子项共用）：[uri] 为空时只带元数据不挂媒体源。
     * 封面优先本地缓存（系统通知取图不认自签证书，也带不上鉴权头）。
     */
    fun mediaItemFor(t: Track, uri: String? = null): MediaItem =
        MediaItem.Builder()
            .apply { if (uri != null) setUri(uri) }
            .setMediaId(t.id)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(t.title)
                    .setArtist(t.artist)
                    .setSubtitle(t.artist)
                    .setAlbumArtist(t.artist)
                    .setAlbumTitle(t.album)
                    .setArtworkUri(OnlineAssets.mediaArtworkUri(t)?.let { android.net.Uri.parse(it) })
                    .build()
            )
            .build()

    /**
     * 断开连接：停播并清空播放器队列（token 已失效，旧队列的媒体源再放只会报 401；
     * 清掉后重连时按「首次使用」重新洗牌开播，不会接回一个报错状态的旧队列）。
     */
    fun stopAndClear() {
        controller?.let {
            it.stop()
            it.clearMediaItems()
        }
        queueSignature = null
        lastQueueRef = null
        lastForceHls = null
        lastCacheRev = -1
        lastSig = null
        lastQueueIds = null
    }

    /**
     * 退出应用前调用（定时关闭到点）：停播、释放控制器并停掉播放服务（媒体通知一起消失）。
     * 释放后 [ready] 复位为 false —— 同一进程里再次打开 App 时 [connect] 会重新连上服务。
     */
    fun shutdown() {
        val ctl = controller
        controller = null
        ctl?.let {
            runCatching { it.stop() }
            runCatching { it.release() }
        }
        ready = false
        queueSignature = null
        lastQueueRef = null
        lastForceHls = null
        lastCacheRev = -1
        lastSig = null
        lastQueueIds = null
        appContext?.let { ctx -> runCatching { ctx.stopService(android.content.Intent(ctx, PlaybackService::class.java)) } }
    }

    /** 跳到队列第 [index] 首；[positionMs] 给降级重建/恢复会话回到断点用；[autoPlay]=false 时只定位不播 */
    fun playIndex(index: Int, positionMs: Long = 0L, autoPlay: Boolean = true) {
        controller?.let {
            if (it.mediaItemCount == 0) return
            val safe = index.coerceIn(0, it.mediaItemCount - 1)
            it.seekTo(safe, positionMs.coerceAtLeast(0L))
            if (autoPlay) it.play()
        }
    }

    /**
     * 播放器里当前已装好的队列（mediaId 顺序，即曲目 id）。
     * Activity 被系统回收重建时，服务里的播放器还活着 —— VM 用这个把界面接回同一条队列，
     * 而不是重新洗牌再 playIndex(0)（那看起来就是「切回前台自己换了首歌」）。
     */
    val mediaIds: List<String>
        get() {
            val c = controller ?: return emptyList()
            val cached = lastQueueIds
            // 播放器里的项数仍与缓存一致：直接复用上次装的 id 顺序，省掉几千次跨进程调用
            if (cached != null && c.mediaItemCount == cached.size) return cached
            return (0 until c.mediaItemCount).map { c.getMediaItemAt(it).mediaId }
        }

    fun toggle() {
        controller?.let { if (it.isPlaying) it.pause() else it.play() }
    }

    /**
     * 应用播放模式：
     *  - 单曲循环 → REPEAT_MODE_ONE
     *  - 列表循环 / 随机播放 → REPEAT_MODE_ALL（首尾相接，不播完就停）
     *  - 随机播放另开 shuffleModeEnabled，ExoPlayer 按自己的乱序走 next/previous 与自动续播
     * 只改播放器顺序开关，不重排队列，当前这首不会被打断。
     */
    fun applyPlayMode(mode: PlayMode) {
        controller?.let {
            it.repeatMode = if (mode == PlayMode.RepeatOne) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_ALL
            it.shuffleModeEnabled = mode == PlayMode.Shuffle
        }
    }

    /** 播放器视角的下一首/上一首下标（随机模式下按 shuffle 顺序算）；无效时 -1 */
    val nextIndex: Int get() = controller?.nextMediaItemIndex ?: -1
    val previousIndex: Int get() = controller?.previousMediaItemIndex ?: -1

    fun seekTo(ms: Long) { controller?.seekTo(ms.coerceAtLeast(0L)) }
}
