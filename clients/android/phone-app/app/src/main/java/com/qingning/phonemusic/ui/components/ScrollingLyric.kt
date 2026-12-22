package com.qingning.phonemusic.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.qingning.phonemusic.data.Lrc
import com.qingning.phonemusic.data.LyricLine
import com.qingning.phonemusic.ui.theme.FnColor
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 滚动歌词：固定高度窗口 + 按索引只画窗口附近的几行，靠每一行的 offset 平移。
 *
 * 平滑策略：
 *  - 换行时机：播放器进度 300ms 才写一次，直接用会慢半拍；这里在组件内部按帧外推
 *    （基准位置 + 已播放时长，暂停时不外推），换行跟画面同步，不再一顿一顿。
 *  - 滚动：临界阻尼 spring 滑到新位置（不回弹、无硬停）；跨多行的跳转（换歌/跳进度）直接落位。
 *  - 每行字号/明暗：所有行按当前行字号排版，非当前行用 graphicsLayer 缩放 + 透明度过渡
 *    （只在绘制阶段读动画值，不触发文字重新排版，弱盒子也能每帧跟手）。
 *
 * [positionMs] / [playing] 传 lambda 而不是值：进度每 300ms 刷新一次，直接传值会让调用方
 * （播放页 / 全屏歌词页）跟着不停重组；lambda 只在歌词组件自己的帧循环里读状态。
 */
