package com.qingning.tvmusic.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/**
 * 色板：以飞牛 Logo 的猩红 #E8263F 为种子生成的深色极性方案。
 * 薄荷绿只用于表达「NAS 已连接 / 焦点」，不与告警色混用。
 */
object FnColor {
    val Ink = Color(0xFF0A090B)
    val Ink2 = Color(0xFF100D11)
    val ContainerLow = Color(0xFF1B161C)
    val Container = Color(0xFF221C24)
    val ContainerHigh = Color(0xFF2A242D)
    val ContainerHighest = Color(0xFF3A323A)

    val Line2 = Color(0xFF3A323A)

    val Fg = Color(0xFFF1E9EC)
    val Fg2 = Color(0xFFB9AEB3)
    val Fg3 = Color(0xFF9A9096) // TV：三级文字提亮，叠在柔光玻璃上仍满足 4.5:1

    val Brand = Color(0xFFFF4D6A)
    val BrandSoft = Color(0xFFFFB1B9)
    val OnBrand = Color(0xFF4A0A18)
    val BrandDeep = Color(0xFFE8263F)

    val Mint = Color(0xFFA9D8C7)
    val OnMint = Color(0xFF10312A)
    val Sand = Color(0xFFF0C6A8)
    val Alarm = Color(0xFFFFB4AB)

    /**
     * 内容卡是「实心一档灰」，不是玻璃 —— 车机 QQ 音乐只有浮层（搜索框、选中 tab、
     * 播放胶囊、圆形按钮）才做玻璃，卡片一律实心，靠亮度差分层。
     * 全部做成玻璃会糊成一片，反而看不出层次。
     */
    val Card = Color(0xFF1C1B21)

    /** 推荐位的彩色大卡：品牌红压暗成底色，白字压得住 */
    val ForYouTop = Color(0xFFB01F33)
    val ForYouBottom = Color(0xFF6E1322)
    val Cool = Color(0xFF5E7AC4)
    val CoolDeep = Color(0xFF3F5695)
    val Warm = Color(0xFF6B4A32)
    val WarmDeep = Color(0xFF3E2A1D)
}

val FnDarkScheme = darkColorScheme(
    primary = FnColor.Brand,
    onPrimary = FnColor.OnBrand,
    primaryContainer = FnColor.BrandSoft,
    onPrimaryContainer = Color(0xFF5C1220),
    inversePrimary = FnColor.BrandDeep,

    secondary = FnColor.Sand,
    onSecondary = Color(0xFF3B2A1B),
    secondaryContainer = Color(0xFF3A2E24),
    onSecondaryContainer = FnColor.Sand,

    tertiary = FnColor.Mint,
    onTertiary = FnColor.OnMint,
    tertiaryContainer = Color(0xFF20362F),
    onTertiaryContainer = FnColor.Mint,

    background = FnColor.Ink2,
    onBackground = FnColor.Fg,
    surface = FnColor.Ink2,
    onSurface = FnColor.Fg,
    surfaceVariant = FnColor.Container,
    onSurfaceVariant = FnColor.Fg2,
    surfaceTint = FnColor.Brand,

    surfaceBright = FnColor.ContainerHigh,
    surfaceDim = FnColor.Ink,
    surfaceContainerLowest = FnColor.Ink,
    surfaceContainerLow = FnColor.ContainerLow,
    surfaceContainer = FnColor.Container,
    surfaceContainerHigh = FnColor.ContainerHigh,
    surfaceContainerHighest = FnColor.ContainerHighest,

    inverseSurface = FnColor.Fg,
    inverseOnSurface = FnColor.Ink,

    error = FnColor.Alarm,
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),

    outline = FnColor.Fg3,
    outlineVariant = FnColor.Line2,
    scrim = Color(0xFF000000),
)

/** M3E 形状阶：4 / 12 / 16 / 20 / 28 / 32 / full */
object FnShape {
    val Xs = RoundedCornerShape(4.dp)
    val Sm = RoundedCornerShape(12.dp)
    val Md = RoundedCornerShape(16.dp)
    val Lg = RoundedCornerShape(20.dp)
    val Xl = RoundedCornerShape(28.dp)
    val Xxl = RoundedCornerShape(32.dp)
    val Full = RoundedCornerShape(percent = 50)
}

val FnShapes = Shapes(
    extraSmall = FnShape.Xs,
    small = FnShape.Sm,
    medium = FnShape.Md,
    large = FnShape.Lg,
    extraLarge = FnShape.Xxl,
)

/** 车机尺寸：触控目标 76dp，主要文字 32dp，次要 24dp */
object Dim {
    /** 顶栏：QQ 音乐式 logo + 搜索胶囊 + tab */
    val TopBar = 84.dp
    /** 左侧常驻「正在播放」栏 */
    val Rail = 380.dp
    val Gutter = 36.dp
    /** 播放队列抽屉 */
    val Drawer = 452.dp
}
