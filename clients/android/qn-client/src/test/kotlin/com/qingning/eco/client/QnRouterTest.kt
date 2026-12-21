package com.qingning.eco.client

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** QnRouter：并行探测、serverId 校验、LAN 优先、端点展开、换服务端检测、失败剔除与重选、UDP 发现合并 */
class QnRouterTest {

    private lateinit var lanServer: MockWebServer
    private lateinit var wanServer: MockWebServer

    private val sid = "0123456789abcdef0123456789abcdef"

    @Before
    fun setUp() {
        lanServer = MockWebServer().apply { start() }
        wanServer = MockWebServer().apply { start() }
        lanServer.dispatcher = pingDispatcher(sid)
        wanServer.dispatcher = pingDispatcher(sid)
    }

    @After
    fun tearDown() {
        runCatching { lanServer.shutdown() }
        runCatching { wanServer.shutdown() }
    }

    private fun pingDispatcher(serverId: String) = object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse {
            val path = request.path.orEmpty()
            return when {
                path.startsWith("/api/v1/ping") -> MockResponse().setResponseCode(200)
                    .setBody("""{"ok":true,"serverId":"$serverId","ts":1}""")
                path.startsWith("/api/v1/network") -> MockResponse().setResponseCode(200)
                    .setBody("""{"serverId":"$serverId","name":"测试NAS","version":"0.3.6","protocol":1,"tls":false,"port":58300,"discoverPort":58309,"endpoints":[]}""")
                else -> MockResponse().setResponseCode(404)
            }
        }
    }

    private fun url(s: MockWebServer) = s.url("/").toString().trimEnd('/')

    private fun router(
        store: EndpointStore = InMemoryEndpointStore(),
        discover: suspend (String, Int) -> List<Endpoint> = { _, _ -> emptyList() },
        onServerChanged: () -> Unit = {},
        now: () -> Long = System::currentTimeMillis,
    ) = QnRouter(
        store = store,
        clock = now,
        discoverFn = discover,
        refineProbes = 0,
        onServerChanged = onServerChanged,
    )

    @Test
    fun pickBest_adoptsServerIdOnFirstBind() = runBlocking {
        val r = router()
        r.bind(url(lanServer))
        val picked = r.pickBest(force = true)
        assertEquals(url(lanServer), picked?.url)
        assertEquals(sid, r.serverId)
    }

    @Test
    fun pickBest_ignoresEndpointWithMismatchedServerId() = runBlocking {
        wanServer.dispatcher = pingDispatcher("someone-elses-server")
        val epLan = Endpoint("lan:1", "lan", url(lanServer))
        val epBad = Endpoint("wan:bad", "wan", url(wanServer))
        val r = router()
        r.restore(sid, "我的NAS", listOf(epBad, epLan))
        val picked = r.pickBest(force = true, candidates = listOf(epBad, epLan))
        // serverId 对不上的端点绝不当候选（旧域名被抢注场景）
        assertEquals(epLan.url, picked?.url)
    }

    @Test
    fun pickBest_prefersLanOverWan() = runBlocking {
        val epLan = Endpoint("lan:1", "lan", url(lanServer))
        val epWan = Endpoint("wan:1", "wan", url(wanServer))
        val r = router()
        r.restore(sid, "我的NAS", listOf(epLan, epWan))
        val picked = r.pickBest(force = true, candidates = listOf(epWan, epLan))
        assertEquals(epLan.url, picked?.url)
        assertEquals("lan", picked?.kind)
    }

    @Test
    fun pickBest_fallsBackToWanWhenLanUnreachable() = runBlocking {
        val deadLan = MockWebServer().apply { start() }
        val deadUrl = url(deadLan)
        deadLan.shutdown()
        val epLan = Endpoint("lan:dead", "lan", deadUrl)
        val epWan = Endpoint("wan:1", "wan", url(wanServer))
        val r = router()
        r.restore(sid, "我的NAS", listOf(epLan, epWan), epLan.url)
        val picked = r.pickBest(force = true, candidates = listOf(epLan, epWan))
        assertEquals(epWan.url, picked?.url)
    }

    @Test
    fun pickBest_usesProbeCacheUnlessForced() = runBlocking {
        val r = router()
        r.bind(url(lanServer))
        r.pickBest(force = true)
        val before = lanServer.requestCount
        // 60 秒内非强制：不重新探测
        r.pickBest(force = false)
        assertEquals(before, lanServer.requestCount)
        r.pickBest(force = true)
        assertEquals(before + 1, lanServer.requestCount)
    }

    @Test
    fun refreshNetwork_expandsEndpointsAndName() = runBlocking {
        val epLan = Endpoint("lan:1", "lan", url(lanServer))
        val wanUrl = "https://nas.zhutihome.cn:58300"
        lanServer.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                return when {
                    path.startsWith("/api/v1/ping") -> MockResponse().setBody("""{"ok":true,"serverId":"$sid","ts":1}""")
                    path.startsWith("/api/v1/network") -> MockResponse().setBody(
                        """{"serverId":"$sid","name":"客厅NAS","version":"0.3.6","protocol":1,"tls":true,"port":58300,"discoverPort":58309,""" +
                            """"endpoints":[{"id":"wan:nas","kind":"wan","url":"$wanUrl","label":"公网"},{"id":"lan:1","kind":"lan","url":"${epLan.url}","label":"局域网"}]}""",
                    )
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        val r = router()
        r.restore(sid, "", listOf(epLan), epLan.url)
        assertTrue(r.refreshNetwork(epLan.url))
        assertEquals("客厅NAS", r.serverName)
        // 端点以服务端为准，并统一成 LAN 在前 WAN 在后
        assertEquals(listOf(epLan.url, wanUrl), r.endpoints.map { it.url })
        assertEquals("lan", r.endpoints.first().kind)
    }

    @Test
    fun refreshNetwork_replacesOldWanDomain() = runBlocking {
        val epLan = Endpoint("lan:1", "lan", url(lanServer))
        val oldWan = Endpoint("wan:old", "wan", "https://old.example.com:58300")
        val newWanUrl = "https://new.example.com:58300"
        lanServer.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.path.orEmpty().startsWith("/api/v1/network") -> MockResponse().setBody(
                    """{"serverId":"$sid","name":"NAS","endpoints":[{"id":"lan:1","kind":"lan","url":"${epLan.url}"},{"id":"wan:new","kind":"wan","url":"$newWanUrl"}]}""",
                )
                else -> MockResponse().setBody("""{"ok":true,"serverId":"$sid"}""")
            }
        }
        val r = router()
        r.restore(sid, "NAS", listOf(epLan, oldWan), epLan.url)
        r.refreshNetwork(epLan.url)
        // 换域名后旧 WAN 域名不再保留（docs/NETWORK.md §2.9）
        assertEquals(listOf(epLan.url, newWanUrl), r.endpoints.map { it.url })
        assertFalse(r.endpoints.any { it.url == oldWan.url })
    }

    @Test
    fun refreshNetwork_detectsAnotherServer() = runBlocking {
        var changed = 0
        val epLan = Endpoint("lan:1", "lan", url(lanServer))
        val r = router(onServerChanged = { changed++ })
        r.restore("old-server-id", "旧NAS", listOf(epLan), epLan.url)
        r.refreshNetwork(epLan.url)
        assertEquals(1, changed)
        assertEquals(sid, r.serverId)
        assertEquals("测试NAS", r.serverName)
    }

    @Test
    fun failures_evictEndpointAndRepickSwitches() = runBlocking {
        val epLan = Endpoint("lan:1", "lan", url(lanServer))
        val epWan = Endpoint("wan:1", "wan", url(wanServer))
        val r = router()
        r.restore(sid, "NAS", listOf(epLan, epWan), epLan.url)
        assertEquals(epLan.url, r.current?.url)
        // 第一次失败：还在候选里
        r.onRequestFailure(epLan.url)
        assertTrue(r.candidates().any { it.url == epLan.url })
        // 第二次失败：连续 2 次 → 剔除
        r.onRequestFailure(epLan.url)
        assertFalse(r.candidates().any { it.url == epLan.url })
        assertTrue(r.repickOnFailure())
        assertEquals(epWan.url, r.current?.url)
    }

    @Test
    fun success_resetsFailureCount() = runBlocking {
        val epLan = Endpoint("lan:1", "lan", url(lanServer))
        val r = router()
        r.restore(sid, "NAS", listOf(epLan), epLan.url)
        r.onRequestFailure(epLan.url)
        r.onRequestSuccess(epLan.url)
        r.onRequestFailure(epLan.url)
        // 中间成功过 → 计数清零，不算连续 2 次失败
        assertTrue(r.candidates().any { it.url == epLan.url })
    }

    @Test
    fun onNetworkChanged_mergesUdpDiscoveredEndpoints() = runBlocking {
        val epLan = Endpoint("lan:1", "lan", url(lanServer))
        val epDisc = Endpoint("lan:discovered", "lan", url(wanServer)) // 当作局域网发现到的另一个地址
        val r = router(discover = { _, _ -> listOf(epDisc) })
        r.restore(sid, "NAS", listOf(epLan), epLan.url)
        r.onNetworkChanged()
        assertTrue(r.endpoints.any { it.url == epDisc.url })
        assertNotNull(r.current)
    }

    @Test
    fun cachedEndpointsArePersistedByServerId() = runBlocking {
        val store = InMemoryEndpointStore()
        val epLan = Endpoint("lan:1", "lan", url(lanServer))
        val r1 = router(store = store)
        r1.restore(sid, "NAS", listOf(epLan), epLan.url)
        r1.pickBest(force = true)
        val cached = store.load(sid)
        assertEquals(1, cached.size)
        assertEquals(epLan.url, cached[0].url)
        assertTrue(cached[0].lastOkAt > 0)

        // 新的 router 实例按 serverId 恢复缓存
        val r2 = router(store = store)
        r2.restore(sid, "NAS", listOf(epLan), epLan.url)
        assertEquals(1, r2.cachedEndpoints().size)
    }
}
