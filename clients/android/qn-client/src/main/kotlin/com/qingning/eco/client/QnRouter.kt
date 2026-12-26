package com.qingning.eco.client

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/** 端点缓存条目（按 serverId 持久化；docs/NETWORK.md §2.9） */
@Serializable
data class CachedEndpoint(
    val url: String,
    val kind: String,
    val label: String = "",
    val lastOkAt: Long = 0L,
    val failCount: Int = 0,
)

/** 端点缓存持久化接口（Android 侧用 SharedPreferences / DataStore 实现；单测用 [InMemoryEndpointStore]） */
interface EndpointStore {
    fun load(serverId: String): List<CachedEndpoint>
    fun save(serverId: String, entries: List<CachedEndpoint>)
}

class InMemoryEndpointStore : EndpointStore {
    private val map = HashMap<String, List<CachedEndpoint>>()
    override fun load(serverId: String): List<CachedEndpoint> = map[serverId].orEmpty()
    override fun save(serverId: String, entries: List<CachedEndpoint>) {
        map[serverId] = entries
    }
}

/** 一次成功的 `/api/v1/ping` 探测结果 */
data class Probe(val ep: Endpoint, val rttMs: Double, val serverId: String = "")

/**
 * 选路算法的纯函数部分（docs/NETWORK.md §2.3–2.4），与网络/时钟解耦，方便单测。
 */
object RouteSelector {
    /** 同 RTT 时倾向 LAN：不走公网、不占上行、不依赖 DDNS/端口映射 */
    const val WAN_PENALTY_MS: Double = 40.0
    /** 刚切换完 10 秒内不切回 */
    const val SWITCH_COOLDOWN_MS: Long = 10_000L
    /** 同类型下新端点 RTT 要比当前低 ≥ 30% 且 ≥ 5 ms 才切 */
    const val HYSTERESIS_RATIO: Double = 0.7
    const val HYSTERESIS_MIN_MS: Double = 5.0
    /** 连续 2 次失败即剔除（端点失效判定） */
    const val FAIL_EVICT: Int = 2
    /** 超过 30 天未成功即剔除 */
    const val STALE_MS: Long = 30L * 24 * 3600 * 1000

    fun score(p: Probe): Double = p.rttMs + if (p.ep.kind == "wan") WAN_PENALTY_MS else 0.0

    /** 是否 IPv6 地址（host 带冒号 / 方括号） */
    fun isIpv6(url: String): Boolean {
        val authority = url.substringAfter("://", url).substringBefore('/')
        val host = if (authority.startsWith("[")) authority.substringAfter("[").substringBefore("]")
        else authority.substringBefore(':')
        return host.contains(':')
    }

    /** 同分排序：分数 → LAN 优先 → IPv4 优先 → url 字典序（保证结果确定） */
    private val order: Comparator<Probe> = compareBy<Probe>(
        { score(it) },
        { if (it.ep.kind == "lan") 0 else 1 },
        { if (isIpv6(it.ep.url)) 1 else 0 },
        { it.ep.url },
    )

    fun best(alive: List<Probe>): Probe? = alive.minWithOrNull(order)

    /**
     * 从存活探测结果里选出应走的端点：
     *  - 当前端点不在存活列表（失效）→ 直接选最优（不受冷却期限制）；
     *  - 当前端点健康：WAN → LAN 升级直接切；同类型需 RTT 低 ≥ 30% 且 ≥ 5 ms 才切；
     *    刚切换完冷却期内保持当前端点。
     */
    fun choose(
        alive: List<Probe>,
        current: Endpoint?,
        lastSwitchAt: Long,
        now: Long,
        cooldownMs: Long = SWITCH_COOLDOWN_MS,
    ): Probe? {
        val top = best(alive) ?: return null
        val cur = current?.let { c -> alive.firstOrNull { it.ep.url == c.url } } ?: return top
        if (now - lastSwitchAt < cooldownMs) return cur
        if (cur.ep.kind == "wan" && top.ep.kind == "lan") return top
        val sameKind = top.ep.kind == cur.ep.kind
        val muchFaster = top.rttMs <= cur.rttMs * HYSTERESIS_RATIO && cur.rttMs - top.rttMs >= HYSTERESIS_MIN_MS
        return if (sameKind && muchFaster) top else cur
    }

    /** 剔除失效端点：连续失败 ≥ 2 次，或超过 30 天未成功（lastOkAt=0 的从未成功过，不按时间剔除） */
    fun prune(entries: List<CachedEndpoint>, now: Long, staleMs: Long = STALE_MS): List<CachedEndpoint> =
        entries.filter { it.failCount < FAIL_EVICT && (it.lastOkAt <= 0L || now - it.lastOkAt <= staleMs) }

