package com.qingning.tvmusic.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.qingning.tvmusic.ui.theme.FnColor
import com.qingning.tvmusic.ui.theme.FnShape

/**
 * 柔光玻璃（soft glass）。
 *
 * 车机 QQ 音乐的浮层不是「磨砂模糊」，是三层极低对比度叠出来的：
 *  1. 底色比背景亮一档，几乎透明（白 4%–10%）
 *  2. 描边方向性高光 —— 左上边缘亮 24%，延到右下衰减到 4%，看起来像玻璃边缘折光
 *  3. 顶部内高光 + 底部略沉，模拟光从上方来
 *
 * 真实 backdrop blur 在 Compose 下没有原生 API（Modifier.blur 只糊自身），
 * 而且车机 SoC 上逐帧模糊开销高。这里用渐变模拟，观感一致、零性能代价。
 */
/** 胶囊形状（50% 圆角）：每次重建都 new 一个没必要，复用同一个实例 */
private val PillShape = RoundedCornerShape(percent = 50)

object Glass {
    /** 面板填充：垂直渐变，顶亮底沉 */
    val Fill = Brush.verticalGradient(
        0.0f to Color.White.copy(alpha = 0.105f),
        0.55f to Color.White.copy(alpha = 0.062f),
        1.0f to Color.White.copy(alpha = 0.040f),
    )

    /** 强一档，用于浮在最上层的控件（播放胶囊） */
    val FillStrong = Brush.verticalGradient(
        0.0f to Color.White.copy(alpha = 0.135f),
        0.5f to Color.White.copy(alpha = 0.078f),
        1.0f to Color.White.copy(alpha = 0.052f),
    )

    /** 弱一档，用于大面积背景面板（列表底） */
    val FillSoft = Brush.verticalGradient(
        0.0f to Color.White.copy(alpha = 0.072f),
        1.0f to Color.White.copy(alpha = 0.030f),
    )

    /** 方向性描边：左上亮 → 右下几乎消失 */
    val Stroke = Brush.linearGradient(
        0.00f to Color.White.copy(alpha = 0.30f),
        0.28f to Color.White.copy(alpha = 0.085f),
        0.62f to Color.White.copy(alpha = 0.045f),
        1.00f to Color.White.copy(alpha = 0.075f),
    )

    /** 胶囊专用：更细更亮，QQ 音乐实测的长条胶囊就是这个量级 */
    val StrokePill = Brush.linearGradient(
        0.00f to Color.White.copy(alpha = 0.30f),
        0.22f to Color.White.copy(alpha = 0.10f),
        0.70f to Color.White.copy(alpha = 0.045f),
        1.00f to Color.White.copy(alpha = 0.085f),
    )

    /** 顶部一条内高光，压在填充上，肉眼看到的「玻璃厚度」 */
    val TopSheen = Brush.verticalGradient(
        0.0f to Color.White.copy(alpha = 0.085f),
        0.30f to Color.White.copy(alpha = 0.018f),
        1.0f to Color.Transparent,
    )
}

/**
 * 氛围底色：整屏跟着封面变色。
 * 三层大半径径向渐变 + 上下压暗，保证白字对比度不受封面影响。
 */
