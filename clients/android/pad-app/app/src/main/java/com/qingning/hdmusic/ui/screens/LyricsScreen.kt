package com.qingning.hdmusic.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.qingning.hdmusic.data.OnlineAssets
import com.qingning.hdmusic.data.model.Track
import com.qingning.hdmusic.ui.HdViewModel
import com.qingning.hdmusic.ui.components.AlbumArt
import com.qingning.hdmusic.ui.components.AmbientBackground
import com.qingning.hdmusic.ui.components.ScrollingLyric
import com.qingning.hdmusic.ui.components.trackSwap
import com.qingning.hdmusic.ui.theme.FnColor

/**
 * 平板沉浸歌词页：TV 版歌词页「隐藏控件后的沉浸态」设计 ——
 * 左 7 行大字号滚动歌词（原文 + 译文），右类 CD 光盘封面（缓慢转圈）；不放任何控制件，返回键退出。
 */
@Composable
fun LyricsScreen(vm: HdViewModel, seed: Color = Color(0xFF3A2430)) {
    val track = vm.current

    AmbientBackground(seed, Modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.22f))
                // 覆盖层拦截全部触摸，避免穿透到下面的主界面（音乐库列表等）
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            val e = awaitPointerEvent(PointerEventPass.Main)
                            e.changes.forEach { it.consume() }
                        }
                    }
                },
        ) {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val art = minOf(maxHeight * 0.78f, maxWidth * 0.30f)

                Row(
                    Modifier.fillMaxSize().padding(start = 56.dp, end = 56.dp, top = 16.dp, bottom = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // 左：歌名/歌手 + 7 行沉浸滚动歌词（与 TV 版隐藏控件后的参数一致）
                    Box(
                        Modifier.weight(1f).fillMaxHeight(),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(
                            Modifier.fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            AnimatedContent(
                                targetState = track,
                                transitionSpec = trackSwap(),
                                label = "lyricTitle",
                            ) { t ->
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text(
                                        t.title,
                                        fontSize = 34.sp,
                                        lineHeight = 44.sp,
                                        fontWeight = FontWeight.W700,
                                        color = FnColor.Fg,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        t.artist,
                                        fontSize = 16.sp,
                                        lineHeight = 23.sp,
                                        color = FnColor.Fg2,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }

                            Spacer(Modifier.height(18.dp))

                            ScrollingLyric(
                                lyrics = vm.lyrics,
                                positionMs = { vm.positionMs },
                                playing = { vm.playing },
                                visibleLines = 7,
                                viewportLines = 7f,
                                lineHeight = 66.dp,
                                activeSize = 36.sp,
                                idleSize = 22.sp,
                                activeLineHeight = 44.sp,
                                idleLineHeight = 30.sp,
                                translationSize = 16.sp,
                                translationLineHeight = 21.sp,
                                showTranslation = true,
                                maxLines = 3,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }

                    Spacer(Modifier.width(64.dp))

                    // 右：类 CD 封面（缓慢转圈，暂停即停）
                    CdDisc(track, art, vm.playing)
                }
            }
        }
    }
}

/**
 * 光盘封面：圆形裁切封面 + 细密同心纹路，不打中心孔，播放时匀速旋转。
 *
 * 旋转用 Animatable 而不是 rememberInfiniteTransition：暂停时前者能就地停住，
 * 后者只能一直转或归零重来，会突然跳一下角度。
 */
@Composable
private fun CdDisc(track: Track, size: Dp, playing: Boolean) {
    val angle = remember { Animatable(0f) }

    LaunchedEffect(playing) {
        if (!playing) return@LaunchedEffect
        while (true) {
            val from = angle.value % 360f
            angle.snapTo(from)
            // 12 秒一圈，缓慢转圈不晃眼
            angle.animateTo(from + 360f, tween(durationMillis = 12_000, easing = LinearEasing))
        }
    }

    Box(Modifier.size(size), contentAlignment = Alignment.Center) {
        // 盘底：深色径向渐变，给圆盘一点厚度感
        Box(
            Modifier
                .matchParentSize()
                .clip(CircleShape)
                .background(
                    Brush.radialGradient(
                        colors = listOf(Color(0xFF3A3742), Color(0xFF141318), Color(0xFF07070A)),
                    )
                )
        )

        // 盘面：封面 + 纹路，一起转（不打中心孔，封面整片铺满）
        Box(
            Modifier
                .matchParentSize()
                .graphicsLayer { rotationZ = angle.value }
                .clip(CircleShape)
        ) {
            AlbumArt(track.palette, Modifier.matchParentSize(), CircleShape, coverUrl = OnlineAssets.coverUrl(track))

            Canvas(Modifier.matchParentSize()) {
                val r = this.size.minDimension / 2f
                // 数据区细纹（铺到更靠中心的位置，去掉中心孔之后盘心不空）
                for (i in 1..16) {
                    drawCircle(
                        color = Color.White.copy(alpha = 0.05f),
                        radius = r * (0.34f + i * 0.040f),
                        style = Stroke(width = r * 0.007f),
                    )
                }
            }
        }

        // 高光与描边不跟着转：光源固定在屏幕这边，转起来才有金属感
        Canvas(Modifier.matchParentSize()) {
            val r = this.size.minDimension / 2f
            drawArc(
                color = Color.White.copy(alpha = 0.10f),
                startAngle = 200f,
                sweepAngle = 46f,
                useCenter = false,
                topLeft = Offset(r * 0.10f, r * 0.10f),
                size = Size(this.size.width - r * 0.20f, this.size.height - r * 0.20f),
                style = Stroke(width = r * 0.10f, cap = StrokeCap.Round),
            )
            drawArc(
                color = Color.White.copy(alpha = 0.06f),
                startAngle = 20f,
                sweepAngle = 26f,
                useCenter = false,
                topLeft = Offset(r * 0.22f, r * 0.22f),
                size = Size(this.size.width - r * 0.44f, this.size.height - r * 0.44f),
                style = Stroke(width = r * 0.06f, cap = StrokeCap.Round),
            )
        }

        Box(
            Modifier
                .matchParentSize()
                .border(1.dp, Color.White.copy(alpha = 0.12f), CircleShape)
        )
    }
}
