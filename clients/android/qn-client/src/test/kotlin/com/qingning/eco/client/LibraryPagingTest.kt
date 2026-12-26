package com.qingning.eco.client

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** 曲库分页：失败不当空页、不设固定页数上限、异常重复页不静默截断 */
class LibraryPagingTest {

    private data class Item(val id: String)

    @Test
    fun collectsAllPagesUntilSuccessfulEmptyPage() = runBlocking {
        val pages = mapOf(
            1 to listOf(Item("1"), Item("2")),
            2 to listOf(Item("3"), Item("4")),
            3 to listOf(Item("5")),
            4 to emptyList(),
        )
        val progressSizes = ArrayList<Int>()
        val result = loadAllTrackPages(
            first = pages.getValue(1),
            idOf = { it.id },
            pageSize = 2,
            fetch = { page, _ -> pages.getValue(page) },
            onProgress = { progressSizes.add(it.size) },
        )
        assertEquals(listOf("1", "2", "3", "4", "5"), result.map { it.id })
        assertEquals(listOf(4, 5), progressSizes)
    }

    @Test
    fun failureMidwayThrowsInsteadOfReturningPartialList() = runBlocking {
        var calls = 0
        try {
            loadAllTrackPages(
                first = listOf(Item("1")),
                idOf = { it.id },
                pageSize = 1,
                fetch = { page, _ ->
                    calls++
                    if (page == 2) listOf(Item("2")) else throw QnException(ErrorKind.Network, 0, 0, "网络中断")
                },
            )
            fail("分页中途失败必须抛错")
        } catch (e: QnException) {
            assertEquals(ErrorKind.Network, e.kind)
        }
        assertEquals(2, calls)
    }

    @Test
    fun noFixedPageCapBeyondTwentyThousand() = runBlocking {
        val pageSize = 2
        val totalPages = 41
        val result = loadAllTrackPages(
            first = listOf(Item("1"), Item("2")),
            idOf = { it.id },
            pageSize = pageSize,
            fetch = { page, _ ->
                if (page > totalPages) emptyList()
                else (1..pageSize).map { i -> Item("${(page - 1) * pageSize + i}") }
            },
        )
        assertEquals(totalPages * pageSize, result.size)
    }

    @Test
    fun repeatedPageThrowsToAvoidSilentTruncation() = runBlocking {
        try {
            loadAllTrackPages(
                first = listOf(Item("1")),
                idOf = { it.id },
                pageSize = 1,
                fetch = { _, _ -> listOf(Item("1")) },
            )
            fail("服务端重复返回同一页应抛错")
        } catch (e: QnException) {
            assertTrue(e.message.orEmpty().contains("分页未前进"))
        }
    }
}
