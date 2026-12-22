package com.qingning.phonemusic.data

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.qingning.phonemusic.data.model.Track
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.Request
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * 自动缓存（设置页「自动缓存」开关的真实实现）。
 *
 *  - 曲目开始播放时（VM.notePlay）：命中本地文件就刷新 LRU 时间；没命中且开关打开就在
 *    后台把 /track/stream 原文件下载到 filesDir/audio_cache，下次播放直接读本地文件。
 *  - 只缓存能直连的曲目：ALAC / DSD 走服务端转码（没有单文件可存），跳过。
 *  - 最多保留最近 [MAX_TRACKS] 首，超出按最久未播淘汰；开关状态落盘，重启保持。
 */
object AudioCache {

    const val MAX_TRACKS = 10
    private const val PREF = "fncar_audio_cache"
    private const val KEY_ENABLED = "auto_cache"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val main = Handler(Looper.getMainLooper())
    private val inFlight = ConcurrentHashMap.newKeySet<String>()

    /**
     * 已落盘缓存的索引：曲目 id → 文件。ConcurrentHashMap，主线程装队列与 IO 线程清缓存并发安全（init / onPlayed 下载完成回主线程 / clearAll）。
     * 之前 cachedUri() 每次都去 stat 磁盘，装 4000 首队列时要 stat 4000 次；有了内存索引，
     * 未缓存的曲目直接返回 null，只有命中那几首才碰文件。
     */
    private val cachedFiles = ConcurrentHashMap<String, File>()

    private var prefs: SharedPreferences? = null
    private var appContext: Context? = null

    /** 开关状态（Compose 状态，设置页直接读） */
    var enabled by mutableStateOf(true)
        private set

    /** 缓存目录变更计数：界面 remember 它来刷新「已缓存 N 首 / 已用 xx」 */
    var revision by mutableStateOf(0)
        private set

    fun init(context: Context) {
        if (prefs != null) return
        val app = context.applicationContext
        appContext = app
        prefs = app.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        enabled = prefs?.getBoolean(KEY_ENABLED, true) ?: true
        indexExisting()
    }

    /** 启动时扫一遍缓存目录，把已有文件记进内存索引（最多 MAX_TRACKS 个文件，开销可忽略） */
    private fun indexExisting() {
        val d = File(appContext?.filesDir, "audio_cache")
        d.listFiles { f -> f.isFile && !f.name.endsWith(".part") }?.forEach { f ->
            val id = f.name.substringBeforeLast('.')
            if (id.isNotBlank()) cachedFiles[id] = f
        }
    }

    fun setEnabled(context: Context, on: Boolean) {
        if (prefs == null) init(context)
        enabled = on
        prefs?.edit()?.putBoolean(KEY_ENABLED, on)?.apply()
    }

    private fun dir(): File? {
        val ctx = appContext ?: return null
        val d = File(ctx.filesDir, "audio_cache")
        if (!d.exists()) d.mkdirs()
        return d
    }

    private fun isCacheable(track: Track): Boolean {
        if (track.streamUri.isNullOrBlank()) return false
        val c = track.codec.lowercase()
        return c != "alac" && !c.startsWith("dsd")
    }

    private fun extOf(track: Track): String = when {
        track.codec.contains("flac") -> "flac"
        track.codec.contains("mp3") -> "mp3"
        track.codec.startsWith("pcm") || track.codec == "wav" -> "wav"
        else -> "audio"
    }

    private fun fileOf(track: Track): File? =
        if (track.id.isBlank()) null else dir()?.let { File(it, "${track.id}.${extOf(track)}") }

    /** 已有缓存时返回本地播放地址（file://...），没有返回 null（未命中不碰磁盘） */
    fun cachedUri(track: Track): String? {
        if (track.id.isBlank()) return null
        val f = cachedFiles[track.id] ?: return null
        return if (f.exists() && f.length() > 0) {
            Uri.fromFile(f).toString()
        } else {
            cachedFiles.remove(track.id)
            null
        }
    }

    /** 曲目开始播放时调用：命中缓存刷新 LRU；未命中且开关开启则后台下载 */
    fun onPlayed(track: Track) {
        if (track.id.isBlank()) return
        val hit = cachedFiles[track.id]
        if (hit != null && hit.exists() && hit.length() > 0) {
            hit.setLastModified(System.currentTimeMillis())
            return
        }
        if (hit != null) cachedFiles.remove(track.id)
        val f = fileOf(track) ?: return
        if (!enabled || !isCacheable(track)) return
        val url = track.streamUri ?: return
        if (!inFlight.add(track.id)) return
        scope.launch {
            try {
                val req = Request.Builder().url(url).get().build()
                var ok = false
                Net.insecureClient.newCall(req).execute().use { res ->
                    if (!res.isSuccessful) return@use
                    val body = res.body ?: return@use
                    val part = File(f.parentFile, "${f.name}.part")
                    body.byteStream().use { input ->
                        part.outputStream().use { out -> input.copyTo(out, 64 * 1024) }
                    }
                    if (part.length() > 0) {
                        if (f.exists()) f.delete()
                        if (part.renameTo(f)) {
                            f.setLastModified(System.currentTimeMillis())
                            ok = true
                        } else {
                            part.delete()
                        }
                    } else {
                        part.delete()
                    }
                }
                if (ok) {
                    main.post {
                        cachedFiles[track.id] = f
                        prune()
                        revision++
                    }
                }
            } catch (_: Exception) {
                // 缓存失败不影响在线播放
            } finally {
                inFlight.remove(track.id)
            }
        }
    }

    /** 只留最近 MAX_TRACKS 首，其余按最久未播删掉 */
    private fun prune() {
        val d = dir() ?: return
        val files = d.listFiles { f -> f.isFile && !f.name.endsWith(".part") }?.toMutableList() ?: return
        if (files.size <= MAX_TRACKS) return
        files.sortBy { it.lastModified() }
        files.take(files.size - MAX_TRACKS).forEach { runCatching { it.delete() } }
        cachedFiles.entries.retainAll { it.value.exists() }
    }

    /** (已缓存首数, 占用字节) */
    fun stats(): Pair<Int, Long> {
        val files = dir()?.listFiles { f -> f.isFile && !f.name.endsWith(".part") } ?: return 0 to 0L
        return files.size to files.sumOf { it.length() }
    }

    /**
     * 清空音频缓存（设置页「清除缓存」），返回释放的字节数。
     * 正在下载的 .part 一起删掉：下载线程写失败会走 catch，不会留下坏文件。
     */
    fun clearAll(): Long {
        val d = dir() ?: return 0L
        var freed = 0L
        d.listFiles()?.forEach { f ->
            freed += f.length().coerceAtLeast(0L)
            runCatching { f.delete() }
        }
        cachedFiles.clear()
        revision++
        return freed
    }
}
