package com.qingning.phonemusic.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.qingning.phonemusic.ui.PhoneViewModel
import com.qingning.phonemusic.ui.components.AmbientBackground
import com.qingning.phonemusic.ui.components.GlassIcon
import com.qingning.phonemusic.ui.components.ScrollingLyric
import com.qingning.phonemusic.ui.components.playSwap
import com.qingning.phonemusic.ui.theme.FnColor

/**
 * 手机端沉浸歌词页：全屏大字号滚动歌词（原文 + 译文）。
 *  - 顶部：返回键（收起）、歌名/歌手、右上角播放/暂停键；
 *  - 点屏幕任意空白处 / 返回键→回播放页；
 *  - 停留在歌词页期间屏幕保持常亮（离开即恢复系统息屏）。
 */
@Composable
fun LyricsScreen(vm: PhoneViewModel, seed: Color = Color(0xFF3A2430)) {
    val track = vm.current
    // 歌词页常亮：进入加 keepScreenOn，退出（切回播放页 / 收起）时还原
    val view = LocalView.current
    DisposableEffect(Unit) {
        val prev = view.keepScreenOn
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = prev }
    }

    AmbientBackground(seed, Modifier.fillMaxSize()) {
        // 点屏幕退出歌词页（顶部按钮自带点击消费，不会重复触发）
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.22f))
                .clickable(interactionSource = null, indication = null) { vm.closeOverlay() },
        ) {
            Column(
                Modifier.fillMaxSize().padding(horizontal = 20.dp),
            ) {
                Row(
                    Modifier.fillMaxWidth().height(50.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    GlassIcon(onClick = vm::closeOverlay, size = 40.dp) {
                        Icon(
                            Icons.Rounded.KeyboardArrowDown,
                            "返回播放页",
                            tint = FnColor.Fg,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                    Column(
                        Modifier.weight(1f).padding(horizontal = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            track.title,
                            fontSize = 14.5.sp,
                            lineHeight = 19.sp,
                            fontWeight = FontWeight.W700,
                            color = FnColor.Fg,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center,
                        )
                        Text(
                            track.artist,
                            fontSize = 11.5.sp,
                            lineHeight = 15.sp,
                            color = FnColor.Fg2,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center,
                        )
                    }
                    // 右上角播放 / 暂停
                    GlassIcon(onClick = vm::toggle, size = 40.dp) {
                        AnimatedContent(
                            targetState = vm.playing,
                            transitionSpec = playSwap(),
                            label = "lyricsPlayPause",
                        ) { p ->
                            Icon(
                                if (p) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                if (p) "暂停" else "播放",
                                tint = FnColor.Fg,
                                modifier = Modifier.size(22.dp),
                            )
                        }
                    }
                }

                // 歌词行数按机型可用高度自适应：每行 54dp，取奇数让当前行居中，最少 5 行
                // （1080×2400 / 440dpi 满屏约 13 行，小屏 / 大屏自动增减）
                BoxWithConstraints(
                    Modifier.fillMaxWidth().weight(1f),
                    contentAlignment = Alignment.Center,
                ) {
                    val fit = (maxHeight / 54.dp).toInt().coerceAtLeast(5)
                    val lines = (if (fit % 2 == 0) fit - 1 else fit).coerceAtLeast(5)
                    ScrollingLyric(
                        lyrics = vm.lyrics,
                        positionMs = { vm.positionMs },
                        playing = { vm.playing },
                        visibleLines = lines,
                        viewportLines = lines.toFloat(),
                        lineHeight = 54.dp,
                        activeSize = 22.sp,
                        idleSize = 14.5.sp,
                        activeLineHeight = 30.sp,
                        idleLineHeight = 22.sp,
                        translationSize = 13.sp,
                        translationLineHeight = 18.sp,
                        showTranslation = true,
                        maxLines = 4,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                Spacer(Modifier.height(18.dp))
            }
        }
    }
}
