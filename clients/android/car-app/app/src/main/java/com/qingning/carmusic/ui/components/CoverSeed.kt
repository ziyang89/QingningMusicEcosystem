package com.qingning.carmusic.ui.components

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color as AColor
import coil.Coil
import coil.request.ImageRequest
import coil.request.SuccessResult
import androidx.compose.ui.graphics.Color

/**
 * 从封面取「氛围色」。
 *
 * QQ 音乐车机版整屏色调跟着封面走，取的不是平均色（会灰），
 * 而是按饱和度平方加权的主色，再统一压到低明度 —— 这样铺在背景上既看得出是这首封面的色，
 * 又不会把白字压掉。
 */
object CoverSeed {

    val Fallback = Color(0xFF3A2430)

    private const val CACHE_MAX = 32
    private val cache = object : LinkedHashMap<String, Color>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Color>?) = size > CACHE_MAX
    }

    suspend fun of(ctx: Context, url: String?): Color {
        if (url.isNullOrBlank()) return Fallback
        cache[url]?.let { return it }
        val color = runCatching { sample(ctx, url) }.getOrNull() ?: Fallback
        cache[url] = color
        return color
    }

    private suspend fun sample(ctx: Context, url: String): Color {
        val request = ImageRequest.Builder(ctx)
            .data(url)
            .size(28, 28)
            .allowHardware(false)
            .build()
        val result = Coil.imageLoader(ctx).execute(request)
        val drawable = (result as? SuccessResult)?.drawable ?: return Fallback

        val n = 28
        val bmp = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        drawable.setBounds(0, 0, n, n)
        drawable.draw(canvas)

        var wr = 0.0
        var wg = 0.0
        var wb = 0.0
        var wsum = 0.0
        val hsv = FloatArray(3)
        for (y in 0 until n step 2) {
            for (x in 0 until n step 2) {
                val p = bmp.getPixel(x, y)
                if (AColor.alpha(p) < 200) continue
                AColor.colorToHSV(p, hsv)
                val v = hsv[2]
                val s = hsv[1]
                if (v < 0.10f || v > 0.97f) continue
                // 鲜艳、中等明度的像素更代表封面的「气质」
                val w = (s * s + 0.02f) * (1f - kotlin.math.abs(v - 0.62f))
                if (w <= 0f) continue
                wr += AColor.red(p) * w
                wg += AColor.green(p) * w
                wb += AColor.blue(p) * w
                wsum += w
            }
        }
        if (wsum <= 0.0) return Fallback

        hsv[0] = 0f; hsv[1] = 0f; hsv[2] = 0f
        AColor.RGBToHSV((wr / wsum).toInt(), (wg / wsum).toInt(), (wb / wsum).toInt(), hsv)
        // 车机夜间场景：色相保留、饱和度托底、明度压低
        hsv[1] = (hsv[1] * 1.12f).coerceIn(0.38f, 0.72f)
        hsv[2] = 0.36f
        return Color(AColor.HSVToColor(hsv))
    }
}
