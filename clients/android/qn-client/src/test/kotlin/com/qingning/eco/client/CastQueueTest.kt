package com.qingning.eco.client

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

/** 服务端托管流转队列 `POST /api/v1/cast/queue`：请求体、响应解析、旧服务端 404 回退边界 */
class CastQueueTest {

    private lateinit var server: MockWebServer
    private var queueResponse: MockResponse = MockResponse()

    private fun ok(data: String) = """{"code":0,"msg":"ok","data":$data}"""

    @Before
    fun setUp() {
        server = MockWebServer()
        queueResponse = MockResponse().setBody(
            ok("""{"ok":true,"url":"http://nas/cast/audio/tk2","format":"MP3","transcode":false,"deviceName":"客厅小爱","lastCast":{"trackId":"t2","token":"tk2","durationMs":5000},"queue":{"trackIds":["t1","t2","t3"],"index":1,"mode":"shuffle","userId":"u1","userName":"admin","active":true}}"""),
        )
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                return when {
                    path == "/api/v1/cast/queue" -> queueResponse
                    path == "/api/v1/cast/play" -> MockResponse().setBody(
                        ok("""{"ok":true,"url":"http://nas/cast/audio/oldtk","format":"MP3","deviceName":"客厅小爱","lastCast":{"trackId":"t2","token":"oldtk","durationMs":5000}}"""),
                    )
                    else -> MockResponse().setResponseCode(404).setBody("Not Found")
                }
            }
        }
        server.start()
    }

    @After
    fun tearDown() {
        runCatching { server.shutdown() }
    }

    private fun backend(): QnBackend {
        val b = QnBackend(QnRouter(store = InMemoryEndpointStore(), discoverFn = { _, _ -> emptyList() }, refineProbes = 0))
        b.configure(server.url("/").toString().trimEnd('/'), "tok")
        return b
    }

    @Test
    fun cast_queue_posts_payload_and_parses_queue() = runBlocking {
        val b = backend()
        val res = b.castQueue(listOf("t1", "t2", "t3"), 1, "t2", "shuffle", true)
        assertTrue(res.ok)
        assertEquals("tk2", res.lastCast?.token)
        assertEquals("shuffle", res.queue?.mode)
        assertEquals(1, res.queue?.index)
        assertEquals(listOf("t1", "t2", "t3"), res.queue?.trackIds)
        assertTrue(res.queue?.active == true)

        val req = server.takeRequest()
        assertEquals("POST", req.method)
        assertEquals("/api/v1/cast/queue", req.path)
        val body = Json.parseToJsonElement(req.body.readUtf8()).jsonObject
        assertEquals(listOf("t1", "t2", "t3"), body["trackIds"]!!.jsonArray.map { it.jsonPrimitive.content })
        assertEquals(1, body["index"]!!.jsonPrimitive.int)
        assertEquals("t2", body["currentTrackId"]!!.jsonPrimitive.content)
        assertEquals("shuffle", body["mode"]!!.jsonPrimitive.content)
        assertTrue(body["playNow"]!!.jsonPrimitive.content == "true")
    }

    @Test
    fun cast_queue_playNow_true_falls_back_to_castPlay_on_plain_404() = runBlocking {
        queueResponse = MockResponse().setResponseCode(404).setBody("Not Found")
        val res = backend().castQueue(listOf("t1", "t2"), 1, "t2", "list", true)
        assertTrue(res.ok)
        assertNull(res.queue)
        assertEquals("oldtk", res.lastCast?.token)
        assertEquals(2, server.requestCount)
        val q = server.takeRequest()
        val p = server.takeRequest()
        assertEquals("/api/v1/cast/queue", q.path)
        assertEquals("/api/v1/cast/play", p.path)
        val pBody = Json.parseToJsonElement(p.body.readUtf8()).jsonObject
        assertEquals("t2", pBody["trackId"]!!.jsonPrimitive.content)
    }

    @Test
    fun cast_queue_playNow_false_on_404_never_repushes_current_song() = runBlocking {
        queueResponse = MockResponse().setResponseCode(404).setBody("Not Found")
        val res = backend().castQueue(listOf("t1", "t2"), 1, "t2", "one", false)
        assertTrue(res.ok)
        assertNull(res.queue)
        assertEquals(1, server.requestCount)
        assertEquals("/api/v1/cast/queue", server.takeRequest().path)
    }

    @Test
    fun cast_queue_non_404_error_does_not_fallback() = runBlocking {
        queueResponse = MockResponse().setResponseCode(403).setBody("""{"code":403,"msg":"当前账号未开启小爱流转"}""")
        try {
            backend().castQueue(listOf("t1"), 0, "t1", "list", true)
            fail("403 应抛 QnException")
        } catch (e: QnException) {
            assertEquals(403, e.httpStatus)
        }
        assertEquals(1, server.requestCount)
        assertEquals("/api/v1/cast/queue", server.takeRequest().path)
    }
}
