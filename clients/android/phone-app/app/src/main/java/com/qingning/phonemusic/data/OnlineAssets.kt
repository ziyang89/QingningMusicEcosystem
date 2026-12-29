package com.qingning.phonemusic.data

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.compose.runtime.mutableStateMapOf
import com.qingning.phonemusic.data.model.Track
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.Request
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * 歌词 / 封面本机缓存（数据统一来自服务端）。
 *
 *  - 歌词：由服务端 `/api/v1/lyrics/{id}` 提供（本地 .lrc → 服务端缓存 → 服务端在线补全），
 *    客户端不再直连 QQ 音乐 / 网易云；取到的 LRC 存到 `filesDir/lyric_cache/<guid>.lrc`，离线也能显示。
 *  - 封面：曲目自带服务端 `coverUri` 时直接加载；缺失时请求服务端 `POST /api/v1/tracks/{id}/enrich`
 *    让服务端在线匹配并缓存，再把封面图下载到 `filesDir/cover_cache/<guid>.jpg`（系统媒体通知只能读本地文件）。
 *  - 在线补全是否开启、匹配哪些来源完全由服务端决定（服务端关闭时这里什么也不会请求）。
 */
object OnlineAssets {

    private const val TAG = "FnOnline"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val main = Handler(Looper.getMainLooper())

    private var appContext: Context? = null

    /** 本机已落盘 / 已解析的封面地址：曲目 id → file:// 或服务端媒体地址（SnapshotStateMap，写入后界面自动重算） */
    private val covers = mutableStateMapOf<String, String>()

    /** 已落盘封面的内存索引：文件名（不含 .jpg）→ file:// 地址，避免列表滚动时反复 stat 磁盘 */
    private val coverFiles = ConcurrentHashMap<String, String>()

    private val coverRequested = ConcurrentHashMap.newKeySet<String>()
    /** 本次会话确认过「服务端也没有封面」的曲目，避免反复请求 */
    private val coverMissed = ConcurrentHashMap.newKeySet<String>()

    /** 封面补全并发上限：列表滚动时一次可能冒出十几个缺封面曲目，限流别把服务端和网络打满 */
    private val coverGate = java.util.concurrent.Semaphore(3)

    fun init(context: Context) {
        appContext = context.applicationContext
        scanCoverFiles()
    }

    private fun scanCoverFiles() {
        val ctx = appContext ?: return
        val d = File(ctx.filesDir, "cover_cache")
        d.listFiles { f -> f.isFile && f.name.endsWith(".jpg") }?.forEach { f ->
            coverFiles[f.name.removeSuffix(".jpg")] = Uri.fromFile(f).toString()
        }
    }

    // ---------------- 缓存统计 / 清理（设置页） ----------------

    private val CACHE_DIRS = listOf("lyric_cache", "cover_cache")

    /** (文件数, 占用字节)：歌词 + 封面两份本机缓存合计 */
    fun cacheStats(): Pair<Int, Long> {
        var count = 0
        var bytes = 0L
        for (name in CACHE_DIRS) {
            val d = appContext?.let { File(it.filesDir, name) } ?: continue
            d.listFiles { f -> f.isFile && !f.name.endsWith(".part") }?.forEach {
                count++
                bytes += it.length()
            }
        }
        return count to bytes
    }

    /** 删掉本机歌词 / 封面缓存文件，返回释放的字节数（IO 线程调用） */
    fun clearFiles(): Long {
        var freed = 0L
        for (name in CACHE_DIRS) {
            val d = appContext?.let { File(it.filesDir, name) } ?: continue
            d.listFiles()?.forEach { f ->
                freed += f.length().coerceAtLeast(0L)
                runCatching { f.delete() }
            }
        }
        coverFiles.clear()
        return freed
    }

    /** 清内存索引：已落盘封面地址与「本会话没找到」的记录一起作废，之后按需重拉 */
    fun forgetIndex() {
        covers.clear()
        coverFiles.clear()
        coverMissed.clear()
    }

    // ---------------- 歌词 ----------------

    private fun lyricFile(id: String): File? {
        val ctx = appContext ?: return null
        val d = File(ctx.filesDir, "lyric_cache")
        if (!d.exists()) d.mkdirs()
        return File(d, "${safeName(id)}.lrc")
    }

    /** 本机缓存里的 LRC（服务端提供的歌词存这里）；没有返回 null */
    fun cachedLyric(id: String): String? {
        if (id.isBlank()) return null
        val f = lyricFile(id) ?: return null
        if (!f.exists() || f.length() == 0L) return null
        return runCatching { f.readText() }.getOrNull()?.takeIf { it.isNotBlank() }
    }

    fun saveLyric(id: String, content: String) {
        if (id.isBlank() || content.isBlank()) return
        val f = lyricFile(id) ?: return
        runCatching {
            val part = File(f.parentFile, f.name + ".part")
            part.writeText(content)
            if (f.exists()) f.delete()
            if (!part.renameTo(f)) part.delete()
        }
    }

    // ---------------- 封面 ----------------

    private fun coverFile(id: String): File? {
        val ctx = appContext ?: return null
        val d = File(ctx.filesDir, "cover_cache")
        if (!d.exists()) d.mkdirs()
        return File(d, "${safeName(id)}.jpg")
    }

