package com.qingning.phonemusic.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.ui.unit.Constraints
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
 * 滚动歌词：固定高度窗口 + 按行只画窗口附近的几行，靠每一行的 offset 平移。
 *
 * 长行处理（2026-12-27）：
 *  - 以前每行固定单行 `maxLines = 1` + 省略号，英文长句在手机上会被截断；
 *  - 现在按可用宽度用 [TextMeasurer] 预量每一行（先按单行量宽度，放得下就走快路径），
 *    超出宽度自动换行到 [maxLines] 行（默认 3 行，仍超出才省略）；行高随换行数自适应，
 *    滚动目标按「行高前缀和」计算像素偏移，长行不会和下一行重叠，也不会被窗口裁掉。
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
    /** 单行歌词最多换几行（超出仍用省略号）：全屏歌词页可传 4，播放页预览建议 2 */
    maxLines: Int = 3,
    emptyHint: String = "该曲目暂无歌词",
    /**
     * 形变进度：0f = 紧凑模式（播放页控件可见），1f = 沉浸模式（控件隐藏后的歌词页）。
     * 文字排版始终按「沉浸（大字号）」做一次，形变过程只用 graphicsLayer 缩放 + 行高/窗口高度插值，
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

    // 紧凑态：文字仍按大字号排版，靠缩放还原到小字号，所以行高同样按比例折算
    val activeCompactScale = (compactActiveSize.value / activeSize.value).coerceIn(0.05f, 1f)
    val idleCompactScale = (compactIdleSize.value / activeSize.value).coerceIn(0.05f, 1f)
    val idleExpandedScale = (idleSize.value / activeSize.value).coerceIn(0.05f, 1f)
    // 译文附加缩放：沉浸→紧凑时译文字号相对原文的比例变化
    val transExtraCompact = if (hasTranslation && translationSize.value > 0f) {
        ((compactTranslationSize.value / translationSize.value) / activeCompactScale).coerceIn(0.5f, 1.8f)
    } else 1f
    val gapPx = with(density) { 4.dp.toPx() }
    val lineHeightPx = with(density) { lineHeight.toPx() }
    val compactLineHeightPx = with(density) { compactLineHeight.toPx() }

    val viewportNow = lerpDp(
        compactLineHeight * compactViewportLines,
        lineHeight * viewportLines,
        t,
    )

    BoxWithConstraints(
        modifier
            .height(viewportNow)
            .clipToBounds()
    ) {
        val widthPx = if (constraints.hasBoundedWidth) constraints.maxWidth else 0

        // 逐行按可用宽度预量：先按单行量宽度，放得下直接用单行高度（大部分中文歌词走这条快路径）；
        // 放不下再按约束宽度换行量（最多 maxLines 行），得到这一行的真实排版高度。
        val metrics = remember(
            lyrics, widthPx, activeSize, activeLineHeight, translationSize, translationLineHeight,
            maxLines, hasTranslation, density, measurer,
        ) {
            val textStyle = rowTextStyle.copy(
                fontSize = activeSize,
                lineHeight = activeLineHeight,
                fontWeight = FontWeight.W600,
            )
            val transStyle = rowTextStyle.copy(
                fontSize = translationSize,
                lineHeight = translationLineHeight,
            )
            fun measurePx(text: String, style: TextStyle): Float {
                if (widthPx <= 0) {
                    return measurer.measure(AnnotatedString(text), style = style, softWrap = false, maxLines = 1).size.height.toFloat()
                }
                val one = measurer.measure(AnnotatedString(text), style = style, softWrap = false, maxLines = 1)
                if (one.size.width <= widthPx) return one.size.height.toFloat()
                val wrapped = measurer.measure(
                    text = AnnotatedString(text),
                    style = style,
                    overflow = TextOverflow.Ellipsis,
                    softWrap = true,
                    maxLines = maxLines,
                    constraints = Constraints(maxWidth = widthPx),
                )
                return wrapped.size.height.toFloat()
            }
            Array(lyrics.size) { i ->
                val line = lyrics[i]
                val textH = measurePx(line.text, textStyle)
                val tr = line.translation
                val transH = if (hasTranslation && !tr.isNullOrBlank()) measurePx(tr, transStyle) else 0f
                floatArrayOf(textH, transH)
            }
        }

        val n = lyrics.size
        // 每行在「沉浸态」与「紧凑态」下的视觉高度（紧凑态 = 沉浸态排版 × 缩放 + 译文附加缩放）
        val expandedH = FloatArray(n)
        val compactH = FloatArray(n)
        for (i in 0 until n) {
            val textH = metrics[i][0]
            val transH = metrics[i][1]
            expandedH[i] = maxOf(lineHeightPx, textH + transH + gapPx)
            compactH[i] = maxOf(
                compactLineHeightPx,
                textH * activeCompactScale + transH * activeCompactScale * transExtraCompact + gapPx,
            )
        }
        val heights = FloatArray(n)
        val prefix = FloatArray(n + 1)
        for (i in 0 until n) {
            val h = lerpFloat(compactH[i], expandedH[i], t)
            heights[i] = h
            prefix[i + 1] = prefix[i] + h
        }
        val viewportPx = with(density) { viewportNow.toPx() }
        val totalPx = prefix[n]
        val maxScroll = (totalPx - viewportPx).coerceAtLeast(0f)
        val targetScroll = (prefix[idx] + heights[idx] * 0.5f - viewportPx * 0.5f).coerceIn(0f, maxScroll)

        val activeScaleNow = lerpFloat(activeCompactScale, 1f, t)
        val idleScaleNow = lerpFloat(idleCompactScale, idleExpandedScale, t)
        val transExtraNow = lerpFloat(transExtraCompact, 1f, t)

        // 滚动动画的是像素偏移：临界阻尼 spring（不回弹），大约 0.6~0.7s 柔和滑到位；
        // 形变过程中目标位置每帧连续变化，直接跟住即可（不再叠加 spring，避免每帧重启弹簧拖慢）
        val scroll = remember { Animatable(targetScroll) }
        LaunchedEffect(targetScroll, t) {
            val morphing = t > 0.001f && t < 0.999f
            val snapThreshold = lineHeightPx * 2.5f
            if (morphing || abs(targetScroll - scroll.value) > snapThreshold) {
                scroll.snapTo(targetScroll)
            } else {
                scroll.animateTo(
                    targetValue = targetScroll,
                    animationSpec = spring(
                        dampingRatio = 1f,
                        stiffness = 68f,
                        visibilityThreshold = 0.5f,
                    ),
                )
            }
        }

        val activeAlpha = 0.98f
        // 只渲染窗口上下各多留一个窗口高度：足够覆盖最多 2.5 行的滑动过程（更大的跳转直接落位）。
        // 窗口按目标位置算（不读 scroll.value），滚动动画期间不会整块每帧重组。
        val winStart = targetScroll - viewportPx
        val winEnd = targetScroll + viewportPx * 2f

        for (i in 0 until n) {
            val top = prefix[i]
            val bottom = top + heights[i]
            if (bottom < winStart || top > winEnd) continue
            // 按歌词下标固定组合身份：滚动 / 形变时窗口增减不会把各行的动画状态错位到别的行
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
                        .offset { IntOffset(0, (top - scroll.value).roundToInt()) }
                        .height(with(density) { heights[i].toDp() })
                        .graphicsLayer {
                            val s = idleScaleNow + (activeScaleNow - idleScaleNow) * act
                            scaleX = s
                            scaleY = s
                            alpha = baseAlpha + (activeAlpha - baseAlpha) * act
                        },
                ) {
                    // unbounded：让多行文字按自然高度完整排版，不被行距的固定高度二次压缩/裁切
                    Column(
                        Modifier
                            .fillMaxWidth()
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
                            textAlign = TextAlign.Center,
                            maxLines = maxLines,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        if (showTranslation) {
                            line.translation?.takeIf { it.isNotBlank() }?.let { tr ->
                                Text(
                                    tr,
                                    fontSize = translationSize,
                                    lineHeight = translationLineHeight,
                                    color = Color.White.copy(alpha = 0.62f),
                                    style = rowTextStyle,
                                    textAlign = TextAlign.Center,
                                    maxLines = maxLines,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .then(
                                            if (transExtraNow != 1f) {
                                                Modifier.graphicsLayer {
                                                    scaleX = transExtraNow
                                                    scaleY = transExtraNow
                                                }
                                            } else Modifier
                                        ),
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
