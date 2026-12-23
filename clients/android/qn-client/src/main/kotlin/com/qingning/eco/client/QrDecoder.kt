package com.qingning.eco.client

import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer

/**
 * 相机取景帧里的二维码解码（ZXing core，纯 JVM，Android 相机分析与单测共用）。
 * 输入为相机 Y 平面（每像素 1 字节亮度，行与行之间已按 width 连续对齐）。
 * 普通二维码解不出时再试一次反色（深底浅码）；解不出返回 null，不抛异常。
 */
object QrDecoder {

    private val hints: Map<DecodeHintType, Any> = mapOf(
        DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
        DecodeHintType.TRY_HARDER to true,
        DecodeHintType.CHARACTER_SET to "UTF-8",
    )

    fun decodeLuma(luma: ByteArray, width: Int, height: Int): String? {
        if (width <= 0 || height <= 0 || luma.size < width * height) return null
        val source = PlanarYUVLuminanceSource(luma, width, height, 0, 0, width, height, false)
        return decode(BinaryBitmap(HybridBinarizer(source)))
            ?: decode(BinaryBitmap(HybridBinarizer(source.invert())))
    }

    private fun decode(bitmap: BinaryBitmap): String? {
        val reader = MultiFormatReader()
        reader.setHints(hints)
        return try {
            reader.decodeWithState(bitmap)?.text
        } catch (_: Exception) {
            null
        } finally {
            reader.reset()
        }
    }
}
