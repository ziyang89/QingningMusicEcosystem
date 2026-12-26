package com.qingning.tvmusic.update

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * 应用内更新（走 GitHub Release 合集，不走 GitHub API）：
 *
 *  1. 检查：GET versions.json → 取本通道的 versionCode，与本机比
 *  2. 下载：GET <asset> → filesDir/update/<asset>（带进度）
 *  3. 安装：FileProvider 暴露 apk → ACTION_VIEW 拉起系统安装器；Android 8+ 先引导「允许安装未知来源应用」
 *
 * 选源逻辑（[BASES]：① GitHub 直连 ② gh-proxy 境内镜像）：
 *  - 首次、或记住的源失败时：两个源**并发竞速**，谁先返回合法的 versions.json 就用谁并记住，
 *    另一个立即取消。只等最快的那个源，不会先干等直连超时再换镜像。
 *  - 之后检查 / 下载都直接用记住的源（只发 1 次请求）；记住的源出错时自动重新竞速选源。
 *  - APK 由系统安装器校验签名，镜像只能转发原包，改过的包装不上。
 * 直链始终指向 latest，无需鉴权、不计 API 配额。
 */
object AppUpdater {
    private val BASES: List<String> = listOf(
        "https://github.com/ziyang89/QingningMusicEcosystem/releases/latest/download/",
        "https://gh-proxy.com/https://github.com/ziyang89/QingningMusicEcosystem/releases/latest/download/",
    )
    private const val VERSIONS_FILE = "versions.json"
    private const val PREFS = "qn_update"
    private const val KEY_SRC = "src_base"
    private const val TAG = "AppUpdater"

    /** versions.json 里本包对应的键：手机 phone / 平板 hd / TV tv / TV 兼容版 tvLegacy / 车机 car */
    private const val CHANNEL = "tvLegacy"

    /** 问服务端 `/api/v1/client/version` 用的规范平台与渠道（与服务端 clients.json、下载卡片一致） */
    private val SERVER_PLATFORM = when (CHANNEL) {
        "hd" -> "pad"
        "tvLegacy" -> "tv"
        else -> CHANNEL
    }
    private val SERVER_CHANNEL = if (CHANNEL == "tvLegacy") "legacy" else "release"

    enum class Phase { IDLE, CHECKING, UP_TO_DATE, AVAILABLE, DOWNLOADING, READY, ERROR }

    data class State(
        val phase: Phase = Phase.IDLE,
        val latestVersion: String = "",
        val asset: String = "",
        val progress: Int = -1,
        val message: String = "",
        val apkPath: String = "",
        /** 服务端 / versions.json 给出的下载地址（为空时用镜像源 + asset 拼接） */
        val url: String = "",
        /** 安装包 SHA-256（为空时跳过校验，最终仍由系统安装器验签） */
        val sha256: String = "",
    )

    var state by mutableStateOf(State())
        private set

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val client = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .build()

    /** 问服务端版本检查用的短超时客户端（失败要快速回落到 GitHub 选源，不能拖慢检查） */
    private val serverClient = OkHttpClient.Builder()
        .connectTimeout(3, TimeUnit.SECONDS)
        .readTimeout(4, TimeUnit.SECONDS)
        .build()

    private var busy = false

    private class Latest(
        val versionCode: Long,
        val versionName: String,
        val asset: String,
        val url: String = "",
        val sha256: String = "",
    )

    fun currentVersionName(ctx: Context): String = versionInfo(ctx).second

    private fun versionInfo(ctx: Context): Pair<Long, String> {
        return try {
            val pi: PackageInfo = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
            val code = if (Build.VERSION.SDK_INT >= 28) {
                pi.longVersionCode
            } else {
                @Suppress("DEPRECATION")
                pi.versionCode.toLong()
            }
            code to (pi.versionName ?: "")
        } catch (e: Exception) {
            0L to ""
        }
    }

    // ---------- 记住可用源 ----------

