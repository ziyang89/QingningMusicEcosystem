package com.qingning.eco.client

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LibraryCacheTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val track = Track(
        id = "t1", title = "晴天", artist = "周杰伦", album = "叶惠美", albumId = "al1",
        durationMs = 6000, palette = 3, coverUri = "http://$MEDIA_HOST/api/v1/cover/c1?size=320",
        streamUri = "http://$MEDIA_HOST/api/v1/stream/t1", format = "FLAC 16bit", genre = "华语流行",
        codec = "flac", bitrateBps = 900000, sampleRateHz = 44100, channels = 2, bitDepth = 16,
        sizeBytes = 123456, trackNo = 3, year = 2003, createdAt = 1797751975, isFavorite = true,
    )

    @Test
    fun roundTripPreservesAllFields() {
        val snap = LibrarySnapshot(
            key = LibraryCacheCodec.keyOf("qn", "sid1", "http://192.168.5.6:58300"),
            savedAt = 1000,
            tracks = listOf(track),
            favorites = listOf("t1"),
            history = listOf(track),
            recommended = listOf(track),
        )
        val text = LibraryCacheCodec.encode(snap)
        val back = LibraryCacheCodec.decode(text, expectKey = "qn:sid1")
        assertNotNull(back)
        assertEquals(snap, back)
        assertEquals("qn:sid1", snap.key)
    }

    @Test
    fun keyDependsOnServerIdNotEndpoint() {
        // 选路切换端点后 host 变了，但 serverId 不变 → 快照键不变
        assertEquals("qn:sid1", LibraryCacheCodec.keyOf("qn", "sid1", "http://192.168.5.6:58300"))
        assertEquals("qn:sid1", LibraryCacheCodec.keyOf("qn", "sid1", "https://nas.example.com:58300"))
        // serverId 为空时退回 host
        assertEquals("qn:http://nas:58300", LibraryCacheCodec.keyOf("qn", "", "http://nas:58300"))
        // 飞牛按 host
        assertEquals("fn:https://nas:5667", LibraryCacheCodec.keyOf("fn", "sid1", "https://nas:5667"))
    }

    @Test
    fun wrongKeyOrVersionIsRejected() {
        val snap = LibrarySnapshot(key = "qn:sid1", tracks = listOf(track))
        val text = LibraryCacheCodec.encode(snap)
        assertNull(LibraryCacheCodec.decode(text, expectKey = "qn:other"))
        assertNull(LibraryCacheCodec.decode(text.replace("\"version\":1", "\"version\":99")))
        assertNull(LibraryCacheCodec.decode("not json"))
        assertNull(LibraryCacheCodec.decode(""))
    }

    @Test
    fun fileWriteReadAndClear() {
        val f = tmp.newFile("snapshot.json").also { it.delete() }
        val snap = LibrarySnapshot(key = "qn:sid1", tracks = listOf(track), favorites = listOf("t1"))
        assertTrue(LibraryCacheCodec.write(f, snap))
        assertEquals(snap, LibraryCacheCodec.read(f, "qn:sid1"))
        assertNull(LibraryCacheCodec.read(f, "qn:other"))
        LibraryCacheCodec.clear(f)
        assertNull(LibraryCacheCodec.read(f))
        assertNull(LibraryCacheCodec.read(tmp.root.resolve("missing.json")))
    }
}
