package com.qingning.eco.client

import kotlinx.coroutines.runBlocking
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

/** QnHttp：媒体虚拟域名改写、Bearer 注入、raw 客户端不带凭证 */
class HttpTest {

    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun mediaUrlBuildsVirtualHostUrl() {
        assertEquals("http://$MEDIA_HOST/api/v1/stream/abc", QnHttp.mediaUrl("/api/v1/stream/abc"))
        assertEquals("http://$MEDIA_HOST/api/v1/cover/c1?size=320", QnHttp.mediaUrl("/api/v1/cover/c1?size=320"))
        // 服务端若返回绝对地址，也统一改写到虚拟域名
        assertEquals("http://$MEDIA_HOST/api/v1/stream/abc", QnHttp.mediaUrl("https://nas.example.com:58300/api/v1/stream/abc"))
        assertEquals("http://$MEDIA_HOST/x", QnHttp.mediaUrl("x"))
    }

    @Test
    fun apiClientRewritesVirtualHostAndAddsBearer() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(200).setBody("ok"))
        val base = server.url("/").toString().trimEnd('/')
        val auth = AuthState().apply {
            token = "tok-123"
            mediaBase = base
        }
        val client = QnHttp.api(auth)
        val req = Request.Builder().url(QnHttp.mediaUrl("/api/v1/stream/t1?token=abc")).get().build()
        client.newCall(req).execute().use { res ->
            assertEquals(200, res.code)
            assertEquals("ok", res.body?.string())
        }
        val recorded = server.takeRequest()
        assertEquals("/api/v1/stream/t1", recorded.requestUrl?.encodedPath)
        assertEquals("token=abc", recorded.requestUrl?.encodedQuery)
        assertEquals("Bearer tok-123", recorded.getHeader("Authorization"))
    }

    @Test
    fun apiClientOmitsAuthorizationWhenNoToken() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(200).setBody("ok"))
        val auth = AuthState().apply { mediaBase = server.url("/").toString().trimEnd('/') }
        val client = QnHttp.api(auth)
        client.newCall(Request.Builder().url("${auth.mediaBase}/api/v1/ping").get().build()).execute().use { assertEquals(200, it.code) }
        assertNull(server.takeRequest().getHeader("Authorization"))
    }

    @Test
    fun rawClientNeverSendsCredentials() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(200).setBody("ok"))
        val auth = AuthState().apply {
            token = "secret"
            mediaBase = server.url("/").toString().trimEnd('/')
        }
        QnHttp.api(auth) // 即使存在带凭证的 api 客户端
        val req = Request.Builder().url("${auth.mediaBase}/api/v1/ping").get().build()
        QnHttp.raw().newCall(req).execute().use { assertEquals(200, it.code) }
        val recorded = server.takeRequest()
        assertNull(recorded.getHeader("Authorization"))
        assertNull(recorded.getHeader("Cookie"))
    }
}