    private fun savedBase(ctx: Context): String? {
        val b = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_SRC, null)
        return if (b != null && b in BASES) b else null
    }

    private fun saveBase(ctx: Context, base: String) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_SRC, base).apply()
    }

    /** 启动时静默检查：24 小时内只查一次；失败不留痕（保持 IDLE），不打扰播放 */
    fun autoCheck(ctx: Context) {
        val app = ctx.applicationContext
        val sp = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        if (now - sp.getLong("last_auto", 0L) < 24L * 3600 * 1000) {
            return
        }
        sp.edit().putLong("last_auto", now).apply()
        check(app, silent = true)
    }

    fun check(ctx: Context, silent: Boolean = false) {
        if (busy || state.phase == Phase.DOWNLOADING) {
            return
        }
        busy = true
        val app = ctx.applicationContext
        if (!silent) {
            state = State(phase = Phase.CHECKING)
        }
        scope.launch {
            val t0 = SystemClock.elapsedRealtime()
            try {
                val latest = withContext(Dispatchers.IO) { fetchLatest(app) }
                val (code, name) = withContext(Dispatchers.IO) { versionInfo(app) }
                Log.i(TAG, "check done in ${SystemClock.elapsedRealtime() - t0}ms, latest=${latest.versionCode}")
                state = if (latest.versionCode > code) {
                    State(
                        phase = Phase.AVAILABLE,
                        latestVersion = latest.versionName,
                        asset = latest.asset,
                        url = latest.url,
                        sha256 = latest.sha256,
                    )
                } else if (silent) {
                    State()
                } else {
                    State(phase = Phase.UP_TO_DATE, latestVersion = name)
                }
            } catch (e: Exception) {
                Log.w(TAG, "check failed in ${SystemClock.elapsedRealtime() - t0}ms: ${e.message}")
                state = if (silent) {
                    State()
                } else {
                    State(phase = Phase.ERROR, message = e.message ?: "网络异常")
                }
            } finally {
                busy = false
            }
        }
    }

    // ---------- 服务端优先（1.0.0 起） ----------

    /** 当前会话记住的服务端地址：新会话存 qn_session/currentUrl（回退 host）；TV 兼容版旧存储为 fncar/host */
    private fun serverBase(ctx: Context): String {
        fun norm(raw: String?): String {
            val v = raw?.trim().orEmpty().trimEnd('/')
            if (v.isEmpty()) return ""
            return if (v.startsWith("http://") || v.startsWith("https://")) v else "http://$v"
        }
        return try {
            val qn = ctx.getSharedPreferences("qn_session", Context.MODE_PRIVATE)
            norm(qn.getString("currentUrl", "")).ifEmpty { norm(qn.getString("host", "")) }.ifEmpty {
                norm(ctx.getSharedPreferences("fncar", Context.MODE_PRIVATE).getString("host", ""))
            }
        } catch (e: Exception) {
            ""
        }
    }

    /**
     * 问服务端 /api/v1/client/version（platform / channel 用规范名：phone / pad / car / tv / windows，
     * 渠道 release / legacy —— 与服务端 clients.json、下载卡片同一套映射）。
     * 返回 null 表示服务端不可用 / 未登录 / 没有该平台条目，调用方回落到 GitHub versions.json。
     */
    private fun fetchFromServer(ctx: Context): Latest? {
        val base = serverBase(ctx)
        if (base.isEmpty()) return null
        val url = "$base/api/v1/client/version?platform=$SERVER_PLATFORM&channel=$SERVER_CHANNEL"
        return try {
            serverClient.newCall(Request.Builder().url(url).build()).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val text = resp.body?.string() ?: return null
                val data = JSONObject(text).optJSONObject("data") ?: return null
                if (!data.optBoolean("available", false)) return null
                val code = data.optLong("versionCode", 0L)
                val name = data.optString("version", "")
                val remoteUrl = data.optString("url", "").trim()
                val asset = data.optString("asset", "").trim().ifEmpty { remoteUrl.substringAfterLast('/') }
                val sha = data.optString("sha256", "").trim().lowercase()
                if (code <= 0L || asset.isEmpty()) return null
                Latest(code, name, asset, remoteUrl, sha)
            }
        } catch (e: Exception) {
            Log.w(TAG, "server check failed: ${e.message}")
            null
        }
    }

    // ---------- 取版本信息 ----------

    /** 有记住的源就只问它一次；没有（首次）或它失败了，就让所有源并发竞速 */
    private suspend fun fetchLatest(app: Context): Latest {
        // 1.0.0 起：先问当前已连接的服务端 /api/v1/client/version（服务端会读 clients.json，
        // 缺失时自动从 GitHub versions.json 推导），成功就不必再访问 GitHub；失败 / 未连接再走下面的 GitHub 选源
        val fromServer = withContext(Dispatchers.IO) { fetchFromServer(app) }
        if (fromServer != null) {
            Log.i(TAG, "fetch via server: ${fromServer.versionCode}")
            return fromServer
        }
        val saved = savedBase(app)
        if (saved != null) {
            try {
                val latest = fetchFrom(saved)
                Log.i(TAG, "fetch via saved source: $saved")
                return latest
            } catch (e: Exception) {
                // 记住的源失效（比如镜像临时不可用）：重新竞速选源
                Log.w(TAG, "saved source failed (${e.message}), re-racing")
            }
        }
        val t0 = SystemClock.elapsedRealtime()
        val (base, latest) = raceFetch(BASES)
        saveBase(app, base)
        Log.i(TAG, "race winner: $base (${SystemClock.elapsedRealtime() - t0}ms)")
        return latest
    }

    private fun fetchFrom(base: String): Latest {
        val req = Request.Builder().url(base + VERSIONS_FILE).build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw IllegalStateException("HTTP ${resp.code}")
            }
            val text = resp.body?.string() ?: throw IllegalStateException("空响应")
            return parseLatest(text)
        }
    }

    private fun parseLatest(text: String): Latest {
        val obj = JSONObject(text).optJSONObject(CHANNEL)
            ?: throw IllegalStateException("版本信息缺失")
        val code = obj.optLong("versionCode", 0L)
        val name = obj.optString("versionName", "")
        val asset = obj.optString("asset", "").trim()
        val url = obj.optString("url", "").trim()
        val sha = obj.optString("sha256", "").trim().lowercase()
        if (code <= 0L || asset.isEmpty()) {
            throw IllegalStateException("版本信息缺失")
        }
        return Latest(code, name, asset, url, sha)
    }

    /** 并发请求所有源，第一个返回合法版本信息的胜出，其余立即取消 */
    private suspend fun raceFetch(bases: List<String>): Pair<String, Latest> {
        val winner = CompletableDeferred<Pair<String, Latest>>()
        val calls: List<Call> = bases.map { base ->
            client.newCall(Request.Builder().url(base + VERSIONS_FILE).build())
        }
        val failed = AtomicInteger(0)
        val lastErr = AtomicReference<Exception?>(null)
        calls.forEachIndexed { i, call ->
            val base = bases[i]
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    lastErr.set(e)
                    if (failed.incrementAndGet() == calls.size) {
                        winner.completeExceptionally(e)
                    }
                }

                override fun onResponse(call: Call, response: Response) {
                    val latest: Latest? = try {
                        response.use { resp ->
                            if (!resp.isSuccessful) {
                                throw IllegalStateException("HTTP ${resp.code}")
                            }
                            val text = resp.body?.string() ?: throw IllegalStateException("空响应")
                            parseLatest(text)
                        }
                    } catch (e: Exception) {
                        lastErr.set(e)
                        null
                    }
                    if (latest != null) {
                        if (winner.complete(base to latest)) {
                            calls.forEach { if (it !== call) it.cancel() }
                        }
                    } else if (failed.incrementAndGet() == calls.size) {
                        winner.completeExceptionally(lastErr.get() ?: IllegalStateException("网络异常"))
                    }
                }
            })
        }
        try {
            return winner.await()
        } finally {
            calls.forEach { it.cancel() }
        }
    }

    fun download(ctx: Context) {
        if (state.phase != Phase.AVAILABLE || state.asset.isEmpty()) {
            return
        }
        val app = ctx.applicationContext
        val asset = state.asset
        val version = state.latestVersion
        val url = state.url
        val sha256 = state.sha256
        state = state.copy(phase = Phase.DOWNLOADING, progress = 0, message = "")
        scope.launch {
            try {
                val target = withContext(Dispatchers.IO) { downloadApk(app, asset, version, url, sha256) }
                state = State(
                    phase = Phase.READY,
                    latestVersion = version,
                    asset = asset,
                    progress = 100,
                    apkPath = target,
                )
            } catch (e: Exception) {
                state = state.copy(
                    phase = Phase.ERROR,
                    progress = -1,
                    message = e.message ?: "下载失败",
                )
            }
        }
    }

    /**
     * 下载安装包：优先用服务端 / versions.json 给出的下载地址（clients.json 可覆盖成自定义地址），
     * 再依次尝试记住的镜像源与其他源；给了 [sha256] 时校验安装包，不一致视为该源失败并换下一个源。
     */
    private fun downloadApk(app: Context, asset: String, version: String, url: String, sha256: String): String {
        val dir = File(app.filesDir, "update")
        if (!dir.exists()) {
            dir.mkdirs()
        }
        val tmp = File(dir, "$asset.part")
        val dst = File(dir, asset)
        var lastErr: Exception? = null
        val saved = savedBase(app)
        val mirrorBases = (listOfNotNull(saved) + BASES.filter { it != saved }).distinct()
        val candidates = ArrayList<String>()
        if (url.startsWith("https://") || url.startsWith("http://")) candidates.add(url)
        mirrorBases.forEach { candidates.add(it + asset) }
        for (target in candidates.distinct()) {
            try {
                val req = Request.Builder().url(target).build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        throw IllegalStateException("HTTP ${resp.code}")
                    }
                    val body = resp.body ?: throw IllegalStateException("空响应")
                    val total = body.contentLength()
                    body.byteStream().use { input ->
                        tmp.outputStream().use { out ->
                            val buf = ByteArray(64 * 1024)
                            var read = 0L
                            var lastPct = -1
                            while (true) {
                                val n = input.read(buf)
                                if (n <= 0) {
                                    break
                                }
                                out.write(buf, 0, n)
                                read += n
                                if (total > 0) {
                                    val pct = ((read * 100) / total).toInt().coerceIn(0, 100)
                                    if (pct != lastPct) {
                                        lastPct = pct
                                        onProgress(version, pct)
                                    }
                                }
                            }
                        }
                    }
                }
                if (tmp.length() <= 0L) {
                    tmp.delete()
                    throw IllegalStateException("下载内容为空")
                }
                if (sha256.isNotEmpty()) {
                    val actual = sha256Of(tmp)
                    if (!actual.equals(sha256, ignoreCase = true)) {
                        tmp.delete()
                        throw IllegalStateException("安装包校验失败（SHA-256 不一致）")
                    }
                }
                if (dst.exists()) {
                    dst.delete()
                }
                if (!tmp.renameTo(dst)) {
                    throw IllegalStateException("保存安装包失败")
                }
                val usedBase = mirrorBases.firstOrNull { target == it + asset }
                if (usedBase != null) saveBase(app, usedBase)
                Log.i(TAG, "download ok via $target")
                return dst.absolutePath
            } catch (e: Exception) {
                lastErr = e
                Log.w(TAG, "download failed via $target: ${e.message}")
                tmp.delete()
            }
        }
        throw lastErr ?: IllegalStateException("下载失败")
    }

    /** 安装包 SHA-256（小写十六进制） */
    private fun sha256Of(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }

    private fun onProgress(version: String, pct: Int) {
        scope.launch {
            if (state.phase == Phase.DOWNLOADING) {
                state = state.copy(latestVersion = version, progress = pct)
            }
        }
    }

    /** 拉起系统安装器；Android 8+ 未授权「安装未知应用」时先跳到授权页 */
    fun install(ctx: Context) {
        if (state.phase != Phase.READY || state.apkPath.isEmpty()) {
            return
        }
        val file = File(state.apkPath)
        if (!file.exists()) {
            state = state.copy(phase = Phase.ERROR, message = "安装包不存在，请重新下载")
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !ctx.packageManager.canRequestPackageInstalls()) {
            try {
                val intent = Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${ctx.packageName}"),
                )
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                ctx.startActivity(intent)
                state = state.copy(message = "请开启「允许安装未知应用」，返回后再点一次安装")
            } catch (e: Exception) {
                state = state.copy(phase = Phase.ERROR, message = "无法打开安装权限设置")
            }
            return
        }
        try {
            val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", file)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            ctx.startActivity(intent)
        } catch (e: Exception) {
            state = state.copy(phase = Phase.ERROR, message = "无法调起安装器：${e.message}")
        }
    }

    /** 调试/测试用：清掉已下载包与状态 */
    fun resetDownload(ctx: Context) {
        try {
            File(ctx.filesDir, "update").listFiles()?.forEach { it.delete() }
        } catch (e: Exception) {
            // ignore
        }
        if (state.phase == Phase.READY || state.phase == Phase.ERROR) {
            state = State()
        }
    }
}