@Composable
fun ScrollingLyric(
    lyrics: List<LyricLine>,
    positionMs: () -> Long,
    playing: () -> Boolean = { false },
    modifier: Modifier = Modifier,
    visibleLines: Int = 4,
    /** 可视窗口高度（单位：行数），可以带小数（如 3.5 行）；默认等于 [visibleLines] */
    viewportLines: Float = visibleLines.toFloat(),
    lineHeight: Dp = 36.dp,
    activeSize: TextUnit = 18.sp,
    idleSize: TextUnit = 15.sp,
    activeLineHeight: TextUnit = 26.sp,
    idleLineHeight: TextUnit = 23.sp,
    translationSize: TextUnit = 13.sp,
    translationLineHeight: TextUnit = 19.sp,
    showTranslation: Boolean = false,
    emptyHint: String = "该曲目暂无歌词",
    /**
     * 形变进度：0f = 紧凑模式（播放页控件可见），1f = 沉浸模式（控件隐藏后的歌词页）。
     * 文字排版始终按「沉浸（大字号）」做一次，形变过程只用 graphicsLayer 缩放 + 行距/窗口高度插值，
     * 不会再触发文字重排，弱盒子上也能逐帧跟手。
     */
    expand: Float = 1f,
    compactViewportLines: Float = viewportLines,
    compactLineHeight: Dp = lineHeight,
    compactActiveSize: TextUnit = activeSize,
    compactIdleSize: TextUnit = idleSize,
    compactTranslationSize: TextUnit = translationSize,
) {
    if (lyrics.isEmpty()) {
        // 无歌词占位也要跟着形变走：紧凑态只有 4 行高度，否则会把下方控制栏挤扁
        val emptyT = expand.coerceIn(0f, 1f)
        val emptyHeight = lerpDp(
            compactLineHeight * compactViewportLines,
            lineHeight * viewportLines,
            emptyT,
        )
        Box(
            modifier.height(emptyHeight),
            contentAlignment = Alignment.Center,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    "暂无歌词",
                    fontSize = 20.sp,
                    lineHeight = 28.sp,
                    fontWeight = FontWeight.W700,
                    color = Color.White.copy(alpha = 0.90f),
                )
                Text(
                    emptyHint,
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                    color = FnColor.Fg3,
                    textAlign = TextAlign.Center,
                )
            }
        }
        return
    }

    // 当前行：按帧外推播放位置（还没播到第一句时把第一句当当前行，否则整块全是淡字，像加载失败）
    var idx by remember(lyrics) {
        mutableIntStateOf(Lrc.indexAt(lyrics, positionMs()).coerceAtLeast(0))
    }
    LaunchedEffect(lyrics, positionMs, playing) {
        var basePos = positionMs()
        var baseAt = 0L
        while (true) {
            withFrameMillis { frame ->
                val cur = positionMs()
                if (cur != basePos) {
                    basePos = cur
                    baseAt = frame
                }
                val t = if (playing()) basePos + (frame - baseAt) else basePos
                val i = Lrc.indexAt(lyrics, t).coerceAtLeast(0)
                if (i != idx) idx = i
            }
        }
    }

    val t = expand.coerceIn(0f, 1f)
    val hasTranslation = showTranslation && lyrics.any { !it.translation.isNullOrBlank() }
    val density = LocalDensity.current
    val rowTextStyle = TextStyle(
        platformStyle = PlatformTextStyle(includeFontPadding = false),
        lineHeightStyle = LineHeightStyle(
            alignment = LineHeightStyle.Alignment.Center,
            trim = LineHeightStyle.Trim.None,
        ),
    )
    val measurer = rememberTextMeasurer()
    // 用「沉浸态」大字号排版，实测原文 / 译文单行真实高度（含字体上下留白），行距按两行实测高度 + 余量
    val activeTextDp = remember(measurer, activeSize, activeLineHeight, density) {
        with(density) {
            measurer.measure(
                AnnotatedString("青柠歌词"),
                style = rowTextStyle.copy(
                    fontSize = activeSize,
                    lineHeight = activeLineHeight,
                    fontWeight = FontWeight.W600,
                ),
            ).size.height.toDp()
        }
    }
    val transTextDp = remember(measurer, translationSize, translationLineHeight, density) {
        with(density) {
            measurer.measure(
                AnnotatedString("歌词译文"),
                style = rowTextStyle.copy(
                    fontSize = translationSize,
                    lineHeight = translationLineHeight,
                ),
            ).size.height.toDp()
        }
    }
    // 紧凑态原文真实高度（直接量，不靠缩放近似）
    val activeCompactTextDp = remember(measurer, compactActiveSize, activeLineHeight, density) {
        with(density) {
            measurer.measure(
                AnnotatedString("青柠歌词"),
                style = rowTextStyle.copy(
                    fontSize = compactActiveSize,
                    lineHeight = activeLineHeight,
                    fontWeight = FontWeight.W600,
                ),
            ).size.height.toDp()
        }
    }
    // 紧凑态译文真实高度（直接量，不靠缩放近似）
    val transCompactTextDp = remember(measurer, compactTranslationSize, translationLineHeight, density) {
        with(density) {
            measurer.measure(
                AnnotatedString("歌词译文"),
                style = rowTextStyle.copy(
                    fontSize = compactTranslationSize,
                    lineHeight = translationLineHeight,
                ),
            ).size.height.toDp()
        }
    }
    val expandedPitch = maxOf(
        lineHeight,
        activeTextDp + (if (hasTranslation) transTextDp else 0.dp) + 4.dp,
    )

    // 紧凑态：文字仍按大字号排版，靠缩放还原到小字号，所以行高同样按比例折算
    val activeCompactScale = (compactActiveSize.value / activeSize.value).coerceIn(0.05f, 1f)
    val idleCompactScale = (compactIdleSize.value / activeSize.value).coerceIn(0.05f, 1f)
    val idleExpandedScale = (idleSize.value / activeSize.value).coerceIn(0.05f, 1f)
    // 译文附加缩放：沉浸→紧凑时译文字号相对原文的比例变化，用实测高度之比推算
    val transExtraCompact = if (hasTranslation && transTextDp.value > 0f && activeTextDp.value > 0f) {
        ((transCompactTextDp.value / activeCompactTextDp.value) /
            (transTextDp.value / activeTextDp.value)).coerceIn(0.5f, 1.8f)
    } else 1f
    // 紧凑态行高：用直接量出的紧凑字号真实高度，不再靠缩放近似（近似在小字号时偏小导致译文被裁切）
    val compactNeed = activeCompactTextDp +
        (if (hasTranslation) transCompactTextDp else 0.dp) + 4.dp
    val compactPitch = maxOf(compactLineHeight, compactNeed)

    val pitch = lerpDp(compactPitch, expandedPitch, t)
    val viewportNow = lerpFloat(compactViewportLines, viewportLines, t)
    val activeScaleNow = lerpFloat(activeCompactScale, 1f, t)
    val idleScaleNow = lerpFloat(idleCompactScale, idleExpandedScale, t)
    val transExtraNow = lerpFloat(transExtraCompact, 1f, t)

    // 整数行数时当前行尽量落在窗口中段（4 行 = 第 2 行；7 行 = 正中），小数行数沿用居中偏移
    val expandedHalf = halfLines(viewportLines)
    val compactHalf = halfLines(compactViewportLines)
    val half = lerpFloat(compactHalf, expandedHalf, t)
    val maxStart = (lyrics.size - viewportNow).coerceAtLeast(0f)
    val start = (idx - half).coerceIn(0f, maxStart)

    val linePx = with(density) { pitch.toPx() }
    // 滚动动画的是「起始行」：临界阻尼 spring（不回弹），大约 0.6~0.7s 柔和滑到位；
    // 形变过程中目标位置每帧连续变化，直接跟住即可（不再叠加 spring，避免每帧重启弹簧拖慢）
    val scroll = remember { Animatable(start) }
    LaunchedEffect(start, t) {
        val morphing = t > 0.001f && t < 0.999f
        if (morphing || abs(start - scroll.value) > 2.5f) {
            scroll.snapTo(start)
        } else {
            scroll.animateTo(
                targetValue = start,
                animationSpec = spring(
                    dampingRatio = 1f,
                    stiffness = 68f,
                    visibilityThreshold = 0.001f,
                ),
            )
        }
    }

    val activeAlpha = 0.98f

    Box(
        modifier
            .height(pitch * viewportNow)
            .clipToBounds()
    ) {
        // 只渲染窗口上下各多留 3 行：足够覆盖最多 2.5 行的滑动过程（更大的跳转直接落位）
        val from = (start.toInt() - 3).coerceAtLeast(0)
        val to = ((start + viewportNow).toInt() + 3).coerceAtMost(lyrics.lastIndex)
        for (i in from..to) {
            // 按歌词下标固定组合身份：滚动 / 形变时 from 增减不会把各行的动画状态错位到别的行
            key(i) {
            val line = lyrics[i]
            val active = i == idx
            val dist = abs(i - idx)
            // 基础明暗取「非当前行」的档位：当前行由 act 从基础档平滑升到 activeAlpha（进入/离开都连续）
            val baseAlpha = if (dist <= 1) 0.42f else 0.22f
            // 0 → 1：1 = 当前行；只在绘制阶段读取（graphicsLayer lambda），不触发文字重排/重组
            val act by animateFloatAsState(
                targetValue = if (active) 1f else 0f,
                animationSpec = spring(dampingRatio = 1f, stiffness = 240f),
                label = "lyricLine$i",
            )
            Box(
                Modifier
                    .fillMaxWidth()
                    .offset { IntOffset(0, ((i - scroll.value) * linePx).roundToInt()) }
                    .height(pitch)
                    .graphicsLayer {
                        val s = idleScaleNow + (activeScaleNow - idleScaleNow) * act
                        scaleX = s
                        scaleY = s
                        alpha = baseAlpha + (activeAlpha - baseAlpha) * act
                    },
            ) {
                // unbounded：让两行文字按自然高度完整排版，不被行距的固定高度二次压缩/裁切
                Column(
                    Modifier
                        .align(Alignment.Center)
                        .wrapContentHeight(align = Alignment.CenterVertically, unbounded = true),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        line.text,
                        fontSize = activeSize,
                        lineHeight = activeLineHeight,
                        fontWeight = FontWeight.W600,
                        color = Color.White,
                        style = rowTextStyle,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (showTranslation) {
                        line.translation?.let { tr ->
                            Text(
                                tr,
                                fontSize = translationSize,
                                lineHeight = translationLineHeight,
                                color = Color.White.copy(alpha = 0.62f),
                                style = rowTextStyle,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = if (transExtraNow != 1f) {
                                    Modifier.graphicsLayer {
                                        scaleX = transExtraNow
                                        scaleY = transExtraNow
                                    }
                                } else Modifier,
                            )
                        }
                    }
                }
            }
            }
        }
    }
}

private fun lerpFloat(a: Float, b: Float, t: Float): Float = a + (b - a) * t

private fun lerpDp(a: Dp, b: Dp, t: Float): Dp = Dp(a.value + (b.value - a.value) * t)

private fun halfLines(lines: Float): Float =
    if (lines % 1f == 0f) ((lines.toInt() - 1) / 2).toFloat() else (lines - 1f) / 2f