    /**
     * 界面取封面地址的统一入口（Compose 里调用）：
     * 服务端有封面用服务端的；没有就看本机缓存，没缓存则请服务端补全一次并先返回 null（占位渐变）。
     * 读的是 SnapshotStateMap，后台补全完成写入后调用方会自动重组。
     */
    fun coverUrl(track: Track): String? {
        if (!track.coverUri.isNullOrBlank()) return track.coverUri
        return localCover(track)
    }

    /** 本机已落盘封面的地址（先查内存索引）；没有返回 null，不碰磁盘 */
    private fun cachedCoverUri(id: String): String? =
        covers[id] ?: coverFiles[safeName(id)]

    /** 按曲目 id 取已落盘封面的 file:// 地址（系统媒体通知 / 媒体卡片用）；没有返回 null */
    fun localArtworkUri(id: String): String? {
        if (id.isBlank()) return null
        return cachedCoverUri(id)?.takeIf { it.startsWith("file://") }
    }

    /**
     * 给系统媒体通知 / 媒体卡片用的封面地址：优先本机已落盘的封面（file:// 谁都能读），
     * 远程地址只作兜底（系统取图不带鉴权头，也不信任自签证书）。
     */
    fun mediaArtworkUri(track: Track): String? = localArtworkUri(track.id)

    /** 某首歌的封面落盘后回调（主线程，参数为曲目 id）：系统媒体卡片需要重取封面 */
    @Volatile
    var onCoverReady: ((trackId: String) -> Unit)? = null

    private fun localCover(track: Track): String? {
        if (track.id.isBlank()) return null
        cachedCoverUri(track.id)?.let { return it }
        ensureCover(track)
        return null
    }

    /** 界面路径：缺封面时请服务端补全并落盘（曲目自带服务端封面地址的由 [ensureLocalCover] 负责下载） */
    fun ensureCover(track: Track) {
        if (!track.coverUri.isNullOrBlank() || track.id.isBlank()) return
        ensureLocalCover(track)
    }

    /**
     * 确保某首歌的封面落盘到 cover_cache（系统媒体通知 / 媒体卡片只认本地文件）：
     *  - 已有本地文件：直接返回 file:// 地址；
     *  - 曲目自带服务端封面地址（coverUri）：后台下载并落盘；
     *  - 没有封面地址：先请服务端在线补全（enrich）再下载；
     *  - 落盘成功后主线程回调 [onCoverReady]，界面与系统媒体卡片据此刷新。
     * 返回当前已有的 file:// 地址；还没落盘时返回 null（下载完成后回调通知）。
     */
    fun ensureLocalCover(track: Track): String? {
        if (track.id.isBlank()) return null
        localArtworkUri(track.id)?.let { return it }
        if (track.id in coverMissed) return null
        if (!coverRequested.add(track.id)) return null
        scope.launch {
            try {
                coverGate.acquire()
                try {
                    val url = track.coverUri?.takeIf { it.isNotBlank() } ?: run {
                        // 封面由服务端在线匹配（服务端关闭在线补全时直接返回空状态）
                        val r = LibraryRepository.enrichTrack(track.id)
                        if (r == null) {
                            Log.w(TAG, "cover enrich failed: ${track.title}")
                            return@launch // 网络 / 服务异常：不记 miss，下次还能重试
                        }
                        r.coverUri?.takeIf { it.isNotBlank() } ?: run {
                            coverMissed.add(track.id)
                            Log.i(TAG, "cover server miss: ${track.title} / ${track.artist}")
                            return@launch
                        }
                    }
                    val bytes = downloadServerBytes(url)
                    val f = coverFile(track.id)
                    if (bytes != null && bytes.size > 512 && f != null) {
                        val part = File(f.parentFile, f.name + ".part")
                        part.writeBytes(bytes)
                        if (f.exists()) f.delete()
                        if (part.renameTo(f)) {
                            val fileUri = Uri.fromFile(f).toString()
                            main.post {
                                covers[track.id] = fileUri
                                coverFiles[safeName(track.id)] = fileUri
                                onCoverReady?.invoke(track.id)
                            }
                            Log.i(TAG, "cover local ok: ${track.title} (${bytes.size}B)")
                            return@launch
                        }
                        part.delete()
                    }
                    // 落盘失败也给界面一个可加载的服务端地址（Coil 走 Net 鉴权客户端），下次播放再试落盘
                    main.post { covers[track.id] = url }
                    Log.i(TAG, "cover server uri: ${track.title}")
                } finally {
                    coverGate.release()
                }
            } catch (e: Exception) {
                Log.w(TAG, "cover enrich failed: ${track.title}: ${e.message}")
            } finally {
                coverRequested.remove(track.id)
            }
        }
        return null
    }

    /** 下载服务端封面（虚拟媒体地址 → Net 拦截器改写端点并附带 Bearer） */
    private fun downloadServerBytes(url: String): ByteArray? {
        val req = Request.Builder().url(url).get().build()
        return runCatching {
            Net.insecureClient.newCall(req).execute().use { res ->
                if (!res.isSuccessful) null else res.body?.bytes()
            }
        }.getOrNull()
    }

    private fun safeName(id: String): String = id.map { c ->
        if (c.isLetterOrDigit() || c == '_' || c == '-') c else '_'
    }.joinToString("")
}
