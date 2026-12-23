package com.qingning.eco.client

import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** 扫码登录（服务端 0.3.12）：登录码解析 / 校验 + 真实 QR 亮度帧解码（含反色） */
class QrLoginTest {

    private val code = "0123456789abcdef0123456789abcdef"

    // ---- 编码 / 解析 ----

    @Test
    fun encodeParseRoundTrip() {
        val payload = QrLoginCode.encode(code)
        assertEquals("qingning://login?code=$code", payload)
        assertEquals(code, QrLoginCode.parse(payload))
        assertEquals(code, QrLoginCode.normalize(code))
    }

    @Test
    fun parseNormalizesUppercaseAndWhitespace() {
        val upper = code.uppercase()
        assertEquals(code, QrLoginCode.parse("  qingning://login?code=$upper \n"))
        assertEquals("qingning://login?code=$code", QrLoginCode.encode("  $upper  "))
        assertEquals(code, QrLoginCode.parse("QINGNING://LOGIN?code=$code"))
    }

    @Test
    fun parseToleratesExtraParamsAndCaseInSchemeHost() {
        assertEquals(code, QrLoginCode.parse("qingning://login?code=$code&from=web"))
        assertEquals(code, QrLoginCode.parse("qingning://Login?from=web&code=$code#frag"))
        assertEquals(code, QrLoginCode.parse("QingNing://login/?code=$code"))
    }

    @Test
    fun parseRejectsOldAddressQr() {
        // 0.3.11 的「连接手机」地址码已废弃：手机端不再接受
        assertNull(QrLoginCode.parse("qingning://connect?url=http%3A%2F%2F192.168.5.6%3A58300&name=donggua"))
        assertNull(QrLoginCode.parse("qingning://connect?url=http%3A%2F%2F192.168.5.6%3A58300"))
    }

    @Test
    fun parseRejectsNonQingningContent() {
        assertNull(QrLoginCode.parse(""))
        assertNull(QrLoginCode.parse("   "))
        assertNull(QrLoginCode.parse("hello world"))
        assertNull(QrLoginCode.parse("http://192.168.5.6:58300"))
        assertNull(QrLoginCode.parse("https://example.com/login?code=$code"))
        assertNull(QrLoginCode.parse("javascript:alert(1)"))
        assertNull(QrLoginCode.parse("qn://login?code=$code"))
    }

    @Test
    fun parseRejectsMalformedLoginPayload() {
        assertNull(QrLoginCode.parse("qingning://login"))
        assertNull(QrLoginCode.parse("qingning://login?from=web"))
        assertNull(QrLoginCode.parse("qingning://login?code="))
        assertNull(QrLoginCode.parse("qingning://login?code=1234"))
        assertNull(QrLoginCode.parse("qingning://login?code=" + code.dropLast(1)))
        assertNull(QrLoginCode.parse("qingning://login?code=${code}0"))
        assertNull(QrLoginCode.parse("qingning://login?code=" + "g".repeat(32)))
        assertNull(QrLoginCode.parse("qingning://other?code=$code"))
        assertNull(QrLoginCode.parse("qingning://login?code=$code" + "a".repeat(600)))
    }

    @Test
    fun encodeRejectsInvalidCode() {
        assertEquals("", QrLoginCode.encode(""))
        assertEquals("", QrLoginCode.encode("1234"))
        assertEquals("", QrLoginCode.encode("0123456789abcdef0123456789abcdeg"))
        assertEquals("", QrLoginCode.encode(code + "0"))
    }

    // ---- 相机亮度帧解码（ZXing） ----

    private fun qrLuma(text: String, size: Int = 360): ByteArray {
        val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size)
        val out = ByteArray(size * size)
        for (y in 0 until size) for (x in 0 until size) out[y * size + x] = if (m[x, y]) 0 else 255.toByte()
        return out
    }

    @Test
    fun decodeLumaReadsLoginQrCode() {
        val payload = QrLoginCode.encode(code)
        val luma = qrLuma(payload)
        val text = QrDecoder.decodeLuma(luma, 360, 360)
        assertEquals(payload, text)
        assertEquals(code, QrLoginCode.parse(text!!))
    }

    @Test
    fun decodeLumaReadsInvertedLoginQrCode() {
        val payload = QrLoginCode.encode(code)
        val luma = qrLuma(payload).map { (255 - (it.toInt() and 0xFF)).toByte() }.toByteArray()
        assertEquals(payload, QrDecoder.decodeLuma(luma, 360, 360))
    }

    @Test
    fun decodeLumaReturnsNullForGarbage() {
        assertNull(QrDecoder.decodeLuma(ByteArray(320 * 320) { 0x80.toByte() }, 320, 320))
        assertNull(QrDecoder.decodeLuma(ByteArray(10), 0, 0))
        assertNull(QrDecoder.decodeLuma(ByteArray(10), 320, 320))
    }
}
