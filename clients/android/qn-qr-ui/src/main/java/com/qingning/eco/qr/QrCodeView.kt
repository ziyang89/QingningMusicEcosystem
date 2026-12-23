package com.qingning.eco.qr

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel

/**
 * 极简二维码渲染（TV / 平板 / 车机共用）：zxing 只负责把字符串编码成 BitMatrix，Compose Canvas 逐模块画方块。
 * 不依赖 AWT / 位图缩放，任意尺寸都清晰；白底由外层容器提供。
 *
 * 静区：码内留 2 个模块 + 外层白底容器 12dp 内边距（约 2 个模块），合计接近规范建议的 4 个模块。
 */
@Composable
fun QrCodeView(content: String, modifier: Modifier = Modifier) {
    val matrix = remember(content) {
        runCatching {
            val hints = mapOf(
                EncodeHintType.MARGIN to 2,
                EncodeHintType.CHARACTER_SET to "UTF-8",
                EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
            )
            QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, 0, 0, hints)
        }.getOrNull()
    }
    Canvas(modifier) {
        val m = matrix ?: return@Canvas
        val side = size.minDimension
        val cell = side / m.width
        val offX = (size.width - side) / 2f
        val offY = (size.height - side) / 2f
        val ink = Color(0xFF141016)
        for (y in 0 until m.height) {
            for (x in 0 until m.width) {
                if (m.get(x, y)) {
                    drawRect(
                        color = ink,
                        topLeft = Offset(offX + x * cell, offY + y * cell),
                        size = Size(cell + 0.6f, cell + 0.6f),
                    )
                }
            }
        }
    }
}
