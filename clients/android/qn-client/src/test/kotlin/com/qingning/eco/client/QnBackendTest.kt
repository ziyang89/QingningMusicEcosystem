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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

/** QnBackend 对接青柠服务端 `/api/v1`：登录、曲库、搜索（拼音 q 透传）、歌词、收藏、历史、错误映射、失败重选重试 */
class QnBackendTest {

    private lateinit var server: MockWebServer
    private val sid = "0123456789abcdef0123456789abcdef"

    private val trackJson = """
        {"id":"t1","title":"晴天","artist":"周杰伦","album":"叶惠美","albumId":"al1","durationMs":6000,
         "format":"ALAC","codec":"alac","genre":"华语流行","bitrateBps":900000,"sampleRateHz":44100,
         "channels":2,"bitDepth":16,"sizeBytes":123456,"coverId":"c1","coverUri":"/api/v1/cover/c1?size=480",
         "streamUri":"/api/v1/stream/t1","isFavorite":true,"trackNo":3,"year":2003,"createdAt":1797751975}
    """.trimIndent()

    private fun ok(data: String) = """{"code":0,"msg":"ok","data":$data}"""

    private fun url() = server.url("/").toString().trimEnd('/')

    @Before
    fun setUp() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                return when {
                    path.startsWith("/api/v1/auth/login") -> MockResponse().setBody(
                        ok("""{"token":"tok123","user":{"id":"u1","username":"admin","isAdmin":true,"isOwner":true}}"""),
                    )
                    path.startsWith("/api/v1/ping") -> MockResponse().setBody("""{"ok":true,"serverId":"$sid","ts":1}""")
                    path.startsWith("/api/v1/network") -> MockResponse().setBody(
                        ok("""{"serverId":"$sid","name":"测试NAS","version":"0.3.6","protocol":1,"tls":false,"port":58300,"discoverPort":58309,""" +
                            """"endpoints":[{"id":"lan:1","kind":"lan","url":"${url()}","label":"局域网"}]}"""),
                    )
                    path.startsWith("/api/v1/tracks?") -> MockResponse().setBody(ok("""{"total":1,"page":1,"size":500,"list":[$trackJson]}"""))
                    path.startsWith("/api/v1/search") -> MockResponse().setBody(
                        ok("""{"tracks":[$trackJson],"albums":[{"id":"al1","name":"叶惠美","artist":"周杰伦","artistId":"a1","year":2003,"coverId":"c9","coverUri":"/api/v1/cover/c9?size=480","trackCount":10,"durationMs":400000}],""" +
                            """"artists":[{"id":"a1","name":"周杰伦","trackCount":100,"albumCount":14,"avatarId":"av1","avatarUri":"/api/v1/cover/av1?size=480"}],""" +
                            """"total":{"tracks":1,"albums":1,"artists":1}}"""),
                    )
                    path.startsWith("/api/v1/lyrics/empty") -> MockResponse().setBody(ok("""{"content":"","source":""}"""))
                    path.startsWith("/api/v1/lyrics/") -> MockResponse().setBody(ok("""{"content":"[00:00.00]晴天 - 周杰伦\n[00:01.00]故事的小黄花","source":"local"}"""))
                    path == "/api/v1/tracks/t1/enrich" -> MockResponse().setBody(
                        ok("""{"coverAdded":true,"lyricAdded":false,"coverId":"c1","coverUri":"/api/v1/cover/c1?size=480","hasLyric":true}"""),
                    )
                    path == "/api/v1/tracks/t2/enrich" -> MockResponse().setBody(
                        ok("""{"coverAdded":false,"lyricAdded":false,"coverId":null,"coverUri":null,"hasLyric":false}"""),
                    )
                    path.startsWith("/api/v1/favorites?") -> MockResponse().setBody(ok("""{"total":2,"page":1,"size":500,"list":[{"id":"t1"},{"id":"t2"}]}"""))
                    path.startsWith("/api/v1/favorites/") -> when {
                        path.endsWith("/e401") -> MockResponse().setResponseCode(401).setBody("""{"code":40100,"msg":"登录已失效，请重新登录","data":null}""")
                        path.endsWith("/e409") -> MockResponse().setResponseCode(409).setBody("""{"code":40900,"msg":"小爱音箱正由「小明」推送中","data":null}""")
                        path.endsWith("/e429") -> MockResponse().setResponseCode(429).setBody("""{"code":42900,"msg":"登录尝试过于频繁，请 30 秒后再试","data":null}""")
                        path.endsWith("/e501") -> MockResponse().setResponseCode(501).setBody("""{"code":50100,"msg":"服务端未启用转码","data":null}""")
                        path.endsWith("/e503") -> MockResponse().setResponseCode(503).setBody("""{"code":50300,"msg":"转码任务繁忙，请稍后重试","data":null}""")
                        path.endsWith("/e502") -> MockResponse().setResponseCode(502).setBody("""{"code":50200,"msg":"小米云端异常","data":null}""")
                        path.endsWith("/e400") -> MockResponse().setResponseCode(400).setBody("""{"code":40000,"msg":"参数错误","data":null}""")
                        path.endsWith("/e500") -> MockResponse().setResponseCode(500).setBody("<html>oops</html>")
                        else -> MockResponse().setBody(ok("""{"ok":true}"""))
                    }
                    path.startsWith("/api/v1/cast/status") -> MockResponse().setBody(
                        ok("""{"configured":true,"loggedIn":true,"loginMode":"qr","account":"138****00","deviceId":"d1","deviceName":"客厅小爱","deviceModel":"L17A","volumeFloor":1,"castBaseOverride":"","castBase":"http://192.168.5.6:58300","lastCast":null,"status":null,"castLock":{"busy":false,"mine":false,"name":"","sinceMs":0,"canForce":false}}"""),
                    )
                    path.startsWith("/api/v1/cast/live") -> MockResponse().setBody(
                        ok("""{"status":{"status":1,"playing":true,"volume":30,"audioId":"a1","isOurs":true,"positionMs":1500,"durationMs":6000},"lastCast":{"trackId":"t1","title":"晴天","artist":"周杰伦","format":"flac","token":"casttok","url":"http://h/api/v1/cast/audio/casttok","startedAt":1797860000000,"durationMs":6000}}"""),
                    )
                    path.startsWith("/api/v1/cast/play") -> {
                        val body = request.body.clone().readUtf8()
                        if (body.contains("t-busy")) {
                            MockResponse().setResponseCode(409).setBody("""{"code":40900,"msg":"小爱音箱正由「小明」推送中，等对方结束推送后再试","data":null}""")
                        } else {
                            MockResponse().setBody(
                                ok("""{"ok":true,"url":"http://h/api/v1/cast/audio/casttok","format":"flac","transcode":true,"deviceName":"客厅小爱","lastCast":{"trackId":"t1","title":"晴天","artist":"周杰伦","format":"flac","token":"casttok","url":"http://h/api/v1/cast/audio/casttok","startedAt":1797860000000,"durationMs":6000},"status":{"status":1,"playing":true,"volume":30,"audioId":"a1","isOurs":true,"positionMs":0,"durationMs":6000}}"""),
                            )
                        }
                    }
                    path.startsWith("/api/v1/cast/volume") -> {
                        // 请求体必须带 volume（0–100 整数），否则 400：用来验证客户端钳制与字段名
                        val body = request.body.clone().readUtf8()
                        val v = Regex("\"volume\"\\s*:\\s*(\\d+)").find(body)?.groupValues?.get(1)?.toIntOrNull()
                        if (v == null || v !in 0..100) {
                            MockResponse().setResponseCode(400).setBody("""{"code":40000,"msg":"volume 需在 0–100","data":null}""")
                        } else {
                            MockResponse().setBody(ok("""{"volume":$v}"""))
                        }
                    }
                    path.startsWith("/api/v1/cast/pause") || path.startsWith("/api/v1/cast/resume") || path.startsWith("/api/v1/cast/stop") -> MockResponse().setBody(
                        ok("""{"status":{"status":2,"playing":false,"volume":30,"audioId":"","isOurs":true,"positionMs":2500,"durationMs":6000}}"""),
                    )
                    // ---- 歌单 / 播放进度 / 自助改密（0.3.10）
                    path == "/api/v1/playlists" && request.method == "GET" -> MockResponse().setBody(
                        ok("""{"total":1,"list":[{"id":"pl1","name":"通勤","description":"早上听","trackCount":2,"coverTrackId":"t1","coverUri":"/api/v1/cover/c1?size=320","createdAt":100,"updatedAt":200}]}"""),
                    )
                    path == "/api/v1/playlists" && request.method == "POST" -> {
                        val body = request.body.clone().readUtf8()
                        if (!body.contains("\"name\":\"新歌单\"")) {
                            MockResponse().setResponseCode(400).setBody("""{"code":40000,"msg":"歌单名称不能为空","data":null}""")
                        } else {
                            MockResponse().setBody(ok("""{"id":"pl2","name":"新歌单","description":"","trackCount":0,"coverTrackId":null,"coverUri":null,"createdAt":300,"updatedAt":300}"""))
                        }
                    }
                    path == "/api/v1/playlists/pl1" && request.method == "GET" -> MockResponse().setBody(
                        ok("""{"id":"pl1","name":"通勤","description":"早上听","trackCount":1,"coverTrackId":"t1","coverUri":"/api/v1/cover/c1?size=320","createdAt":100,"updatedAt":200,"tracks":[$trackJson]}"""),
                    )
                    path == "/api/v1/playlists/pl1" && request.method == "PUT" -> MockResponse().setBody(
                        ok("""{"id":"pl1","name":"通勤2","description":"改过了","trackCount":1,"coverTrackId":"t1","coverUri":"/api/v1/cover/c1?size=320","createdAt":100,"updatedAt":250}"""),
                    )
                    path == "/api/v1/playlists/pl1" && request.method == "DELETE" -> MockResponse().setBody(ok("""{"deleted":"pl1"}"""))
                    path == "/api/v1/playlists/pl1/tracks" && request.method == "POST" -> {
                        val body = request.body.clone().readUtf8()
                        val n = Regex("\"trackIds\"\\s*:\\s*\\[([^\\]]*)\\]").find(body)?.groupValues?.get(1)
                            ?.split(',')?.count { it.contains('"') && it.trim().isNotBlank() } ?: 0
                        MockResponse().setBody(ok("""{"playlist":{"id":"pl1","name":"通勤2","description":"改过了","trackCount":${2 + n}},"added":$n}"""))
                    }
                    path == "/api/v1/playlists/pl1/tracks/t1" && request.method == "DELETE" -> MockResponse().setBody(
                        ok("""{"playlist":{"id":"pl1","name":"通勤2","trackCount":0},"removed":true}"""),
                    )
                    path == "/api/v1/playlists/pl1/tracks/order" && request.method == "PUT" -> MockResponse().setBody(
                        ok("""{"id":"pl1","name":"通勤2","trackCount":1,"coverTrackId":null,"coverUri":null,"createdAt":100,"updatedAt":260}"""),
                    )
                    path == "/api/v1/me/password" && request.method == "POST" -> {
                        val body = request.body.clone().readUtf8()
                        if (body.contains("\"oldPassword\":\"oldpw\"") && body.contains("\"newPassword\":\"newpw123\"")) {
                            MockResponse().setBody(ok("""{"ok":true,"revokedSessions":2}"""))
                        } else {
                            MockResponse().setResponseCode(400).setBody("""{"code":40000,"msg":"当前密码不正确","data":null}""")
                        }
                    }
                    // ---- 扫码登录（0.3.12）
                    path == "/api/v1/auth/qr" && request.method == "POST" -> MockResponse().setBody(
                        ok("""{"code":"0123456789abcdef0123456789abcdef","qr":"qingning://login?code=0123456789abcdef0123456789abcdef","expiresAt":1798000120,"expiresIn":120,"device":"Chromium · Windows","kind":"web"}"""),
                    )
                    path == "/api/v1/auth/qr/0123456789abcdef0123456789abcdef" && request.method == "GET" -> MockResponse().setBody(
                        ok("""{"status":"approved","token":"tokQR","user":{"id":"u1","username":"admin","displayName":"admin","avatar":"","isAdmin":true,"isOwner":true},"device":"Chromium · Windows","kind":"web","expiresAt":1798000120,"expiresIn":90,"approver":{"username":"admin"}}"""),
                    )
                    path == "/api/v1/auth/qr/0123456789abcdef0123456789abcdef/scan" && request.method == "POST" -> MockResponse().setBody(
                        ok("""{"status":"scanned","kind":"web","device":"Chromium · Windows","ip":"192.168.5.17","expiresAt":1798000120,"expiresIn":100,"approver":{"username":"admin"}}"""),
                    )
                    path == "/api/v1/auth/qr/0123456789abcdef0123456789abcdef/approve" && request.method == "POST" -> MockResponse().setBody(
                        ok("""{"status":"approved","device":"Chromium · Windows","kind":"web"}"""),
                    )
                    path == "/api/v1/auth/qr/0123456789abcdef0123456789abcdef/deny" && request.method == "POST" -> MockResponse().setBody(
                        ok("""{"status":"denied"}"""),
                    )
                    path == "/api/v1/auth/qr/0123456789abcdef0123456789abcdef" && request.method == "DELETE" -> MockResponse().setBody(
                        ok("""{"revoked":true}"""),
                    )
                    path == "/api/v1/auth/qr/ffffffffffffffffffffffffffffffff/scan" && request.method == "POST" -> MockResponse().setResponseCode(404).setBody(
                        """{"code":40400,"msg":"二维码已失效，请刷新后重新扫码","data":null}""",
                    )
                    path.startsWith("/api/v1/history") -> MockResponse().setBody(ok("""{"list":[$trackJson]}"""))
                    path.startsWith("/api/v1/artists") -> MockResponse().setBody(ok("""[{"id":"a1","name":"周杰伦","trackCount":100,"albumCount":14,"avatarId":"av1"}]"""))
                    path.startsWith("/api/v1/albums") -> MockResponse().setBody(ok("""{"total":1,"page":1,"size":100,"list":[{"id":"al1","name":"叶惠美","artist":"周杰伦","year":2003,"trackCount":10,"durationMs":400000}]}"""))
                    else -> MockResponse().setResponseCode(404).setBody("""{"code":40400,"msg":"不存在","data":null}""")
                }
            }
        }
        server.start()
    }

    @After
    fun tearDown() {
        runCatching { server.shutdown() }
    }

    private fun newBackend(): QnBackend = QnBackend(
        QnRouter(store = InMemoryEndpointStore(), discoverFn = { _, _ -> emptyList() }, refineProbes = 0),
    )

    @Test
    fun login_storesTokenAndPicksEndpoint() = runBlocking {
        val b = newBackend()
        b.configure(url(), null)
        val token = b.login("admin", "pw", "dev1")
        assertEquals("tok123", token)
        assertEquals("tok123", b.token)
        assertTrue(b.isReady)
        assertEquals(sid, b.serverId)
        assertEquals("测试NAS", b.serverName)
        assertEquals(url(), b.host)
        // 登录请求体带 username/password/deviceId
        val loginReq = (0 until server.requestCount).map { server.takeRequest() }.first { it.path.orEmpty().startsWith("/api/v1/auth/login") }
        val body = loginReq.body.readUtf8()
        assertTrue(body.contains("\"username\":\"admin\""))
        assertTrue(body.contains("\"deviceId\":\"dev1\""))
    }

    @Test
    fun tracks_parsesFieldsAndUsesVirtualMediaHost() = runBlocking {
        val b = newBackend()
        b.restoreSession(sid, "NAS", listOf(Endpoint("lan:1", "lan", url())), url(), "tok123")
        val list = b.tracks(1, 500)
        assertEquals(1, list.size)
        val t = list[0]
        assertEquals("t1", t.id)
        assertEquals("晴天", t.title)
        assertEquals("周杰伦", t.artist)
        assertEquals("叶惠美", t.album)
        assertEquals("al1", t.albumId)
        assertEquals("ALAC 16bit", t.format)
        assertEquals("alac", t.codec)
        assertEquals(16, t.bitDepth)
        assertEquals(44100, t.sampleRateHz)
        assertEquals("华语流行", t.genre)
        assertEquals(paletteOf("t1"), t.palette)
        assertEquals(3, t.trackNo)
        assertEquals(2003, t.year)
        assertEquals(1797751975L, t.createdAt)
        assertTrue(t.isFavorite)
        // 媒体地址统一走虚拟域名（选路切换端点后无需重建 Track）
        assertEquals("http://$MEDIA_HOST/api/v1/stream/t1", t.streamUri)
        assertEquals("http://$MEDIA_HOST/api/v1/cover/c1?size=480", t.coverUri)
        val req = (0 until server.requestCount).map { server.takeRequest() }.first { it.path.orEmpty().startsWith("/api/v1/tracks?") }
        assertEquals("Bearer tok123", req.getHeader("Authorization"))
        assertTrue(req.path.orEmpty().contains("page=1&size=500"))
    }

    @Test
    fun tracksPage_passesKeywordQuery() = runBlocking {
        val b = newBackend()
        b.restoreSession(sid, "NAS", listOf(Endpoint("lan:1", "lan", url())), url(), "tok123")
        val page = b.tracksPage(page = 1, size = 100, query = "zjl")
        assertEquals(1, page.total)
        assertEquals(1, page.list.size)
        val req = (0 until server.requestCount).map { server.takeRequest() }.first { it.path.orEmpty().startsWith("/api/v1/tracks?") }
        assertEquals("zjl", req.requestUrl?.queryParameter("q"))
    }

    @Test
    fun search_passesTypePagingAndParsesAllSections() = runBlocking {
        val b = newBackend()
        b.restoreSession(sid, "NAS", listOf(Endpoint("lan:1", "lan", url())), url(), "tok123")
        val res = b.search("zjl", type = "tracks", page = 1, size = 20)
        assertEquals(1, res.tracks.size)
        assertEquals("晴天", res.tracks[0].title)
        assertEquals(1, res.albums.size)
        assertEquals("叶惠美", res.albums[0].name)
        assertEquals("http://$MEDIA_HOST/api/v1/cover/c9?size=480", res.albums[0].coverUri)
        assertEquals(1, res.artists.size)
        assertEquals("周杰伦", res.artists[0].name)
        assertEquals("http://$MEDIA_HOST/api/v1/cover/av1?size=480", res.artists[0].avatarUri)
        assertEquals(SearchTotal(1, 1, 1), res.total)
        val req = (0 until server.requestCount).map { server.takeRequest() }.first { it.path.orEmpty().startsWith("/api/v1/search") }
        assertEquals("zjl", req.requestUrl?.queryParameter("q"))
        assertEquals("tracks", req.requestUrl?.queryParameter("type"))
        assertEquals("1", req.requestUrl?.queryParameter("page"))
        assertEquals("20", req.requestUrl?.queryParameter("size"))
        // 空关键词不发请求
        assertEquals(SearchResult(), b.search("  "))
    }

    @Test
    fun lyric_favoritesHistoryArtistsAlbums() = runBlocking {
        val b = newBackend()
        b.restoreSession(sid, "NAS", listOf(Endpoint("lan:1", "lan", url())), url(), "tok123")
        val lrc = b.lyric("t1")
        assertNotNull(lrc)
        assertTrue(lrc!!.contains("故事的小黄花"))
        assertNull(b.lyric("empty"))
        assertEquals(setOf("t1", "t2"), b.favoriteIds())
        assertTrue(b.setFavorite("t1", true))
        assertTrue(b.setFavorite("t1", false))
        assertEquals(1, b.playHistory(200).size)
        assertEquals(1, b.artists().size)
        assertEquals(1, b.albums().size)
    }

    @Test
    fun enrichTrackParsesCoverAndEmptyResult() = runBlocking {
        val b = newBackend()
        b.restoreSession(sid, "NAS", listOf(Endpoint("lan:1", "lan", url())), url(), "tok123")
        val r = b.enrichTrack("t1")
        assertTrue(r.coverAdded)
        assertFalse(r.lyricAdded)
        assertTrue(r.hasLyric)
        assertEquals("c1", r.coverId)
        assertEquals("http://$MEDIA_HOST/api/v1/cover/c1?size=480", r.coverUri)
        val empty = b.enrichTrack("t2")
        assertFalse(empty.coverAdded)
        assertNull(empty.coverId)
        assertNull(empty.coverUri)
        assertFalse(empty.hasLyric)
    }

    @Test
    fun errorCodesMapToKinds() = runBlocking {
        val b = newBackend()
        b.restoreSession(sid, "NAS", listOf(Endpoint("lan:1", "lan", url())), url(), "tok123")
        val cases = mapOf(
            "e401" to (ErrorKind.Unauthorized to "登录已失效，请重新登录"),
            "e409" to (ErrorKind.Conflict to "小爱音箱正由「小明」推送中"),
            "e429" to (ErrorKind.RateLimited to "登录尝试过于频繁，请 30 秒后再试"),
            "e501" to (ErrorKind.TranscodeDisabled to "服务端未启用转码"),
            "e503" to (ErrorKind.Busy to "转码任务繁忙，请稍后重试"),
            "e502" to (ErrorKind.Upstream to "小米云端异常"),
            "e400" to (ErrorKind.BadRequest to "参数错误"),
            "e500" to (ErrorKind.Server to "响应解析失败（HTTP 500）"),
        )
        for ((id, expect) in cases) {
            try {
                b.setFavorite(id, true)
                fail("$id 应抛 QnException")
            } catch (e: QnException) {
                assertEquals("$id kind", expect.first, e.kind)
                assertEquals("$id msg", expect.second, e.message)
            }
        }
    }

    @Test
    fun transcodeTierAndUrls() = runBlocking {
        val b = newBackend()
        assertEquals("http://$MEDIA_HOST/api/v1/transcode/t1?codec=mp3&bitrate=320", b.transcodePlayUrl("t1"))
        assertEquals("http://$MEDIA_HOST/api/v1/transcode/t1?codec=flac&bitrate=0", b.prepareTranscode("t1", "flac", 0))
        assertEquals("http://$MEDIA_HOST/api/v1/transcode/t1?codec=mp3&bitrate=128", b.prepareTranscode("t1", "mp3", 128))
        assertEquals("http://$MEDIA_HOST/api/v1/transcode/t2?codec=mp3&bitrate=320", b.prepareTranscode("t2", "wma", 999))
        assertTrue(b.transcodeQuit("t1"))
        assertEquals("http://$MEDIA_HOST/api/v1/transcode/t1?codec=mp3&bitrate=320", b.transcodePlayUrl("t1"))
        assertNull(b.transcodePlayUrl(""))
    }

    @Test
    fun mediaUrlsAndCoverHelpers() {
        val b = newBackend()
        assertEquals("http://$MEDIA_HOST/api/v1/stream/abc", b.streamUrl("abc"))
        assertEquals("http://$MEDIA_HOST/api/v1/cover/c1?size=480", b.coverUrl("c1", 480))
        assertNull(b.coverUrl("", 480))
        assertNull(b.coverUrl("null", 480))
    }

    @Test
    fun hostNormalization() {
        assertEquals("http://192.168.5.6:58300", QnBackend.candidateBase("192.168.5.6"))
        assertEquals("https://nas.zhutihome.cn:58300", QnBackend.candidateBase("https://nas.zhutihome.cn/"))
        assertEquals("http://nas.lan:58301", QnBackend.candidateBase("nas.lan:58301"))
        assertEquals("", QnBackend.candidateBase("  "))
    }

    @Test
    fun getRequest_repicksAndRetriesOnceWhenEndpointDies() = runBlocking {
        val dead = MockWebServer().apply { start() }
        val deadUrl = dead.url("/").toString().trimEnd('/')
        dead.shutdown()
        val goodUrl = url()

        val router = QnRouter(store = InMemoryEndpointStore(), discoverFn = { _, _ -> emptyList() }, refineProbes = 0)
        val b = QnBackend(router)
        val epDead = Endpoint("lan:dead", "lan", deadUrl)
        val epGood = Endpoint("lan:good", "lan", goodUrl)
        b.restoreSession(sid, "NAS", listOf(epDead, epGood), epDead.url, "tok123")

        val list = b.tracks(1, 500)
        assertEquals(1, list.size)
        // 端点已从死地址切到可用地址
        assertEquals(goodUrl, b.host)
        assertEquals(epGood.url, router.current?.url)
        // 死端点记了一次失败
        assertTrue(router.cachedEndpoints().firstOrNull { it.url == deadUrl }?.failCount ?: 0 >= 1)
    }

    @Test
    fun networkChanged_refreshesAndPersists() = runBlocking {
        var persisted = 0
        val router = QnRouter(
            store = InMemoryEndpointStore(),
            discoverFn = { _, _ -> emptyList() },
            refineProbes = 0,
            onPersist = { persisted++ },
        )
        val b = QnBackend(router)
        b.restoreSession(sid, "NAS", listOf(Endpoint("lan:1", "lan", url())), url(), "tok123")
        b.onNetworkChanged()
        assertTrue(persisted > 0)
        assertFalse(b.endpoints.isEmpty())
    }

    @Test
    fun cast_statusLivePushAndControl() = runBlocking {
        val b = newBackend()
        b.restoreSession(sid, "NAS", listOf(Endpoint("lan:1", "lan", url())), url(), "tok123")
        // 快照：账号已登录、已选音箱、未被占用
        val st = b.castStatus()
        assertTrue(st.loggedIn)
        assertEquals("客厅小爱", st.deviceName)
        assertEquals("L17A", st.deviceModel)
        assertFalse(st.castLock.busy)
        // 实时探测：在播我们推的流，带 lastCast
        val live = b.castLive()
        assertTrue(live.status.playing && live.status.isOurs)
        assertEquals(1500L, live.status.positionMs)
        assertEquals("casttok", live.lastCast?.token)
        // 推送：返回 lastCast / transcode / deviceName
        val push = b.castPlay("t1")
        assertTrue(push.ok)
        assertTrue(push.transcode)
        assertEquals("flac", push.format)
        assertEquals("客厅小爱", push.deviceName)
        assertEquals("casttok", push.lastCast?.token)
        // 被其他用户占用：409 → Conflict，消息原样带回
        try {
            b.castPlay("t-busy")
            fail("应当抛出冲突")
        } catch (e: QnException) {
            assertEquals(ErrorKind.Conflict, e.kind)
            assertEquals(409, e.httpStatus)
            assertTrue(e.message.orEmpty().contains("小明"))
        }
        // 暂停 / 继续 / 停止
        assertEquals(2, b.castPause().status)
        assertEquals(2, b.castResume().status)
        assertEquals(2, b.castStop().status)
        // 音量：0–100 钳制后提交，返回服务端确认值（mock 对越界/缺字段回 400）
        assertEquals(45, b.castVolume(45))
        assertEquals(100, b.castVolume(150))
        assertEquals(0, b.castVolume(-3))
        val paths = (0 until server.requestCount).map { server.takeRequest().path.orEmpty() }
        assertTrue(paths.any { it.startsWith("/api/v1/cast/pause") })
        assertTrue(paths.any { it.startsWith("/api/v1/cast/resume") })
        assertTrue(paths.any { it.startsWith("/api/v1/cast/stop") })
        assertEquals(3, paths.count { it.startsWith("/api/v1/cast/volume") })
    }

    @Test
    fun login_afterServerChanged_keepsNewToken() = runBlocking {
        // 之前连的是另一台服务端（旧 serverId）：本次登录时 /network 返回新 serverId 会触发 onServerChanged（清旧 token），
        // 新 token 必须在刷新网络之后写入，才不会被误清
        lateinit var qn: QnBackend
        val router = QnRouter(
            store = InMemoryEndpointStore(),
            discoverFn = { _, _ -> emptyList() },
            refineProbes = 0,
            onServerChanged = { qn.clearToken() },
        )
        qn = QnBackend(router)
        router.restore("old-server-id", "旧NAS", listOf(Endpoint("lan:old", "lan", url())), url())
        qn.configure(url(), null)
        qn.clearToken()
        val token = qn.login("admin", "pw", "dev1")
        assertEquals("tok123", token)
        assertEquals(sid, qn.serverId)
        assertTrue("新 token 不应被 onServerChanged 误清", qn.isReady)
        assertEquals(1, qn.tracks(1, 10).size)
    }

    @Test
    fun playlists_and_changePassword() = runBlocking {
        val b = newBackend()
        b.restoreSession(sid, "NAS", listOf(Endpoint("lan:1", "lan", url())), url(), "tok123")
        // 歌单列表 / 详情
        val ls = b.playlists()
        assertEquals(1, ls.size)
        assertEquals("通勤", ls[0].name)
        assertEquals(2, ls[0].trackCount)
        assertEquals("t1", ls[0].coverTrackId)
        assertEquals("http://$MEDIA_HOST/api/v1/cover/c1?size=320", ls[0].coverUri)
        val det = b.playlist("pl1")
        assertEquals("pl1", det.id)
        assertEquals("早上听", det.description)
        assertEquals(1, det.tracks.size)
        assertEquals("晴天", det.tracks[0].title)
        // 创建（成功 + 校验失败映射 BadRequest）
        val np = b.createPlaylist("新歌单")
        assertEquals("pl2", np.id)
        assertEquals(0, np.trackCount)
        try {
            b.createPlaylist("")
            fail("空名称应被服务端拒绝")
        } catch (e: QnException) {
            assertEquals(ErrorKind.BadRequest, e.kind)
            assertTrue(e.message.orEmpty().contains("名称"))
        }
        // 改名 / 加歌 / 移出 / 重排 / 删除
        assertEquals("通勤2", b.updatePlaylist("pl1", name = "通勤2", description = "改过了").name)
        assertEquals(2, b.addPlaylistTracks("pl1", listOf("t2", "t3")))
        assertEquals(0, b.addPlaylistTracks("pl1", emptyList()))
        assertTrue(b.removePlaylistTrack("pl1", "t1"))
        assertEquals("pl1", b.reorderPlaylistTracks("pl1", listOf("t3", "t2")).id)
        b.deletePlaylist("pl1")
        // 自助改密：成功返回被踢会话数；旧密码错映射 400 并带回服务端消息
        assertEquals(2, b.changePassword("oldpw", "newpw123"))
        try {
            b.changePassword("wrong", "newpw123")
            fail("旧密码错应 400")
        } catch (e: QnException) {
            assertEquals(ErrorKind.BadRequest, e.kind)
            assertTrue(e.message.orEmpty().contains("当前密码"))
        }
        // 请求方法与路径核对
        val reqs = (0 until server.requestCount).map { server.takeRequest() }
        assertTrue(reqs.any { it.method == "DELETE" && it.path == "/api/v1/playlists/pl1/tracks/t1" })
        assertTrue(reqs.any { it.method == "PUT" && it.path == "/api/v1/playlists/pl1/tracks/order" })
    }

    @Test
    fun qrLogin_createPollScanApproveDeny() = runBlocking {
        val b = newBackend()
        b.restoreSession(sid, "NAS", listOf(Endpoint("lan:1", "lan", url())), url(), "tok123")
        val code = "0123456789abcdef0123456789abcdef"
        // 生成 / 轮询
        val c = b.qrLoginCreate("web")
        assertEquals(code, c.code)
        assertEquals("qingning://login?code=$code", c.qr)
        assertEquals(120, c.expiresIn)
        assertEquals("Chromium · Windows", c.device)
        assertEquals("web", c.kind)
        val p = b.qrLoginPoll(code)
        assertEquals("approved", p.status)
        assertEquals("tokQR", p.token)
        assertEquals("admin", p.approver?.username)
        assertEquals("admin", p.username)
        // 手机端扫码：带回发起端设备信息供确认页展示
        val sc = b.qrLoginScan(code)
        assertEquals("scanned", sc.status)
        assertEquals("Chromium · Windows", sc.device)
        assertEquals("192.168.5.17", sc.ip)
        assertEquals("web", sc.kind)
        assertEquals(100, sc.expiresIn)
        assertEquals("admin", sc.approver?.username)
        // 确认 / 拒绝
        val ap = b.qrLoginApprove(code)
        assertEquals("approved", ap.status)
        assertEquals("Chromium · Windows", ap.device)
        val dn = b.qrLoginDeny(code)
        assertEquals("denied", dn.status)
        // 失效登录码：404 映射为 NotFound 并带回服务端文案
        try {
            b.qrLoginScan("ffffffffffffffffffffffffffffffff")
            fail("失效登录码应抛 QnException")
        } catch (e: QnException) {
            assertEquals(ErrorKind.NotFound, e.kind)
            assertTrue(e.message.orEmpty().contains("失效"))
        }
        // 发起端撤销
        assertTrue(b.qrLoginRevoke(code))
        // 请求方法 / 路径 / 请求体核对
        val reqs = (0 until server.requestCount).map { server.takeRequest() }
        val create = reqs.first { it.method == "POST" && it.path == "/api/v1/auth/qr" }
        assertTrue(create.body.readUtf8().contains("\"kind\":\"web\""))
        assertTrue(reqs.any { it.method == "GET" && it.path == "/api/v1/auth/qr/$code" })
        assertTrue(reqs.any { it.method == "POST" && it.path == "/api/v1/auth/qr/$code/scan" })
        assertTrue(reqs.any { it.method == "POST" && it.path == "/api/v1/auth/qr/$code/approve" })
        assertTrue(reqs.any { it.method == "POST" && it.path == "/api/v1/auth/qr/$code/deny" })
        assertTrue(reqs.any { it.method == "DELETE" && it.path == "/api/v1/auth/qr/$code" })
    }

    @Test
    fun loginWithToken_adoptsSessionLikePasswordLogin() = runBlocking {
        val b = newBackend()
        // 发起端（TV / 平板 / 车机）只有服务端地址，没有密码：configure 后由 loginWithToken 接管会话
        b.configure(url(), null)
        assertFalse(b.isReady)
        val tok = b.loginWithToken(url(), "tokQR")
        assertEquals("tokQR", tok)
        assertEquals("tokQR", b.token)
        assertTrue(b.isReady)
        assertEquals(sid, b.serverId)
        assertEquals("测试NAS", b.serverName)
        assertEquals(url(), b.host)
        // 首次业务请求带上扫码换来的 Bearer token
        val tracks = b.tracks(1, 500)
        assertEquals(1, tracks.size)
        val reqs = (0 until server.requestCount).map { server.takeRequest() }
        assertTrue(reqs.any { it.path.orEmpty().startsWith("/api/v1/network") })
        assertTrue(reqs.any { it.path.orEmpty().startsWith("/api/v1/ping") })
        val tracksReq = reqs.first { it.path.orEmpty().startsWith("/api/v1/tracks?") }
        assertEquals("Bearer tokQR", tracksReq.getHeader("Authorization"))
        // 参数校验：空 token / 空地址直接报错，不发请求
        try {
            b.loginWithToken(url(), "")
            fail("空 token 应抛异常")
        } catch (e: QnException) {
            assertEquals(ErrorKind.BadRequest, e.kind)
        }
        try {
            b.loginWithToken("", "tokQR")
            fail("空地址应抛异常")
        } catch (e: QnException) {
            assertEquals(ErrorKind.BadRequest, e.kind)
        }
    }
}
