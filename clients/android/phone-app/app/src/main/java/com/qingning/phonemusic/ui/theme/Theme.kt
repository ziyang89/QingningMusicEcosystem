package com.qingning.phonemusic.ui.theme

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.spring
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

private val FnFont = FontFamily.SansSerif

/**
 * 平板字阶。主要文字 32sp、次要 24sp，最小不低于 13sp。
 * 固定 density=1.5 + fontScale=1 后，sp 与 dp 等价（32sp = 48px @1080p）。
 */
/**
 * Compose 1.7 起 includeFontPadding 默认关闭，中文（尤其 MIUI 的 MiSans）字底会被裁掉一截。
 * 平板端字大、字号多档，统一开启 padding 换取「字永远完整」，行高已按 1.4~1.5 倍给足，不会挤。
 */
private fun t(weight: FontWeight, size: Int, lineHeight: Int, ls: Double = 0.0) = TextStyle(
    fontFamily = FnFont,
    fontWeight = weight,
    fontSize = size.sp,
    lineHeight = lineHeight.sp,
    letterSpacing = ls.sp,
    platformStyle = PlatformTextStyle(includeFontPadding = true),
)

val FnTypography = Typography(
    displayLarge = t(FontWeight.W800, 64, 70, -1.5),
    displayMedium = t(FontWeight.W800, 48, 54, -1.0),
    displaySmall = t(FontWeight.W700, 40, 46, -0.6),

    headlineLarge = t(FontWeight.W700, 36, 42, -0.4),
    headlineMedium = t(FontWeight.W700, 32, 38, -0.2),
    headlineSmall = t(FontWeight.W700, 28, 34),

    titleLarge = t(FontWeight.W600, 24, 30),
    titleMedium = t(FontWeight.W600, 20, 26),
    titleSmall = t(FontWeight.W600, 18, 24),

    bodyLarge = t(FontWeight.W400, 18, 26),
    bodyMedium = t(FontWeight.W400, 16, 23),
    bodySmall = t(FontWeight.W400, 14, 20),

    labelLarge = t(FontWeight.W600, 17, 22),
    labelMedium = t(FontWeight.W600, 15, 20),
    labelSmall = t(FontWeight.W600, 13, 17),
)

/**
 * M3E 动效：spatial（位置/尺寸，允许回弹）与 effects（颜色/透明度，不允许回弹）分开。
 * 具体的位移/缩放曲线在各调用点用 tween + 下面三条 M3 曲线写，这里只留跨页面复用的两条。
 */
object FnMotion {
    /** effects 类（颜色）用弹簧：不允许回弹，到位即停 */
    val EffectsColor: SpringSpec<Color> = spring(dampingRatio = 1f, stiffness = 1100f)

    /** M3 Emphasized 曲线：页面/覆盖层进出场用（快起慢停，带一点「甩出去」的感觉） */
    val EaseEmphasized = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)
    /** M3 Emphasized 加速曲线：退场/收起用（慢起快出） */
    val EaseEmphasizedIn = CubicBezierEasing(0.3f, 0f, 0.8f, 0.15f)
    /** M3 Standard 曲线：普通淡入淡出 */
    val EaseStandard = CubicBezierEasing(0.2f, 0f, 0f, 1f)
}

@Composable
fun FnMusicTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = FnDarkScheme,
        typography = FnTypography,
        shapes = FnShapes,
        content = content,
    )
}
