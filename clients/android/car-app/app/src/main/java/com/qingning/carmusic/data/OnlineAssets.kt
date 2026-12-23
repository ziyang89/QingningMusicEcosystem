package com.qingning.carmusic.data

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.compose.runtime.mutableStateMapOf
import com.qingning.carmusic.data.model.Track
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * 在线补全：飞牛服务器上没有歌词 / 封面时，从公开音乐接口补拉，并缓存在本机。
 *
 *  - 歌词：QQ 音乐搜索 + 歌词接口为主，网易云音乐为备；命中的 LRC 存到
 *    `filesDir/lyric_cache/<guid>.lrc`，以后直接读本地，离线和重复播放都不再请求网络。
 *  - 封面：NAS 没有 coverId 的曲目（如本地整理的 HIFI 合集）用网易云公开搜索拿专辑图，
 *    下载到 `filesDir/cover_cache/<guid>.jpg`，界面通过 `file://` 本地地址加载。
 *  - 公开接口用独立 OkHttpClient，不经过 [Net.insecureClient]，避免把 NAS 的 music-token
 *    Cookie 带出去。
 */
object OnlineAssets {

    private const val TAG = "FnOnline"
    private const val UA =
        "Mozilla/5.0 (Linux; Android 12; Pixel 6) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val main = Handler(Looper.getMainLooper())