    fun median(values: List<Double>): Double {
        if (values.isEmpty()) return 0.0
        val s = values.sorted()
        val mid = s.size / 2
        return if (s.size % 2 == 1) s[mid] else (s[mid - 1] + s[mid]) / 2.0
    }
}

/**
 * 青柠音乐服务端多地址选路（docs/NETWORK.md §2 的 Kotlin 实现）：
 *
 *  候选来源：用户手输地址 / 上次成功端点 / UDP 局域网发现 / `/api/v1/network` 端点展开；
 *  探测：并行 `GET {base}/api/v1/ping`（LAN 700ms、WAN 2500ms 超时），校验 serverId，
 *        胜出者与当前端点各补测 2 次取中位数；结果缓存 60 秒；
 *  安全：serverId 不一致的端点绝不选、不发 token（[QnBackend] 的请求只会发往 [current]）。
 */
class QnRouter(
    private val raw: OkHttpClient = QnHttp.raw(),
    private var store: EndpointStore = InMemoryEndpointStore(),
    private val clock: () -> Long = System::currentTimeMillis,
    private val nanoTime: () -> Long = System::nanoTime,
    /** 局域网发现（默认 [UdpDiscovery.discover]；单测可注入假实现） */
    private val discoverFn: suspend (expectServerId: String, port: Int) -> List<Endpoint> = { sid, port -> UdpDiscovery.discover(sid, port) },
    private val lanTimeoutMs: Long = 700L,
    private val wanTimeoutMs: Long = 2500L,
    private val probeCacheMs: Long = 60_000L,
    private val switchCooldownMs: Long = RouteSelector.SWITCH_COOLDOWN_MS,
    /** 胜出者/当前端点补测次数（取中位数规避抖动；0 关闭） */
    private val refineProbes: Int = 2,
    /** 会话 / 端点变化时回调（上层持久化会话） */
    private val onPersist: () -> Unit = {},
    /** 发现 serverId 变成另一台服务端时回调（上层必须丢弃旧 token） */
    private val onServerChanged: () -> Unit = {},
) {
    @Volatile
    var serverId: String = ""
        private set

    @Volatile
    var serverName: String = ""
        private set

    /** 已知候选端点（服务端公布的 + 局域网发现到的） */
    @Volatile
    var endpoints: List<Endpoint> = emptyList()
        private set

    /** 当前选中的端点 */
    @Volatile
    var current: Endpoint? = null
        private set

    @Volatile
    var discoverPort: Int = UdpDiscovery.PORT
        private set

    @Volatile
    private var probeAt: Long = 0L

    @Volatile
    private var lastSwitchAt: Long = 0L

    private val mutex = Mutex()

    /** url → 缓存条目（当前 serverId） */
    private val cache = LinkedHashMap<String, CachedEndpoint>()

    val baseUrl: String get() = current?.url.orEmpty()

    /** 是否有可用端点 */
    val hasBase: Boolean get() = baseUrl.isNotBlank()

    // ---------------------------------------------------------------- 状态恢复 / 绑定

    /** 恢复会话保存的 serverId / 显示名 / 端点列表与上次选中的端点（[SessionStore] 读出来的） */
    fun restore(serverId: String, name: String, endpoints: List<Endpoint>, currentUrl: String? = null, token: String? = null) {
        synchronized(cache) {
            this.serverId = serverId
            this.serverName = name
            cache.clear()
            store.load(serverId).forEach { cache[it.url] = it }
            val aliveUrls = RouteSelector.prune(cache.values.toList(), clock()).map { it.url }.toSet()
            this.endpoints = endpoints.filter { ep ->
                val c = cache[ep.url]
                c == null || ep.url in aliveUrls
            }
        }
        current = null
        current = pickCurrent(currentUrl)
        if (!token.isNullOrBlank()) {
            synchronized(cache) {
                store.save(serverId, RouteSelector.prune(cache.values.toList(), clock()))
            }
        }
    }

    /** 替换端点持久化实现；Android 宿主在恢复会话前设置。 */
    fun setStore(store: EndpointStore) {
        this.store = store
    }

    /** 用户手输地址（或上次地址）直接绑定为当前端点（不探测，随后由 [pickBest] 择优） */
    fun bind(url: String) {
        val clean = url.trim().trimEnd('/')
        if (clean.isEmpty()) return
        val ep = Endpoint(id = "cur:" + clean.substringAfter("://"), kind = guessKind(clean), url = clean)
        current = ep
        synchronized(cache) {
            if (endpoints.none { it.url == clean }) endpoints = endpoints + ep
        }
    }

    /** 会话恢复 / 退出时清空选路状态（不动持久化的端点缓存） */
    fun clearSession() {
        serverId = ""
        serverName = ""
        endpoints = emptyList()
        current = null
        probeAt = 0L
        lastSwitchAt = 0L
    }

    // ---------------------------------------------------------------- 探测

    /** 探测单个端点：`GET {url}/api/v1/ping`（不带任何凭证），校验 ok 与 serverId，返回往返毫秒 */
    suspend fun probe(ep: Endpoint, expectServerId: String = serverId): Probe? = withContext(Dispatchers.IO) {
        val timeout = if (ep.kind == "lan") lanTimeoutMs else wanTimeoutMs
        val client = raw.newBuilder()
            .callTimeout(timeout, TimeUnit.MILLISECONDS)
            .connectTimeout(timeout, TimeUnit.MILLISECONDS)
            .readTimeout(timeout, TimeUnit.MILLISECONDS)
            .build()
        try {
            val t0 = nanoTime()
            val req = Request.Builder().url(ep.url.trimEnd('/') + "/api/v1/ping").get().build()
            client.newCall(req).execute().use { res ->
                val rtt = (nanoTime() - t0) / 1_000_000.0
                if (!res.isSuccessful) return@use null
                val j: JsonObject = parseObjectOrNull(res.body?.string()) ?: return@use null
                if (j["ok"]?.jsonPrimitive?.booleanOrNull != true) return@use null
                val sid = j.str("serverId")
                // serverId 对不上 = 不是我们的服务端（旧域名被抢注 / 别人家的），绝不当候选
                if (expectServerId.isNotBlank() && sid.isNotBlank() && sid != expectServerId) return@use null
                Probe(ep, rtt, sid)
            }
        } catch (e: Exception) {
            null
        }
    }

    /** 并行探测全部候选并选路；[force]=false 且 60 秒内探过时直接返回当前端点 */
    suspend fun pickBest(force: Boolean = false, candidates: List<Endpoint> = candidates()): Endpoint? =
        mutex.withLock { pickBestLocked(force, candidates) }

    private suspend fun pickBestLocked(force: Boolean, cands: List<Endpoint>): Endpoint? {
        val now = clock()
        if (!force && probeAt > 0 && now - probeAt < probeCacheMs && current != null) return current
        if (cands.isEmpty()) return current
        val results = coroutineScope {
            cands.map { ep -> async { probe(ep) } }.awaitAll()
        }.filterNotNull()
        probeAt = clock()
        if (results.isEmpty()) return null
        // 首次绑定：以用户输入 / 发现应答里第一个可用端点的 serverId 为准
        if (serverId.isBlank()) {
            val sid = results.firstOrNull { it.serverId.isNotBlank() }?.serverId.orEmpty()
            if (sid.isNotBlank()) {
                serverId = sid
                synchronized(cache) {
                    store.load(serverId).forEach { if (!cache.containsKey(it.url)) cache[it.url] = it }
                }
            }
        }
        val alive = results.filter { it.serverId.isBlank() || serverId.isBlank() || it.serverId == serverId }
        if (alive.isEmpty()) return null
        val refined = refine(alive)
        val pick = RouteSelector.choose(refined, current, lastSwitchAt, clock(), switchCooldownMs) ?: return null
        recordProbeResults(refined)
        if (pick.ep.url != current?.url) {
            current = pick.ep
            lastSwitchAt = clock()
            onPersist()
        }
        return current
    }

    /** 对当前领先者与当前端点各补测 [refineProbes] 次，取中位数（规避首包 TLS 建连与偶发抖动） */
    private suspend fun refine(results: List<Probe>): List<Probe> {
        if (refineProbes <= 0) return results
        val targets = LinkedHashMap<String, Probe>()
        RouteSelector.best(results)?.let { targets[it.ep.url] = it }
        current?.let { c -> results.firstOrNull { it.ep.url == c.url }?.let { targets[it.ep.url] = it } }
        if (targets.isEmpty()) return results
        val improved = targets.values.map { p ->
            coroutineScope {
                val more = (1..refineProbes)
                    .map { async { probe(p.ep) } }
                    .awaitAll()
                    .filterNotNull()
                    .filter { it.serverId.isBlank() || serverId.isBlank() || it.serverId == serverId }
                    .map { it.rttMs }
                if (more.isEmpty()) p else p.copy(rttMs = RouteSelector.median(listOf(p.rttMs) + more))
            }
        }.associateBy { it.ep.url }
        return results.map { improved[it.ep.url] ?: it }
    }

    // ---------------------------------------------------------------- 端点列表 / 网络变化

    /** 拉取 `{base}/api/v1/network`：serverId、显示名、discoverPort 与全部端点（LAN 在前、WAN 在后） */
    suspend fun refreshNetwork(base: String = baseUrl): Boolean = withContext(Dispatchers.IO) {
        val b = base.trim().trimEnd('/')
        if (b.isEmpty()) return@withContext false
        val client = raw.newBuilder()
            .callTimeout(4000, TimeUnit.MILLISECONDS)
            .connectTimeout(4000, TimeUnit.MILLISECONDS)
            .readTimeout(4000, TimeUnit.MILLISECONDS)
            .build()
        val json: JsonObject = try {
            val req = Request.Builder().url("$b/api/v1/network").get().build()
            client.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return@withContext false
                parseObjectOrNull(res.body?.string()) ?: return@withContext false
            }
        } catch (e: Exception) {
            return@withContext false
        }
        val data = json.obj("data") ?: json
        val info = parseServerInfo(data)
        if (info.serverId.isNotBlank()) {
            if (serverId.isNotBlank() && serverId != info.serverId) {
                // 换了一台服务端：旧 token 不能再用，旧端点缓存作废
                synchronized(cache) {
                    cache.clear()
                    endpoints = emptyList()
                }
                current = null
                lastSwitchAt = 0L
                onServerChanged()
            }
            serverId = info.serverId
        }
        if (info.name.isNotBlank()) serverName = info.name
        if (info.discoverPort > 0) discoverPort = info.discoverPort
        if (info.endpoints.isNotEmpty()) {
            synchronized(cache) {
                endpoints = mergeEndpoints(info.endpoints, cache, authoritativeWan = true)
            }
            if (current == null) current = pickCurrent(null)
        }
        onPersist()
        true
    }

    /** 网络环境变化（Wi-Fi ↔ 蜂窝 / 回前台）：UDP 发现 → 重探选路 → 用选中端点刷新端点列表 → 再探 */
    suspend fun onNetworkChanged() {
        if (serverId.isBlank() && current == null) return
        mutex.withLock {
            probeAt = 0L
            val disc = runCatching { discoverFn(serverId, discoverPort) }.getOrDefault(emptyList())
            if (disc.isNotEmpty()) {
                synchronized(cache) {
                    endpoints = mergeEndpoints(endpoints + disc, cache)
                }
            }
            pickBestLocked(force = true, cands = candidatesLocked())
            val b = baseUrl
            if (b.isNotBlank() && refreshNetwork(b)) {
                pickBestLocked(force = true, cands = candidatesLocked())
            }
            onPersist()
        }
    }

    /** 请求层失败时调用：立即强制重探；选出不同端点返回 true（调用方重试一次） */
    suspend fun repickOnFailure(): Boolean = mutex.withLock {
        val old = baseUrl
        pickBestLocked(force = true, cands = candidatesLocked())
        baseUrl.isNotBlank() && baseUrl != old
    }

    // ---------------------------------------------------------------- 请求结果反馈 / 缓存

    /** 一次业务请求成功（当前端点）：清零失败计数并刷新 lastOkAt */
    fun onRequestSuccess(url: String = baseUrl) {
        if (url.isBlank()) return
        synchronized(cache) {
            val e = cache[url] ?: CachedEndpoint(url, guessKind(url))
            cache[url] = e.copy(lastOkAt = clock(), failCount = 0)
        }
        persistCache()
    }

    /** 一次网络层失败：失败计数 +1；连续 2 次即从候选剔除（下次请求前由 [repickOnFailure] 重探） */
    fun onRequestFailure(url: String = baseUrl) {
        if (url.isBlank()) return
        synchronized(cache) {
            val e = cache[url] ?: CachedEndpoint(url, guessKind(url))
            cache[url] = e.copy(failCount = e.failCount + 1)
        }
        persistCache()
    }

    /** 当前候选列表：已知端点 + 当前端点，剔除失效（连续失败 ≥2）与过期（30 天未成功）的 */
    fun candidates(): List<Endpoint> = synchronized(cache) { candidatesLocked() }

    private fun candidatesLocked(): List<Endpoint> {
        val now = clock()
        val aliveUrls = RouteSelector.prune(cache.values.toList(), now).map { it.url }.toSet()
        val m = LinkedHashMap<String, Endpoint>()
        endpoints.forEach { ep ->
            if (cache[ep.url]?.failCount?.let { it >= RouteSelector.FAIL_EVICT } == true) return@forEach
            if (cache.containsKey(ep.url) && ep.url !in aliveUrls) return@forEach
            m[ep.url] = ep
        }
        val cur = current
        if (cur != null && cache[cur.url]?.failCount?.let { it >= RouteSelector.FAIL_EVICT } != true) {
            m.putIfAbsent(cur.url, cur)
        }
        return m.values.toList()
    }

    /** 端点缓存快照（供上层持久化；已剔除失效 / 过期条目） */
    fun cachedEndpoints(): List<CachedEndpoint> = synchronized(cache) { RouteSelector.prune(cache.values.toList(), clock()) }

    private fun recordProbeResults(alive: List<Probe>) {
        val now = clock()
        synchronized(cache) {
            for (p in alive) {
                val e = cache[p.ep.url] ?: CachedEndpoint(p.ep.url, p.ep.kind, p.ep.label)
                cache[p.ep.url] = e.copy(kind = p.ep.kind, label = p.ep.label, lastOkAt = now, failCount = 0)
            }
        }
        persistCache()
    }

    private fun persistCache() {
        val sid = serverId
        if (sid.isBlank()) return
        val now = clock()
        // 内存里保留失败计数（candidates() 据此剔除端点）；写入存储的只留存活条目
        val entries = synchronized(cache) { RouteSelector.prune(cache.values.toList(), now) }
        store.save(sid, entries)
        onPersist()
    }

    private fun mergeEndpoints(
        incoming: List<Endpoint>,
        cache: Map<String, CachedEndpoint>,
        authoritativeWan: Boolean = false,
    ): List<Endpoint> {
        val existing = endpoints
        val now = clock()
        val out = LinkedHashMap<String, Endpoint>()
        incoming.forEach { ep ->
            val c = cache[ep.url]
            if (c != null && (c.failCount >= RouteSelector.FAIL_EVICT || (c.lastOkAt > 0 && now - c.lastOkAt > RouteSelector.STALE_MS))) return@forEach
            out[ep.url] = ep
        }
        // 局域网发现到的 LAN 端点不在服务端列表里时保留；WAN 端点以服务端列表为准（旧域名自然被剔除）
        existing.forEach { ep ->
            if (ep.kind == "lan" && !out.containsKey(ep.url)) {
                val c = cache[ep.url]
                val dead = c != null && (c.failCount >= RouteSelector.FAIL_EVICT || (c.lastOkAt > 0 && now - c.lastOkAt > RouteSelector.STALE_MS))
                if (!dead) out[ep.url] = ep
            }
        }
        if (!authoritativeWan) {
            // 合并时保留现有列表里未被判死的端点（UDP 发现追加场景）
            existing.forEach { ep ->
                if (!out.containsKey(ep.url)) {
                    val c = cache[ep.url]
                    val dead = c != null && (c.failCount >= RouteSelector.FAIL_EVICT || (c.lastOkAt > 0 && now - c.lastOkAt > RouteSelector.STALE_MS))
                    if (!dead) out[ep.url] = ep
                }
            }
        }
        // LAN 在前、WAN 在后（保持服务端给的顺序，仅把 LAN 提前）
        val list = out.values.toList()
        return list.filter { it.kind == "lan" } + list.filter { it.kind != "lan" }
    }

    private fun pickCurrent(preferredUrl: String?): Endpoint? {
        val list = endpoints
        if (list.isEmpty()) return current
        val url = preferredUrl?.trim()?.trimEnd('/')
        if (!url.isNullOrBlank()) {
            list.firstOrNull { it.url == url }?.let { return it }
            // 上次地址不在列表里：保留它作为当前候选（随后探测决定去留）
            return Endpoint(id = "cur:" + url.substringAfter("://"), kind = guessKind(url), url = url)
        }
        return list.first()
    }

    companion object {
        /** 粗略判断端点类型：私网 / 回环 / 无点主机名 → lan，其余 → wan（真正去留由探测决定） */
        fun guessKind(url: String): String {
            val authority = url.substringAfter("://", url).substringBefore('/')
            val hp = if (authority.startsWith("[")) authority.substringAfter("[").substringBefore("]")
            else authority.substringBefore(':')
            return when {
                hp.startsWith("192.168.") || hp.startsWith("10.") || hp.startsWith("172.") ||
                    hp.startsWith("127.") || hp == "localhost" || !hp.contains('.') && !hp.contains(':') -> "lan"
                else -> "wan"
            }
        }
    }
}