@Composable
fun AmbientBackground(
    seed: Color,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    val tint by animateColorAsState(seed, tween(1100), label = "ambientSeed")

    // 二次色：色相不变、略偏冷，制造两团光不重样的层次
    val second = Color(
        red = (tint.red * 0.72f + 0.10f).coerceIn(0f, 1f),
        green = (tint.green * 0.66f + 0.09f).coerceIn(0f, 1f),
        blue = (tint.blue * 0.86f + 0.14f).coerceIn(0f, 1f),
    )

    Box(modifier.background(Color(0xFF070709))) {
        // 5 层全屏渐变单独缓存进 RenderNode：列表滚动/焦点变化时不再每帧重画 1080p 全屏渐变
        Canvas(Modifier.matchParentSize().graphicsLayer()) {
            val w = size.width
            val h = size.height

            drawRect(
                Brush.radialGradient(
                    0.0f to tint.copy(alpha = 0.52f),
                    0.42f to tint.copy(alpha = 0.20f),
                    1.0f to Color.Transparent,
                    center = Offset(w * 0.26f, h * 0.22f),
                    radius = w * 0.82f,
                )
            )
            drawRect(
                Brush.radialGradient(
                    0.0f to second.copy(alpha = 0.44f),
                    0.50f to second.copy(alpha = 0.15f),
                    1.0f to Color.Transparent,
                    center = Offset(w * 0.90f, h * 0.74f),
                    radius = w * 0.66f,
                )
            )
            drawRect(
                Brush.radialGradient(
                    0.0f to tint.copy(alpha = 0.22f),
                    1.0f to Color.Transparent,
                    center = Offset(w * 0.62f, h * 1.05f),
                    radius = w * 0.60f,
                )
            )
            // 顶部/底部压暗，白字在任何封面上都读得清
            drawRect(
                Brush.verticalGradient(
                    0.0f to Color.Black.copy(alpha = 0.52f),
                    1.0f to Color.Transparent,
                    startY = 0f,
                    endY = h * 0.42f,
                )
            )
            drawRect(
                Brush.verticalGradient(
                    0.0f to Color.Transparent,
                    1.0f to Color.Black.copy(alpha = 0.46f),
                    startY = h * 0.58f,
                    endY = h,
                )
            )
        }
        content()
    }
}

/** 柔光玻璃面板：卡片、容器、抽屉都走这里 */
@Composable
fun GlassPanel(
    modifier: Modifier = Modifier,
    shape: Shape = FnShape.Xxl,
    soft: Boolean = false,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(
        modifier
            .clip(shape)
            .background(if (soft) Glass.FillSoft else Glass.Fill)
            .background(Glass.TopSheen)
            .border(1.dp, Glass.Stroke, shape),
        content = content,
    )
}

/** 悬浮玻璃胶囊：QQ 音乐播放条 / 顶部 tab 选中态 */
@Composable
fun GlassPill(
    modifier: Modifier = Modifier,
    height: Dp? = null,
    strong: Boolean = true,
    content: @Composable BoxScope.() -> Unit,
) {
    val shape = PillShape
    Box(
        modifier
            .then(if (height != null) Modifier.height(height) else Modifier)
            .clip(shape)
            .background(if (strong) Glass.FillStrong else Glass.FillSoft)
            .background(Glass.TopSheen)
            .border(1.dp, Glass.StrokePill, shape),
        contentAlignment = Alignment.Center,
        content = content,
    )
}

/** 圆形/胶囊玻璃图标键：统一焦点环，命中区 ≥ 76dp */
@Composable
fun GlassIcon(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 76.dp,
    shape: Shape = FnShape.Full,
    content: @Composable BoxScope.() -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    Box(
        modifier
            .size(size)
            .pressScale(interaction)
            .clip(shape)
            .background(Glass.Fill)
            .background(Glass.TopSheen)
            .border(1.dp, Glass.Stroke, shape)
            .border(2.dp, if (focused) FnColor.Mint else Color.Transparent, shape)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .focusable(interactionSource = interaction),
        contentAlignment = Alignment.Center,
        content = content,
    )
}

/** 无底玻璃按钮：只靠图标 + 焦点环，用于胶囊内部 */
@Composable
fun GlassGhost(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 76.dp,
    content: @Composable BoxScope.() -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    Box(
        modifier
            .size(size)
            .pressScale(interaction, pressedScale = 0.88f)
            .clip(FnShape.Full)
            .border(2.dp, if (focused) FnColor.Mint else Color.Transparent, FnShape.Full)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .focusable(interactionSource = interaction),
        contentAlignment = Alignment.Center,
        content = content,
    )
}
