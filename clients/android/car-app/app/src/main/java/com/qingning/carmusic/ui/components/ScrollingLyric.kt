package com.qingning.carmusic.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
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
import com.qingning.carmusic.data.Lrc
import com.qingning.carmusic.data.LyricLine
import com.qingning.carmusic.ui.theme.FnColor
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 滚动歌词：固定高度窗口 + 按行只画窗口附近的几行，靠每一行的 offset 平移。
 *
 * 长行处理（2026-12-27）：以前每行固定单行 + 省略号，英文长句会被截断；现在按可用宽度预量每一行，
 * 超出宽度自动换行到 [maxLines] 行（仍超出才省略），行高随换行数自适应，滚动按「行高前缀和」像素定位。
 * 驾驶态 `visibleLines = 1` 时窗口高度会随当前行换行数增长（平滑过渡），避免两行歌词被裁掉。
 *
 * [positionMs] 传 lambda 而不是 Long：进度每 300ms 刷新一次，直接传值会让调用方
 * （播放页 / 左栏 / 驾驶态整页）跟着每 300ms 重组一次；lambda 只在歌词组件自己这里读状态，
 * 重组范围就缩到歌词这一块。
 */
@Composable
fun ScrollingLyric(
    lyrics: List<LyricLine>,
    positionMs: () -> Long,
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
    /** 单行歌词最多换几行（超出仍用省略号） */
    maxLines: Int = 2,
    emptyHint: String = "该曲目在服务端没有歌词文件",
) {
    if (lyrics.isEmpty()) {
        Box(
            modifier.height(lineHeight * viewportLines),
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

    // 进度每 300ms 写一次，但「当前行」几秒才变一次：用 derivedStateOf 把依赖收敛到行下标，
    // 只有真的换行时才重组歌词；否则整块歌词 3.3 次/秒白重组一遍（左栏在播放页底下也照样跑）。
    // 还没播到第一句时把第一句当当前行，否则整块全是 0.22 的淡字，像加载失败
    val idxState = remember(lyrics, positionMs) {
        derivedStateOf { Lrc.indexAt(lyrics, positionMs()).coerceAtLeast(0) }
    }
    val idx = idxState.value
    val density = LocalDensity.current
    val rowTextStyle = TextStyle(
        platformStyle = PlatformTextStyle(includeFontPadding = false),
        lineHeightStyle = LineHeightStyle(
            alignment = LineHeightStyle.Alignment.Center,
            trim = LineHeightStyle.Trim.None,
        ),
    )
    val measurer = rememberTextMeasurer()
    val gapPx = with(density) { 4.dp.toPx() }
    val lineHeightPx = with(density) { lineHeight.toPx() }
    val hasTranslation = showTranslation && lyrics.any { !it.translation.isNullOrBlank() }

    BoxWithConstraints(modifier.fillMaxWidth()) {
        val widthPx = if (constraints.hasBoundedWidth) constraints.maxWidth else 0
        // 每行量出「当前行字号」与「非当前行字号」两种排版高度（含译文）
        val metrics = remember(
            lyrics, widthPx, activeSize, activeLineHeight, idleSize, idleLineHeight,
            translationSize, translationLineHeight, maxLines, hasTranslation, density, measurer,
        ) {
            val activeStyle = rowTextStyle.copy(
                fontSize = activeSize,
                lineHeight = activeLineHeight,
                fontWeight = FontWeight.W700,
            )
            val idleStyle = rowTextStyle.copy(
                fontSize = idleSize,
                lineHeight = idleLineHeight,
                fontWeight = FontWeight.W500,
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
                val tr = line.translation
                val transH = if (hasTranslation && !tr.isNullOrBlank()) measurePx(tr, transStyle) else 0f
                floatArrayOf(
                    maxOf(lineHeightPx, measurePx(line.text, activeStyle) + transH + gapPx),
                    maxOf(lineHeightPx, measurePx(line.text, idleStyle) + transH + gapPx),
                )
            }
        }

        val n = lyrics.size
        val heights = FloatArray(n)
        val prefix = FloatArray(n + 1)
        for (i in 0 until n) {
            val h = if (i == idx) metrics[i][0] else metrics[i][1]
            heights[i] = h
            prefix[i + 1] = prefix[i] + h
        }
        val baseViewportPx = with(density) { (lineHeight * viewportLines).toPx() }
        // 单行槽位（驾驶态）遇到换行时窗口跟着变高，保证当前行完整可见
        val viewportPx = maxOf(baseViewportPx, heights[idx] + gapPx)
        val maxScroll = (prefix[n] - viewportPx).coerceAtLeast(0f)
        val targetScroll = (prefix[idx] + heights[idx] * 0.5f - viewportPx * 0.5f).coerceIn(0f, maxScroll)

        // 动画的是像素偏移而不是行号：行高不一致时也能准确停在当前行居中位置
        val scrollState = animateFloatAsState(
            targetValue = targetScroll,
            animationSpec = tween(durationMillis = 440, easing = FastOutSlowInEasing),
            label = "lyricScroll",
        )
        val viewportH by animateDpAsState(
            targetValue = with(density) { viewportPx.toDp() },
            animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
            label = "lyricViewport",
        )

        Box(
            Modifier
                .fillMaxWidth()
                .height(viewportH)
                .clipToBounds()
        ) {
            // 只渲染窗口上下各多留一个窗口高度：足够覆盖 1 行的滑动过程；更大的跳转由 tween 经过，留足余量
            val winStart = targetScroll - viewportPx
            val winEnd = targetScroll + viewportPx * 2f
            for (i in 0 until n) {
                val top = prefix[i]
                val bottom = top + heights[i]
                if (bottom < winStart || top > winEnd) continue
                val line = lyrics[i]
                val active = i == idx
                val dist = abs(i - idx)
                val alpha = when {
                    active -> 0.98f
                    dist == 1 -> 0.42f
                    else -> 0.22f
                }
                Column(
                    Modifier
                        .fillMaxWidth()
                        .offset { IntOffset(0, (top - scrollState.value).roundToInt()) }
                        .height(with(density) { heights[i].toDp() }),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        line.text,
                        fontSize = if (active) activeSize else idleSize,
                        lineHeight = if (active) activeLineHeight else idleLineHeight,
                        fontWeight = if (active) FontWeight.W700 else FontWeight.W500,
                        color = Color.White.copy(alpha = alpha),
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
                                color = Color.White.copy(alpha = if (active) 0.62f else alpha * 0.5f),
                                style = rowTextStyle,
                                textAlign = TextAlign.Center,
                                maxLines = maxLines,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
            }
        }
    }
}
