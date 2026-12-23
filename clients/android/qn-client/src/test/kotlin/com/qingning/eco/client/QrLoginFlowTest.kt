package com.qingning.eco.client

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Collections

/** 扫码登录共用轮询流程（QrLoginFlow）：本地到期兜底自动换新码 + 撤销旧码、正常确认拿到 token */
class QrLoginFlowTest {

    private val code1 = "11111111111111111111111111111111"
    private val code2 = "22222222222222222222222222222222"

    private fun ok(data: String) = """{"code":0,"msg":"ok","data":$data}"""

    private fun backend(server: MockWebServer): QnBackend {
        val base = server.url("/").toString().trimEnd('/')
        val b = QnBackend(QnRouter(store = InMemoryEndpointStore(), discoverFn = { _, _ -> emptyList() }, refineProbes = 0))
        b.restoreSession("sid", "NAS", listOf(Endpoint("lan:1", "lan", base)), base, "tok")
        return b
    }

    @Test
    fun localExpiryRecreatesAndRevokesOldCode() = runBlocking {
        val server = MockWebServer()
        var creates = 0
        val revoked = Collections.synchronizedList(mutableListOf<String>())
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                return when {
                    path == "/api/v1/auth/qr" && request.method == "POST" -> {
                        creates++
                        val c = if (creates == 1) code1 else code2
                        MockResponse().setBody(ok("""{"code":"$c","qr":"qingning://login?code=$c","expiresAt":1,"expiresIn":5,"device":"青柠 TV","kind":"tv"}"""))
                    }
                    path == "/api/v1/auth/qr/$code1" && request.method == "GET" -> MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START)
                    path == "/api/v1/auth/qr/$code1" && request.method == "DELETE" -> {
                        revoked += code1
                        MockResponse().setBody(ok("""{"revoked":true}"""))
                    }
                    path == "/api/v1/auth/qr/$code2" && request.method == "GET" -> MockResponse().setBody(ok("""{"status":"denied"}"""))
                    else -> MockResponse().setResponseCode(404).setBody("""{"code":40400,"msg":"不存在","data":null}""")
                }
            }
        }
        server.start()
        try {
            val b = backend(server)
            // 假时钟每次取值前进 3 秒：本地截止时间 = 创建时 now + 5 秒，几次后必然到期（不依赖真实等待 5 秒）
            var clock = 0L
            val states = mutableListOf<QrLoginFlow.State>()
            QrLoginFlow(b, "tv", "青柠 TV", pollIntervalMs = 10L, nowMs = { clock += 3000L; clock }).run { states += it }
            assertEquals(2, creates)
            assertTrue("首码到期后应自动换新码再出 pending", states.count { it is QrLoginFlow.State.Pending } == 2)
            assertTrue("本地到期应回调 Expired(refreshing=true)", states.any { it is QrLoginFlow.State.Expired && it.refreshing })
            assertTrue("手机拒绝应回调 Denied", states.any { it is QrLoginFlow.State.Denied })
            assertEquals("到期换新码时应撤销旧码", listOf(code1), revoked.toList())
            assertTrue("最终状态应为 Denied", states.last() is QrLoginFlow.State.Denied)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun approvedDeliversTokenAndKeepsCode() = runBlocking {
        val server = MockWebServer()
        val deletes = Collections.synchronizedList(mutableListOf<String>())
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                return when {
                    path == "/api/v1/auth/qr" && request.method == "POST" -> MockResponse().setBody(
                        ok("""{"code":"$code1","qr":"qingning://login?code=$code1","expiresAt":1,"expiresIn":5,"device":"青柠 TV","kind":"tv"}"""),
                    )
                    path == "/api/v1/auth/qr/$code1" && request.method == "DELETE" -> {
                        deletes += code1
                        MockResponse().setBody(ok("""{"revoked":true}"""))
                    }
                    path == "/api/v1/auth/qr/$code1" && request.method == "GET" -> MockResponse().setBody(
                        ok("""{"status":"approved","token":"tokQR","user":{"id":"u1","username":"admin","displayName":"admin","avatar":"","isAdmin":true,"isOwner":true},"device":"青柠 TV","kind":"tv"}"""),
                    )
                    else -> MockResponse().setResponseCode(404).setBody("""{"code":40400,"msg":"不存在","data":null}""")
                }
            }
        }
        server.start()
        try {
            val b = backend(server)
            val states = mutableListOf<QrLoginFlow.State>()
            QrLoginFlow(b, "tv", "青柠 TV", pollIntervalMs = 10L, nowMs = { 0L }).run { states += it }
            assertEquals(QrLoginFlow.State.Pending("qingning://login?code=$code1", code1, 5), states.first())
            val ok = states.last() as QrLoginFlow.State.Approved
            assertEquals("tokQR", ok.token)
            assertEquals("admin", ok.username)
            assertTrue("确认成功后不应再撤销已取走的登录码", deletes.isEmpty())
        } finally {
            server.shutdown()
        }
    }
}
