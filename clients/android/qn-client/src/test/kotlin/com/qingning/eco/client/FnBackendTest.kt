package com.qingning.eco.client

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** FnBackend：飞牛 NAS（trim_music）接口移植回归 */
class FnBackendTest {

    private lateinit var server: MockWebServer

    private val trackJson = """
        {"guid":"g1","title":"这些那些","artists":[{"name":"林忆莲"}],"album":{"guid":"al1","name":"Love, Sandy","coverId":"c2"},
         "duration":6000,"coverId":null,
         "audioSpec":{"codec":"flac","bitDepth":16,"bitrate":900000,"sampleRate":44100,"channel":2,"size":1234},
         "genres":[{"name":"国语流行"}]}
    """.trimIndent()

    private fun url() = server.url("/").toString().trimEnd('/')

    @Before
    fun setUp() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                return when {
                    path.startsWith("/music/api/v1/user/password-login") ->
                        MockResponse().setBody("""{"code":0,"data":{"userToken":"fntok"}}""")
                    path.startsWith("/music/api/v1/track/list") ->
                        MockResponse().setBody("""{"code":0,"data":{"total":1,"list":[$trackJson]}}""")
                    path.startsWith("/music/api/v1/play-history/list") ->
                        MockResponse().setBody("""{"code":0,"data":{"list":[$trackJson]}}""")
                    path.startsWith("/music/api/v1/lyric/list") ->
                        MockResponse().setBody("""{"code":0,"data":{"list":[{"source":0,"content":"bad"},{"source":1,"content":"[00:00.00]好歌词"}]}}""")
                    path.startsWith("/music/api/v1/favorite-track/list") ->
                        MockResponse().setBody("""{"code":0,"data":{"total":1,"list":[{"guid":"g1"}]}}""")
                    path.startsWith("/music/api/v1/favorite-track/") ->
                        MockResponse().setBody("""{"code":0,"data":{}}""")
                    path.startsWith("/music/api/v1/track/transcode/heartbeat") ->
                        MockResponse().setBody("""{"code":0,"data":{"status":"ok"}}""")
                    path.startsWith("/music/api/v1/track/transcode/quit") ->
                        MockResponse().setBody("""{"code":0,"data":{}}""")
                    path.startsWith("/music/api/v1/track/transcode") ->
                        MockResponse().setBody("""{"code":0,"data":{"status":"success"}}""")
                    else -> MockResponse().setResponseCode(404).setBody("""{"code":100002,"msg":"not found"}""")
                }
            }
        }
        server.start()
    }

    @After
    fun tearDown() {
        runCatching { server.shutdown() }
    }

    private fun requests(): List<RecordedRequest> = (0 until server.requestCount).map { server.takeRequest() }

    @Test
    fun hostNormalizationAndSha256() {
        assertEquals("https://192.168.5.6:5667", FnBackend.normalizeHostInput("192.168.5.6"))
        assertEquals("https://nas.lan:5667", FnBackend.normalizeHostInput("nas.lan/"))
        assertEquals("http://nas.lan:8080", FnBackend.normalizeHostInput("http://nas.lan:8080"))
        assertEquals("", FnBackend.normalizeHostInput("  "))
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", FnBackend.sha256("abc"))
    }

    @Test
    fun login_hashesPasswordAndStoresToken() = runBlocking {
        val b = FnBackend()
        b.configure(url(), null)
        val token = b.login("admin", "pw", "dev1")
        assertEquals("fntok", token)
        assertTrue(b.isReady)
        val req = requests().first { it.path.orEmpty().contains("password-login") }
        val body = req.body.readUtf8()
        assertTrue(body.contains("\"password\":\"${FnBackend.sha256("pw")}\""))
        assertTrue(body.contains("\"username\":\"admin\""))
        assertTrue(body.contains("\"deviceId\":\"dev1\""))
    }

    @Test
    fun tracks_parseAndCookieAuth() = runBlocking {
        val b = FnBackend()
        b.configure(url(), "fntok")
        val list = b.tracks(1, 500)
        assertEquals(1, list.size)
        val t = list[0]
        assertEquals("g1", t.id)
        assertEquals("这些那些", t.title)
        assertEquals("林忆莲", t.artist)
        assertEquals("Love, Sandy", t.album)
        assertEquals("al1", t.albumId)
        assertEquals(6000L, t.durationMs)
        assertEquals("FLAC 16bit", t.format)
        assertEquals("flac", t.codec)
        assertEquals(16, t.bitDepth)
        assertEquals("国语流行", t.genre)
        assertEquals("${url()}/music/api/v1/static/cover?coverId=c2&size=320", t.coverUri)
        assertEquals("${url()}/music/api/v1/track/stream?guid=g1", t.streamUri)
        val req = requests().first { it.path.orEmpty().startsWith("/music/api/v1/track/list") }
        assertEquals("music-token=fntok", req.getHeader("Cookie"))
    }

    @Test
    fun lyric_picksSource1() = runBlocking {
        val b = FnBackend()
        b.configure(url(), "fntok")
        assertEquals("[00:00.00]好歌词", b.lyric("g1"))
    }

    @Test
    fun favoritesAndHistory() = runBlocking {
        val b = FnBackend()
        b.configure(url(), "fntok")
        assertEquals(setOf("g1"), b.favoriteIds())
        assertTrue(b.setFavorite("g1", true))
        assertTrue(b.setFavorite("g1", false))
        assertEquals(1, b.playHistory(200).size)
        val reqs = requests()
        assertTrue(reqs.any { it.path.orEmpty().startsWith("/music/api/v1/favorite-track/create") && it.body.readUtf8().contains("\"trackGUID\":\"g1\"") })
        assertTrue(reqs.any { it.path.orEmpty().startsWith("/music/api/v1/favorite-track/delete") })
    }

    @Test
    fun hlsTranscodeFlow() = runBlocking {
        val b = FnBackend()
        b.configure(url(), "fntok")
        assertTrue(b.transcodeHls)
        val play = b.prepareTranscode("g1", "mp3", 192)
        assertEquals("${url()}/music/api/v1/track/hls/g1/preset.m3u8", play)
        assertTrue(b.transcodeHeartbeat("g1"))
        assertTrue(b.transcodeQuit("g1"))
        val req = requests().first { it.path.orEmpty() == "/music/api/v1/track/transcode" }
        val body = req.body.readUtf8()
        assertTrue(body.contains("\"codec\":\"mp3\""))
        assertTrue(body.contains("\"bitrate\":192"))
    }

    @Test
    fun search_filtersLocallyAsFallback() = runBlocking {
        val b = FnBackend()
        b.configure(url(), "fntok")
        val res = b.search("林忆莲")
        assertEquals(1, res.tracks.size)
        assertEquals(1, res.albums.size)
        assertEquals(1, res.artists.size)
        assertEquals(SearchTotal(1, 1, 1), res.total)
        assertEquals(0, b.search("不存在的关键词").tracks.size)
        assertEquals(SearchResult(), b.search("  "))
    }

    @Test
    fun coverUrlHandlesNullString() {
        val b = FnBackend()
        b.configure("nas.lan", "fntok")
        assertEquals("https://nas.lan:5667/music/api/v1/static/cover?coverId=c1&size=480", b.coverUrl("c1", 480))
        assertNull(b.coverUrl("null", 480))
        assertNull(b.coverUrl("", 480))
    }
}
