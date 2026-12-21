package com.qingning.eco.client

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 选路纯逻辑：评分、迟滞、冷却、IPv4 优先、缓存剔除（docs/NETWORK.md §2.3–2.4 / §2.9） */
class RouteSelectorTest {

    private fun ep(url: String, kind: String) = Endpoint(id = url, kind = kind, url = url)

    private fun probe(url: String, kind: String, rtt: Double) = Probe(ep(url, kind), rtt, "sid")

    @Test
    fun score_addsWanPenalty() {
        assertEquals(10.0, RouteSelector.score(probe("http://192.168.5.6:58300", "lan", 10.0)), 1e-9)
        assertEquals(50.0, RouteSelector.score(probe("https://nas.example.com:58300", "wan", 10.0)), 1e-9)
    }

    @Test
    fun best_lanWinsWhenRttClose() {
        // lan 40ms vs wan 5ms → wan 5+40=45 > lan 40：仍走 LAN
        val alive = listOf(probe("http://192.168.5.6:58300", "lan", 40.0), probe("https://nas.example.com:58300", "wan", 5.0))
        assertEquals("http://192.168.5.6:58300", RouteSelector.best(alive)?.ep?.url)
        // lan 50ms vs wan 5ms → wan 45 < 50：走 WAN（LAN 太慢就不等）
        val alive2 = listOf(probe("http://192.168.5.6:58300", "lan", 50.0), probe("https://nas.example.com:58300", "wan", 5.0))
        assertEquals("https://nas.example.com:58300", RouteSelector.best(alive2)?.ep?.url)
    }

    @Test
    fun best_prefersIpv4OnTie() {
        val alive = listOf(
            probe("http://[2409:8a00::1]:58300", "lan", 5.0),
            probe("http://192.168.5.6:58300", "lan", 5.0),
        )
        assertEquals("http://192.168.5.6:58300", RouteSelector.best(alive)?.ep?.url)
    }

    @Test
    fun choose_upgradesWanToLan() {
        val wan = ep("https://nas.example.com:58300", "wan")
        val lanP = probe("http://192.168.5.6:58300", "lan", 30.0)
        val wanP = probe(wan.url, "wan", 5.0)
        val pick = RouteSelector.choose(listOf(lanP, wanP), wan, lastSwitchAt = 0, now = 1_000_000)
        assertEquals(lanP.ep.url, pick?.ep?.url)
    }

    @Test
    fun choose_switchesSameKindOnlyWhenMuchFaster() {
        val cur = ep("http://192.168.5.6:58300", "lan")
        val curP = probe(cur.url, "lan", 20.0)
        // 新端点 15ms：降 25%（< 30%）→ 不切
        val slight = listOf(curP, probe("http://192.168.5.7:58300", "lan", 15.0))
        assertEquals(cur.url, RouteSelector.choose(slight, cur, 0, 1_000_000)?.ep?.url)
        // 新端点 12ms：20-12=8 ≥ 5 且 12 ≤ 14（-40%）→ 切
        val much = listOf(curP, probe("http://192.168.5.7:58300", "lan", 12.0))
        assertEquals("http://192.168.5.7:58300", RouteSelector.choose(much, cur, 0, 1_000_000)?.ep?.url)
        // 新端点 17ms：17 ≤ 14 不成立 → 不切
        val edge = listOf(curP, probe("http://192.168.5.7:58300", "lan", 17.0))
        assertEquals(cur.url, RouteSelector.choose(edge, cur, 0, 1_000_000)?.ep?.url)
    }

    @Test
    fun choose_respectsCooldown() {
        val cur = ep("http://192.168.5.6:58300", "lan")
        val alive = listOf(probe(cur.url, "lan", 50.0), probe("http://192.168.5.7:58300", "lan", 2.0))
        // 刚切换完 3 秒：冷却期内不切
        assertEquals(cur.url, RouteSelector.choose(alive, cur, lastSwitchAt = 997_000, now = 1_000_000)?.ep?.url)
        // 超过 10 秒：允许切
        assertEquals("http://192.168.5.7:58300", RouteSelector.choose(alive, cur, lastSwitchAt = 980_000, now = 1_000_000)?.ep?.url)
    }

    @Test
    fun choose_switchesImmediatelyWhenCurrentDead() {
        val cur = ep("http://192.168.5.6:58300", "lan")
        val alive = listOf(probe("https://nas.example.com:58300", "wan", 80.0))
        // 当前端点已失效（不在 alive 里）：即使刚切换过也立刻切到可用端点
        val pick = RouteSelector.choose(alive, cur, lastSwitchAt = 999_000, now = 1_000_000)
        assertEquals("https://nas.example.com:58300", pick?.ep?.url)
    }

    @Test
    fun choose_returnsNullWhenNothingAlive() {
        assertNull(RouteSelector.choose(emptyList(), null, 0, 1_000_000))
    }

    @Test
    fun prune_dropsFailedAndStale() {
        val now = 1_000_000_000_000L
        val day = 24L * 3600 * 1000
        val entries = listOf(
            CachedEndpoint("http://a", "lan", lastOkAt = now - 1000, failCount = 0),
            CachedEndpoint("http://b", "lan", lastOkAt = now - 1000, failCount = 2),
            CachedEndpoint("http://c", "wan", lastOkAt = now - 31 * day, failCount = 0),
            CachedEndpoint("http://d", "wan", lastOkAt = now - 29 * day, failCount = 1),
            CachedEndpoint("http://e", "lan", lastOkAt = 0, failCount = 0),
        )
        val kept = RouteSelector.prune(entries, now).map { it.url }
        assertEquals(listOf("http://a", "http://d", "http://e"), kept)
    }

    @Test
    fun median_oddAndEven() {
        assertEquals(20.0, RouteSelector.median(listOf(30.0, 10.0, 20.0)), 1e-9)
        assertEquals(15.0, RouteSelector.median(listOf(10.0, 20.0)), 1e-9)
        assertEquals(0.0, RouteSelector.median(emptyList()), 1e-9)
    }

    @Test
    fun guessKind_privateVsPublic() {
        assertEquals("lan", QnRouter.guessKind("http://192.168.5.6:58300"))
        assertEquals("lan", QnRouter.guessKind("http://10.0.0.2:58300"))
        assertEquals("lan", QnRouter.guessKind("http://nas:58300"))
        assertEquals("wan", QnRouter.guessKind("https://nas.zhutihome.cn:58300"))
        assertTrue(RouteSelector.isIpv6("http://[2409:8a00::1]:58300"))
    }
}
