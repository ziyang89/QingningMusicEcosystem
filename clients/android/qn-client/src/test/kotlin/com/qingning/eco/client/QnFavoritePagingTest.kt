package com.qingning.eco.client

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

/** 收藏分页：解除 20 页（1 万条）上限，失败或重复页显式抛错 */
class QnFavoritePagingTest {

    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun backend(): QnBackend {
        val b = QnBackend()
        b.configure(server.url("/").toString(), "tok")
        return b
    }

    @Test
    fun loadsMoreThanTwentyPages() = runBlocking {
        val total = 10_500
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val page = Regex("[?&]page=(\\d+)").find(request.path.orEmpty())?.groupValues?.get(1)?.toIntOrNull() ?: 1
                val from = (page - 1) * 500 + 1
                val to = minOf(page * 500, total)
                val list = (from..to).joinToString(",") { """{"id":"f$it"}""" }
                return MockResponse().setBody("""{"code":0,"msg":"ok","data":{"total":$total,"page":$page,"size":500,"list":[$list]}}""")
            }
        }
        val ids = backend().favoriteIds()
        assertEquals(total, ids.size)
        assertEquals("f10500", ids.last())
    }

    @Test
    fun failureOnLaterPageThrows() = runBlocking {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val page = Regex("[?&]page=(\\d+)").find(request.path.orEmpty())?.groupValues?.get(1)?.toIntOrNull() ?: 1
                if (page >= 2) {
                    return MockResponse().setResponseCode(500).setBody("""{"code":50000,"msg":"服务端内部错误","data":null}""")
                }
                val list = (1..500).joinToString(",") { """{"id":"f$it"}""" }
                return MockResponse().setBody("""{"code":0,"msg":"ok","data":{"total":1000,"page":1,"size":500,"list":[$list]}}""")
            }
        }
        try {
            backend().favoriteIds()
            org.junit.Assert.fail("后续页失败必须抛错，不能返回第一页的不完整收藏")
        } catch (e: QnException) {
            assertEquals(ErrorKind.Server, e.kind)
        }
    }
}