    private val http: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }

    private var appContext: Context? = null

    /** 本机已落盘的补全封面：曲目 id → file:// 地址（SnapshotStateMap，写入后界面自动重算） */
    private val covers = mutableStateMapOf<String, String>()

    /**
     * 已落盘封面的内存索引：文件名（不含 .jpg）→ file:// 地址。
     * 之前 coverUrl / mediaArtworkUri 每次取封面都要 File.exists()+length() 查磁盘，
     * 列表滚动、装 4000 首队列时反复 stat；启动时扫一次目录，之后命中直接给地址、未命中不碰磁盘。
     */
    private val coverFiles = ConcurrentHashMap<String, String>()

    private val coverRequested = ConcurrentHashMap.newKeySet<String>()
    /** 本次会话确认过「公开接口也没有」的曲目，避免反复请求 */
    private val coverMissed = ConcurrentHashMap.newKeySet<String>()
    private val lyricMissed = ConcurrentHashMap.newKeySet<String>()
    private val lyricRequested = ConcurrentHashMap.newKeySet<String>()

    /** 封面补全并发上限：列表滚动时一次可能冒出十几个缺封面曲目，限流别把网络和 CPU 打满 */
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
        lyricMissed.clear()
    }

    // ---------------- 歌词 ----------------

    private fun lyricFile(id: String): File? {
        val ctx = appContext ?: return null
        val d = File(ctx.filesDir, "lyric_cache")
        if (!d.exists()) d.mkdirs()
        return File(d, "${safeName(id)}.lrc")
    }

    /** 本机缓存里的 LRC（NAS 来的或在线补全来的都存这里）；没有返回 null */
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

    /**
     * NAS 没有歌词时调用：本地缓存 → QQ 音乐 → 网易云音乐，取到就落盘。
     * 返回 LRC 文本；全网都找不到返回 null（本会话记住不再重复请求）。
     */
    suspend fun fetchLyric(track: Track): String? = withContext(Dispatchers.IO) {
        if (track.id.isBlank() || track.id in lyricMissed) return@withContext null
        cachedLyric(track.id)?.let { return@withContext it }
        if (!lyricRequested.add(track.id)) return@withContext null
        try {
            val raw = runCatching { qqLyric(track) }.getOrNull()?.takeIf { Lrc.parse(it, track.title).isNotEmpty() }
                ?: runCatching { neteaseLyric(track) }.getOrNull()?.takeIf { Lrc.parse(it, track.title).isNotEmpty() }
            if (raw != null) {
                saveLyric(track.id, raw)
                Log.i(TAG, "lyric online ok: ${track.title} / ${track.artist} (${raw.length} chars)")
            } else {
                lyricMissed.add(track.id)
                Log.i(TAG, "lyric online miss: ${track.title} / ${track.artist}")
            }
            raw
        } finally {
            lyricRequested.remove(track.id)
        }
    }

    private fun qqLyric(track: Track): String? {
        for ((_, mid) in qqCandidates(track)) {
            val json = getJson(
                "https://c.y.qq.com/lyric/fcgi-bin/fcg_query_lyric_new.fcg?songmid=$mid&format=json&nobase64=1",
                "https://y.qq.com/",
            ) ?: continue
            val lyric = decodeEntities(json.optString("lyric")).trim()
            if (lyric.isNotBlank() && Lrc.parse(lyric, track.title).isNotEmpty()) return lyric
        }
        return null
    }

    private fun neteaseLyric(track: Track): String? {
        for ((_, o) in neteaseCandidates(track)) {
            val id = o.optLong("id", 0L)
            if (id == 0L) continue
            val json = getJson(
                "https://music.163.com/api/song/lyric?id=$id&lv=1&kv=1&tv=-1",
                "https://music.163.com/",
            ) ?: continue
            val lyric = json.optJSONObject("lrc")?.optString("lyric").orEmpty().trim()
            if (lyric.isNotBlank() && Lrc.parse(lyric, track.title).isNotEmpty()) return lyric
        }
        return null
    }

    /** QQ 搜索（smartbox）：返回 (匹配分, songmid)，按分从高到低最多 3 个 */
    private fun qqCandidates(track: Track): List<Pair<Int, String>> {
        val (title, artist) = splitTitleArtist(track)
        val best = LinkedHashMap<String, Int>()
        for (q in queries(title, artist)) {
            val json = getJson(
                "https://c.y.qq.com/splcloud/fcgi-bin/smartbox_new.fcg?key=${enc(q)}&format=json",
                "https://y.qq.com/",
            )
            val arr = json?.optJSONObject("data")?.optJSONObject("song")?.optJSONArray("itemlist")
            if (arr == null) continue
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val mid = o.optString("mid")
                if (mid.isBlank()) continue
                val sc = score(o.optString("name"), o.optString("singer"), title, artist)
                if (sc >= 60 && sc > (best[mid] ?: 0)) best[mid] = sc
            }
            if (best.isNotEmpty()) break
        }
        return best.entries.sortedByDescending { it.value }.take(3).map { it.value to it.key }
    }

    /** 网易云公开搜索：返回 (匹配分, 歌曲 JSON)，按分从高到低最多 3 个 */
    private fun neteaseCandidates(track: Track): List<Pair<Int, JSONObject>> {
        val (title, artist) = splitTitleArtist(track)
        val best = LinkedHashMap<Long, Pair<Int, JSONObject>>()
        for (q in queries(title, artist)) {
            val json = getJson(
                "https://music.163.com/api/cloudsearch/pc?s=${enc(q)}&type=1&limit=8&offset=0",
                "https://music.163.com/",
            )
            val arr = json?.optJSONObject("result")?.optJSONArray("songs")
            if (arr == null) continue
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optLong("id", 0L)
                if (id == 0L) continue
                val ar = o.optJSONArray("ar")
                val singers = buildList {
                    if (ar != null) for (k in 0 until ar.length()) {
                        ar.optJSONObject(k)?.optString("name")?.takeIf { it.isNotBlank() }?.let { add(it) }
                    }
                }.joinToString(" / ")
                val sc = score(o.optString("name"), singers, title, artist)
                if (sc >= 60) {
                    val prev = best[id]
                    if (prev == null || sc > prev.first) best[id] = sc to o
                }
            }
            if (best.isNotEmpty()) break
        }
        return best.values.sortedByDescending { it.first }.take(3)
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
     * NAS 有封面用 NAS 的；NAS 没有就看本机缓存，没缓存则发一次后台补全并先返回 null（占位渐变）。
     * 读的是 SnapshotStateMap，后台补全完成写入后调用方会自动重组。
     */
    fun coverUrl(track: Track): String? {
        if (!track.coverUri.isNullOrBlank()) return track.coverUri
        return localCover(track)
    }

    /** 非 Compose 场景（如 MediaSession 封面）取封面，不触发请求 */
    fun peekCover(track: Track): String? = track.coverUri?.takeIf { it.isNotBlank() } ?: covers[track.id]

    /** 本机已落盘封面的地址（先查内存索引）；没有返回 null，不碰磁盘 */
    private fun cachedCoverUri(id: String): String? =
        covers[id] ?: coverFiles[safeName(id)]

    /**
     * 给系统媒体通知 / 车机仪表用的封面地址：优先本机已落盘的封面（file:// 谁都能读），
     * NAS 远程地址只作兜底（系统取图不带鉴权 Cookie，也不信任自签证书）。
     */
    fun mediaArtworkUri(track: Track): String? {
        if (track.id.isNotBlank()) {
            cachedCoverUri(track.id)?.let { if (it.startsWith("file://")) return it }
        }
        return peekCover(track)?.let { if (it.startsWith("file://")) it else null }
    }

    private fun localCover(track: Track): String? {
        if (track.id.isBlank()) return null
        cachedCoverUri(track.id)?.let { return it }
        ensureCover(track)
        return null
    }

    /** 后台从网易云公开接口补封面并落盘（同一首只发一次；失败本次会话不再重试） */
    fun ensureCover(track: Track) {
        if (!track.coverUri.isNullOrBlank() || track.id.isBlank()) return
        if (track.id in coverMissed || !coverRequested.add(track.id)) return
        scope.launch {
            try {
                coverGate.acquire()
                try {
                val pic = findCoverUrl(track)
                if (pic != null) {
                    val bytes = downloadBytes(pic)
                    val f = coverFile(track.id)
                    if (bytes != null && bytes.size > 512 && f != null) {
                        val part = File(f.parentFile, f.name + ".part")
                        part.writeBytes(bytes)
                        if (f.exists()) f.delete()
                        if (part.renameTo(f)) {
                            val uri = Uri.fromFile(f).toString()
                            main.post {
                                covers[track.id] = uri
                                coverFiles[safeName(track.id)] = uri
                            }
                            Log.i(TAG, "cover online ok: ${track.title} (${bytes.size}B)")
                            return@launch
                        }
                        part.delete()
                    }
                }
                coverMissed.add(track.id)
                Log.i(TAG, "cover online miss: ${track.title} / ${track.artist}")
                } finally {
                    coverGate.release()
                }
            } catch (e: Exception) {
                Log.w(TAG, "cover online failed: ${track.title}: ${e.message}")
            } finally {
                coverRequested.remove(track.id)
            }
        }
    }

    private fun findCoverUrl(track: Track): String? {
        for ((_, o) in neteaseCandidates(track)) {
            val pic = o.optJSONObject("al")?.optString("picUrl").orEmpty().trim()
            if (pic.isNotBlank()) {
                // 原图近 1MB；网易云图片服务支持 param 缩略，400×400 只要 ~25KB，列表/播放页足够清晰
                val base = pic.replaceFirst("http://", "https://")
                return if (base.contains("?")) base else "$base?param=400y400"
            }
        }
        return null
    }

    // ---------------- 匹配与网络 ----------------

    /** 拆出用于搜索的（歌名, 歌手）；NAS 里歌手为空时把「黑街 - 汤宝如」这种标题拆开 */
    private fun splitTitleArtist(track: Track): Pair<String, String> {
        var title = track.title.trim()
        var artist = track.artist.trim()
        if (artist == "未知歌手" || artist == "未知艺术家") artist = ""
        if (artist.isBlank()) {
            val sep = listOf(" - ", " – ", " — ").map { title.lastIndexOf(it) }.maxOrNull() ?: -1
            if (sep > 0) {
                artist = title.substring(sep + 3).trim()
                title = title.substring(0, sep).trim()
            }
        }
        // 去掉括号里的版本说明（Live / Remastered / feat. ...）再搜，命中率更高
        val clean = title.replace(Regex("""[\(（\[【].*?[\)）\]】]"""), " ")
            .replace(Regex("""\s+"""), " ").trim().ifBlank { title }
        return clean to artist
    }

    private fun queries(title: String, artist: String): List<String> =
        if (artist.isBlank()) listOf(title) else listOf("$title $artist", title)

    private fun norm(s: String): String = s.lowercase().filter { it.isLetterOrDigit() }

    private fun baseTitle(s: String): String =
        norm(s.replace(Regex("""[\(（\[【].*?[\)）\]】]"""), " "))

    /** 标题相似分 + 歌手命中加分；< 60 视为不相关 */
    private fun score(name: String, singer: String, wantTitle: String, wantArtist: String): Int {
        val nt = norm(name)
        val wt = norm(wantTitle)
        if (nt.isBlank() || wt.isBlank()) return 0
        val bt = baseTitle(name)
        val bw = baseTitle(wantTitle)
        var s = when {
            nt == wt -> 100
            bt.isNotEmpty() && bt == bw -> 88
            nt.contains(wt) || wt.contains(nt) -> 60
            bt.isNotEmpty() && bw.isNotEmpty() && (bt.contains(bw) || bw.contains(bt)) -> 52
            else -> 0
        }
        if (s == 0) return 0
        val na = norm(singer)
        val wa = norm(wantArtist)
        if (na.isNotBlank() && wa.isNotBlank()) {
            val parts = wantArtist.split("/", "&", ",", "、", "，")
                .map { norm(it) }.filter { it.isNotBlank() }
            if (parts.any { na.contains(it) || it.contains(na) } || na.contains(wa) || wa.contains(na)) s += 25
        }
        return s
    }

    private fun getJson(url: String, referer: String): JSONObject? {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", UA)
            .header("Referer", referer)
            .get()
            .build()
        return runCatching {
            http.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return@use null
                val text = res.body?.string().orEmpty()
                if (text.isBlank() || text[0] != '{') return@use null
                JSONObject(text)
            }
        }.getOrNull()
    }

    private fun downloadBytes(url: String): ByteArray? {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", UA)
            .header("Referer", "https://music.163.com/")
            .get()
            .build()
        return runCatching {
            http.newCall(req).execute().use { res ->
                if (!res.isSuccessful) null else res.body?.bytes()
            }
        }.getOrNull()
    }

    private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    /** QQ 歌词里带 &apos; &#39; 这类 HTML 实体，还原成正常字符 */
    private fun decodeEntities(s: String): String {
        var out = s
        out = Regex("""&#x([0-9a-fA-F]+);""").replace(out) {
            val cp = it.groupValues[1].toIntOrNull(16)
            if (cp != null && cp in 0..0x10FFFF) String(Character.toChars(cp)) else it.value
        }
        out = Regex("""&#(\d+);""").replace(out) {
            val cp = it.groupValues[1].toIntOrNull()
            if (cp != null && cp in 0..0x10FFFF) String(Character.toChars(cp)) else it.value
        }
        return out
            .replace("&apos;", "'")
            .replace("&quot;", "\"")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&nbsp;", " ")
            .replace("&amp;", "&")
    }

    private fun safeName(id: String): String = id.map { c ->
        if (c.isLetterOrDigit() || c == '_' || c == '-') c else '_'
    }.joinToString("")
}
