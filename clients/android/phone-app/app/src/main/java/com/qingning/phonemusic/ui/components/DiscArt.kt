package com.qingning.phonemusic.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import com.qingning.phonemusic.data.OnlineAssets
import com.qingning.phonemusic.data.model.Track

/** 黑胶唱片机配色（对齐 Web 端黑胶：暖黑盘面 + 银白唱臂） */
private val VinylSweep = listOf(
    Color(0xFF15151A), Color(0xFF26262D), Color(0xFF0D0D10), Color(0xFF27272E),
    Color(0xFF0E0E12), Color(0xFF222228), Color(0xFF0D0D10), Color(0xFF15151A),
)
private val ArmLight = Color(0xFFEDE7E5)
private val ArmMid = Color(0xFFBFB6B3)
private val ArmHub = Color(0xFF8E8683)

/**
 * 黑胶封面（与 Web 端播放页同一套视觉与手势，见 orange-music/web .vinyl + .tonearm）：
 *  - 黑色唱片盘面（inset 4% → 半径 0.46×size）：极细同心录音槽 +
 *    旋转的斜向金属反光（sweep 渐变，24 秒一圈，播放转 / 暂停停住）；
 *  - 中央圆形封面（半径 0.285×size，比盘面内圈大，与外圈留一圈黑边与细亮环）；
 *  - 银白唱臂：右上支点 (91.5%, 11%) 圆盘 + 细杆 + 奶白唱头胶囊 + 灰色唱针，
 *    随播放进度顺时针从 0° 摆到 19°（针尖由唱片外圈缓缓滑向封面边缘），切歌进度归零自然摆回。
 *
 * progress 用 lambda 传：只有这个组件随进度重组，播放页其它部分不跟着刷。
 */
@Composable
fun DiscArt(
    track: Track,
    size: Dp,
    playing: Boolean,
    modifier: Modifier = Modifier,
    progress: () -> Float = { 0f },
) {
    val angle = remember { Animatable(0f) }
    LaunchedEffect(playing) {
        if (!playing) return@LaunchedEffect
        while (true) {
            val from = angle.value % 360f
            angle.snapTo(from)
            // 24 秒一圈（与 Web 端 vinylSpin 一致），缓慢转圈不晃眼
            angle.animateTo(from + 360f, tween(durationMillis = 24_000, easing = LinearEasing))
        }
    }

    // 唱臂摆角：Web 端 rotate(0 → 19deg × ratio)，transition 420ms linear
    val armProgress by animateFloatAsState(
        targetValue = progress().coerceIn(0f, 1f),
        animationSpec = tween(durationMillis = 420, easing = LinearEasing),
        label = "tonearm",
    )

    val labelR = size * 0.285f

    Box(modifier.size(size), contentAlignment = Alignment.Center) {
        // 1. 黑胶盘面 + 同心槽 + 封皮外圈环
        Canvas(Modifier.fillMaxSize()) {
            val s = this.size.minDimension
            drawVinyl(s)
        }

        // 2. 中央封面（旋转；暂停就地停住）
        Box(
            Modifier
                .size(labelR * 2)
                .graphicsLayer { rotationZ = angle.value }
                .clip(CircleShape),
        ) {
            AlbumArt(
                track.palette,
                Modifier.fillMaxSize(),
                CircleShape,
                coverUrl = OnlineAssets.coverUrl(track),
            )
        }

        // 3. 银白唱臂（压在最上层）
        Canvas(Modifier.fillMaxSize()) {
            drawTonearm(armProgress)
        }
    }
}

