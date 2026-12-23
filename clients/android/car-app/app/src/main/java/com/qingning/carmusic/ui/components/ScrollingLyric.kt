package com.qingning.carmusic.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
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
 * 滚动歌词：固定高度窗口 + 按索引只画窗口附近的几行，靠每一行的 offset 平移。
 *
 * 早期写法是把整列歌词塞进一个 `graphicsLayer { translationY = -offset }` 平移。
 * 列被 Box 的高度约束成「窗口高度」，Layer 只保留窗口大小，
 * 平移几行之后后面的歌词就画不出来 —— 表现就是「只会显示前面几句，后面就没了」。
 * 现在改成按 `i - pos` 算每一行的位置单独摆放，窗口外的行由外框 clipToBounds 裁掉。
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
    // 窗口按「行」算，支持 3.5 行这种小数：让当前行落在窗口正中间，上下各露一部分
    val half = (viewportLines - 1f) / 2f
    val maxStart = (lyrics.size - viewportLines).coerceAtLeast(0f)
    val start = (idx - half).coerceIn(0f, maxStart)

    val linePx = with(LocalDensity.current) { lineHeight.toPx() }
    // 动画的是「起始行」而不是像素：pos 从旧的 start 滑到新的 start
    val pos by animateFloatAsState(
        targetValue = start,
        animationSpec = tween(durationMillis = 440, easing = FastOutSlowInEasing),
        label = "lyricScroll",
    )

    Box(
        modifier
            .height(lineHeight * viewportLines)
            .clipToBounds()
    ) {
        // 只渲染窗口上下各多留一行，足够覆盖 1 行的滑动过程；其余行没必要画
        val from = (start.toInt() - 2).coerceAtLeast(0)
        val to = ((start + viewportLines).toInt() + 2).coerceAtMost(lyrics.lastIndex)
        for (i in from..to) {
            val line = lyrics[i]
            val active = i == idx
            val dist = abs(i - idx)
            val alpha = when {
                active -> 0.98f
                dist == 1 -> 0.42f
                else -> 0.22f
            }
            val y = ((i - pos) * linePx).roundToInt()
            Column(
                Modifier
                    .fillMaxWidth()
                    .offset { IntOffset(0, y) }
                    .height(lineHeight),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    line.text,
                    fontSize = if (active) activeSize else idleSize,
                    lineHeight = if (active) activeLineHeight else idleLineHeight,
                    fontWeight = if (active) FontWeight.W700 else FontWeight.W500,
                    color = Color.White.copy(alpha = alpha),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (showTranslation) {
                    line.translation?.let { tr ->
                        Text(
                            tr,
                            fontSize = translationSize,
                            lineHeight = translationLineHeight,
                            color = Color.White.copy(alpha = if (active) 0.62f else alpha * 0.5f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}
