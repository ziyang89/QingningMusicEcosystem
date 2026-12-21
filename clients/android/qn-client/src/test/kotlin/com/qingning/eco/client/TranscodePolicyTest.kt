package com.qingning.eco.client

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TranscodePolicyTest {

    @Test
    fun directCodecsNeedNoTranscode() {
        for (c in listOf("flac", "mp3", "aac", "vorbis", "opus", "pcm", "FLAC", " MP3 ")) {
            assertFalse("$c 应可直放", TranscodePolicy.needsTranscode(c))
            assertTrue(TranscodePolicy.tiersFor(c).isEmpty())
        }
    }

    @Test
    fun highRiskCodecsUseFallbackChain() {
        for (c in listOf("alac", "ape", "wavpack", "dsd", "dsd_lsbf_planar", "musepack", "")) {
            assertTrue("$c 应走转码", TranscodePolicy.needsTranscode(c))
            assertEquals(listOf("flac", "mp3", "mp3"), TranscodePolicy.tiersFor(c).map { it.codec })
        }
    }

    @Test
    fun nextTierWalksDownToMp3_128() {
        val t1 = TranscodePolicy.nextTier(null)
        assertEquals(TranscodeTier("flac", 0), t1)
        val t2 = TranscodePolicy.nextTier(t1)
        assertEquals(TranscodeTier("mp3", 320), t2)
        val t3 = TranscodePolicy.nextTier(t2)
        assertEquals(TranscodeTier("mp3", 128), t3)
        assertNull(TranscodePolicy.nextTier(t3))
        // 未知档位回到第一档
        assertEquals(TranscodeTier("flac", 0), TranscodePolicy.nextTier(TranscodeTier("aac", 256)))
    }

    @Test
    fun sanitizeFallsBackToMp3_320() {
        assertEquals(TranscodeTier("flac", 0), TranscodePolicy.sanitize("flac", 320))
        assertEquals(TranscodeTier("mp3", 192), TranscodePolicy.sanitize("mp3", 192))
        assertEquals(TranscodeTier("mp3", 320), TranscodePolicy.sanitize("wma", 999))
        assertEquals(TranscodeTier("opus", 128), TranscodePolicy.sanitize("OPUS", 128))
    }

    @Test
    fun transcodeUrlUsesVirtualMediaHost() {
        val url = TranscodePolicy.transcodeUrl("t1", TranscodeTier("mp3", 320))
        assertEquals("http://$MEDIA_HOST/api/v1/transcode/t1?codec=mp3&bitrate=320", url)
    }
}
