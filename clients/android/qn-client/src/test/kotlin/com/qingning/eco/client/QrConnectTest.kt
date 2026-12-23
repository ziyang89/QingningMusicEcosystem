package com.qingning.eco.client

import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** 扫码连接：二维码内容生成 / 解析 + 真实 QR 亮度帧解码（含反色） */
class QrConnectTest {

    // ---- 编码 / 解析 ----

    @Test
    fun encodeParseRoundTrip() {
        val payload = QrConnect.encode("http://192.168.5.6:58300", "donggua 客厅")
        assertEquals("qingning://connect?url=http%3A%2F%2F192.168.5.6%3A58300&name=donggua%20%E5%AE%A2%E5%8E%85", payload)
        val info = QrConnect.parse(payload)
        assertEquals(QrConnectInfo("http://192.168.5.6:58300", "donggua 客厅"), info)
    }

    @Test
    fun encodeWithoutName() {
        val payload = QrConnect.encode("https://nas.zhutihome.cn:58300/")
        assertEquals("qingning://connect?url=https%3A%2F%2Fnas.zhutihome.cn%3A58300", payload)
        assertEquals(QrConnectInfo("https://nas.zhutihome.cn:58300", ""), QrConnect.parse(payload))
    }

    @Test
    fun parsePlainUrlKeepsOriginOnly() {
        assertEquals(QrConnectInfo("http://192.168.5.6:58300", ""), QrConnect.parse("http://192.168.5.6:58300/"))
        assertEquals(QrConnectInfo("https://nas.example.com:58300", ""), QrConnect.parse("https://NAS.example.com:58300/index.html?x=1"))
        assertEquals(QrConnectInfo("http://192.168.5.6:58300", ""), QrConnect.parse("192.168.5.6:58300"))
        assertEquals(QrConnectInfo("http://192.168.5.6", ""), QrConnect.parse("192.168.5.6"))
    }

    @Test
    fun parseIpv6Literal() {
        assertEquals(QrConnectInfo("http://[fe80::1]:58300", ""), QrConnect.parse("http://[fe80::1]:58300"))
        val payload = QrConnect.encode("http://[fd00::2]:58300")
        assertEquals(QrConnectInfo("http://[fd00::2]:58300", ""), QrConnect.parse(payload))
    }

    @Test
    fun parseRejectsNonQingningContent() {
        assertNull(QrConnect.parse(""))
        assertNull(QrConnect.parse("   "))
        assertNull(QrConnect.parse("hello world"))
        // 任意网址二维码也接受（只取 origin，能不能连上由 probeHealth 判定）
        assertEquals(QrConnectInfo("https://example.com", ""), QrConnect.parse("https://example.com/hello"))
    }

    @Test
    fun parseRejectsBadSchemesAndMalformed() {
        assertNull(QrConnect.parse("javascript:alert(1)"))
        assertNull(QrConnect.parse("ftp://192.168.5.6:21"))
        assertNull(QrConnect.parse("qingning://connect"))
        assertNull(QrConnect.parse("qingning://connect?name=x"))
        assertNull(QrConnect.parse("qingning://connect?url=javascript%3Aalert(1)"))
        assertNull(QrConnect.parse("qingning://connect?url=ftp%3A%2F%2F192.168.5.6"))
        assertNull(QrConnect.parse("http://user:pass@192.168.5.6:58300"))
        assertNull(QrConnect.parse("http://192.168.5.6:99999"))
        assertNull(QrConnect.parse("http://bad host:58300"))
        assertNull(QrConnect.parse("http://" + "a".repeat(600) + ".com"))
    }

    @Test
    fun encodeRejectsInvalidUrl() {
        assertEquals("", QrConnect.encode(""))
        assertEquals("", QrConnect.encode("not a host"))
        assertEquals("", QrConnect.encode("ftp://192.168.5.6"))
    }

    // ---- 相机亮度帧解码（ZXing） ----

    private fun qrLuma(text: String, size: Int = 320): ByteArray {
        val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size)
        val out = ByteArray(size * size)
        for (y in 0 until size) for (x in 0 until size) out[y * size + x] = if (m[x, y]) 0 else 255.toByte()
        return out
    }

    @Test
    fun decodeLumaReadsQrCode() {
        val payload = QrConnect.encode("http://192.168.5.6:58300", "donggua")
        val luma = qrLuma(payload)
        val text = QrDecoder.decodeLuma(luma, 320, 320)
        assertEquals(payload, text)
        assertEquals(QrConnectInfo("http://192.168.5.6:58300", "donggua"), QrConnect.parse(text!!))
    }

    @Test
    fun decodeLumaReadsInvertedQrCode() {
        val payload = QrConnect.encode("http://192.168.5.6:58300")
        val luma = qrLuma(payload).map { (255 - (it.toInt() and 0xFF)).toByte() }.toByteArray()
        assertEquals(payload, QrDecoder.decodeLuma(luma, 320, 320))
    }

    @Test
    fun decodeLumaReturnsNullForGarbage() {
        assertNull(QrDecoder.decodeLuma(ByteArray(320 * 320) { 0x80.toByte() }, 320, 320))
        assertNull(QrDecoder.decodeLuma(ByteArray(10), 0, 0))
        assertNull(QrDecoder.decodeLuma(ByteArray(10), 320, 320))
    }
}