/** 黑胶盘面：sweep 金属反光底 + 密纹同心槽 + 边缘倒角 + 内阴影 + 封面外黑/亮双环 */
private fun DrawScope.drawVinyl(s: Float) {
    val c = Offset(s * 0.5f, s * 0.5f)
    val r = s * 0.46f
    val labelR = s * 0.285f

    // 盘底投影（Web: box-shadow 0 34px 64px -18px）
    drawCircle(color = Color(0x73000000), radius = r * 1.01f, center = c + Offset(0f, s * 0.022f))

    // 盘面：conic 金属反光（Web conic-gradient from 20deg）
    rotate(degrees = 20f, pivot = c) {
        drawCircle(
            brush = Brush.sweepGradient(colors = VinylSweep, center = c),
            radius = r,
            center = c,
        )
    }

    // 极细同心录音槽（Web repeating-radial-gradient 1px / 5px 比例）
    val grooveStep = s * 0.0062f
    var gr = labelR + s * 0.024f
    var idx = 0
    while (gr < r - s * 0.020f) {
        drawCircle(
            color = Color.White.copy(alpha = if (idx % 3 == 0) 0.085f else 0.048f),
            radius = gr,
            center = c,
            style = Stroke(width = s * 0.0013f),
        )
        gr += grooveStep
        idx++
    }

    // 内阴影：边缘压暗（Web inset 0 0 60px black-g）
    drawCircle(
        brush = Brush.radialGradient(
            0.72f to Color(0x00000000),
            1.00f to Color(0xA6000000),
            center = c,
            radius = r,
        ),
        radius = r,
        center = c,
    )

    // 边缘倒角：内圈黑环 + 亮环 + 最外亮边（Web inset ring + 0 0 0 1px white-08）
    drawCircle(color = Color(0xFF0C0C0F), radius = r - s * 0.007f, center = c, style = Stroke(width = s * 0.014f))
    drawCircle(color = Color.White.copy(alpha = 0.06f), radius = r - s * 0.019f, center = c, style = Stroke(width = s * 0.003f))
    drawCircle(color = Color.White.copy(alpha = 0.08f), radius = r, center = c, style = Stroke(width = s * 0.002f))

    // 封面外圈：黑环 + 细亮环（Web .vinyl-label box-shadow 0 0 0 3px #0b0b0e, 0 0 0 4px white-08）
    drawCircle(color = Color.White.copy(alpha = 0.09f), radius = labelR + s * 0.014f, center = c)
    drawCircle(color = Color(0xFF0B0B0E), radius = labelR + s * 0.008f, center = c)
}

/**
 * 银白唱臂（与 Web 端 SVG 100×100 viewBox 同坐标）：
 *  pivot=(91.5,11) r=6.2，hub r=2.3；杆 (91.5,11)→(91.5,50) 宽 1.5；
 *  唱头 rect (88.1,48.5) 6.8×15.5 rx3.4；唱针 rect (89.5,58) 4×6.4 rx1.5。
 *  绕 pivot 顺时针旋转 0 → 19° × progress。
 */
private fun DrawScope.drawTonearm(progress: Float) {
    val s = size.minDimension
    val u = s / 100f
    val pivot = Offset(91.5f * u, 11f * u)
    val deg = 19f * progress.coerceIn(0f, 1f)
    val sx = 0.7f * u
    val sy = 1.1f * u

    rotate(degrees = deg, pivot = pivot) {
        // 投影（Web: drop-shadow(0 4px 6px)）：杆 / 唱头 / 支点各画一层偏右下黑影
        drawLine(
            color = Color(0x66000000),
            start = Offset(91.5f * u + sx, 11f * u + sy),
            end = Offset(91.5f * u + sx, 50f * u + sy),
            strokeWidth = 1.5f * u,
            cap = StrokeCap.Round,
        )
        drawRoundRect(
            color = Color(0x66000000),
            topLeft = Offset(88.1f * u + sx, 48.5f * u + sy),
            size = Size(6.8f * u, 15.5f * u),
            cornerRadius = CornerRadius(3.4f * u),
        )
        drawCircle(color = Color(0x66000000), radius = 6.2f * u, center = pivot + Offset(sx, sy))

        // 杆
        drawLine(
            color = ArmLight,
            start = Offset(91.5f * u, 11f * u),
            end = Offset(91.5f * u, 50f * u),
            strokeWidth = 1.5f * u,
            cap = StrokeCap.Round,
        )
        // 唱头（奶白胶囊）+ 唱针（灰色小胶囊）
        drawRoundRect(
            color = ArmLight,
            topLeft = Offset(88.1f * u, 48.5f * u),
            size = Size(6.8f * u, 15.5f * u),
            cornerRadius = CornerRadius(3.4f * u),
        )
        drawRoundRect(
            color = ArmMid,
            topLeft = Offset(89.5f * u, 58f * u),
            size = Size(4f * u, 6.4f * u),
            cornerRadius = CornerRadius(1.5f * u),
        )
        // 支点圆盘 + 中心轴
        drawCircle(color = ArmLight, radius = 6.2f * u, center = Offset(91.5f * u, 11f * u))
        drawCircle(color = ArmHub, radius = 2.3f * u, center = Offset(91.5f * u, 11f * u))
    }
}
