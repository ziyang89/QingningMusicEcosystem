package com.qingning.tvmusic.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.qingning.tvmusic.data.OnlineAssets
import com.qingning.tvmusic.ui.TvIconButton
import com.qingning.tvmusic.ui.TvViewModel
import com.qingning.tvmusic.ui.components.AlbumArt
import com.qingning.tvmusic.ui.components.AmbientBackground
import com.qingning.tvmusic.ui.components.ScrollingLyric
import com.qingning.tvmusic.ui.components.playSwap
import com.qingning.tvmusic.ui.theme.FnColor
import com.qingning.tvmusic.ui.theme.FnShape
import com.qingning.tvmusic.ui.tvInteractive
import kotlinx.coroutines.delay

/** 电视全屏歌词页：左封面信息 + 右大字号滚动歌词，适合投屏 / 大屏远看 */
@Composable
fun LyricsScreen(vm: TvViewModel, seed: Color = Color(0xFF3A2430)) {
    val track = vm.current
    val playFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        delay(220)
        runCatching { playFocus.requestFocus() }
    }

    AmbientBackground(seed, Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.42f))) {
            Row(
                Modifier.fillMaxSize().padding(horizontal = 64.dp, vertical = 36.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // 左：封面 + 歌曲信息 + 控制
                Column(
                    Modifier.width(336.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    AlbumArt(
                        track.palette,
                        Modifier.size(252.dp),
                        RoundedCornerShape(26.dp),
                        coverUrl = OnlineAssets.coverUrl(track),
                    )
                    Spacer(Modifier.height(20.dp))
                    Text(
                        track.title,
                        fontSize = 29.sp,
                        lineHeight = 36.sp,
                        fontWeight = FontWeight.W800,
                        color = FnColor.Fg,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "${track.artist}${if (track.album.isNotBlank()) " · ${track.album}" else ""}",
                        fontSize = 15.sp,
                        color = FnColor.Fg2,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(22.dp))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TvIconButton(onClick = { if (vm.queue.isNotEmpty()) vm.previous() }, size = 56.dp) {
                            Icon(Icons.Rounded.SkipPrevious, "上一首", tint = FnColor.Fg, modifier = Modifier.size(28.dp))
                        }
                        val playInteraction = remember { MutableInteractionSource() }
                        Box(
                            Modifier
                                .size(74.dp)
                                .focusRequester(playFocus)
                                .tvInteractive(playInteraction, FnShape.Full, focusScale = 1.10f) { vm.toggle() }
                                .background(FnColor.Brand, FnShape.Full)
                                .border(3.dp, FnColor.BrandSoft.copy(alpha = 0.4f), FnShape.Full),
                            contentAlignment = Alignment.Center,
                        ) {
                            AnimatedContent(targetState = vm.playing, transitionSpec = playSwap(), label = "lyricPlay") { p ->
                                Icon(
                                    if (p) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                    if (p) "暂停" else "播放",
                                    tint = FnColor.OnBrand,
                                    modifier = Modifier.size(42.dp),
                                )
                            }
                        }
                        TvIconButton(onClick = { if (vm.queue.isNotEmpty()) vm.next() }, size = 56.dp) {
                            Icon(Icons.Rounded.SkipNext, "下一首", tint = FnColor.Fg, modifier = Modifier.size(28.dp))
                        }
                    }
                }

                Spacer(Modifier.width(44.dp))

                // 右：大字号滚动歌词
                Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
                    ScrollingLyric(
                        lyrics = vm.lyrics,
                        positionMs = { vm.positionMs },
                        playing = { vm.playing },
                        modifier = Modifier.fillMaxWidth(),
                        visibleLines = 7,
                        viewportLines = 6.4f,
                        lineHeight = 68.dp,
                        activeSize = 40.sp,
                        idleSize = 26.sp,
                        activeLineHeight = 50.sp,
                        idleLineHeight = 36.sp,
                        translationSize = 17.sp,
                        translationLineHeight = 23.sp,
                        showTranslation = true,
                        maxLines = 3,
                    )
                }
            }
        }
    }
}
