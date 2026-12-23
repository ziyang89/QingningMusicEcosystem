package com.qingning.hdmusic.ui.components

import com.qingning.hdmusic.data.OnlineAssets
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.QueueMusic
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.qingning.hdmusic.data.model.Track
import com.qingning.hdmusic.playback.PlayMode
import com.qingning.hdmusic.ui.HdViewModel
import com.qingning.hdmusic.ui.theme.Dim
import com.qingning.hdmusic.ui.theme.FnColor
import com.qingning.hdmusic.ui.theme.FnShape

/** 封面之外，这一栏的固定高度：歌名行/标签行/分隔线/小标题/三条待播/播放胶囊 + 间距 */
private val RailFixed: Dp = 344.dp

/**
 * 左侧常驻「正在播放」栏 —— 对齐QQ 音乐的左栏。
 *
 * 主控键放在屏幕最左，横屏握持时单手自然可达。
 * 所以播放控制不做底部通栏，而是收进这一栏下沿，做成一条柔光玻璃胶囊。
 */
@Composable
fun NowPlayingRail(
    vm: HdViewModel,
    modifier: Modifier = Modifier,
    width: Dp = Dim.Rail,
) {
    val track = vm.current

    BoxWithConstraints(
        modifier
            .width(width)
            .fillMaxHeight()
            // 左右必须对称：之前左 36 右 12，整列视觉重心偏左，和底下的胶囊永远对不上。
            // 底部留 30dp 安全边距：不规则平板屏的下沿/圆角容易把贴底的歌词与播放胶囊截掉一截
            .padding(start = 28.dp, end = 28.dp, top = 4.dp, bottom = 30.dp)
    ) {
        // 封面吃满剩余高度，宽度直接跟栏宽齐平 —— 和胶囊同宽，上下两条边界才对得上
        val art = minOf(maxWidth, maxHeight - RailFixed).coerceAtLeast(140.dp)

        Column(
            Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            AlbumArt(
                palette = track.palette,
                modifier = Modifier.size(art).clickable(onClick = vm::openPlayer),
                shape = FnShape.Lg,
                coverUrl = OnlineAssets.coverUrl(track),
            )

            Spacer(Modifier.height(18.dp))

            // 歌名 + 右侧收藏：QQ 音乐左栏就是这个结构，歌手不单独占一行
            Row(verticalAlignment = Alignment.CenterVertically) {
                // 切歌时歌名淡出、新歌名从下浮入（与播放页保持一致）
                AnimatedContent(
                    targetState = track,
                    transitionSpec = trackSwap(),
                    contentAlignment = Alignment.CenterStart,
                    label = "railTitle",
                    modifier = Modifier.weight(1f),
                ) { t ->
                    Text(
                        t.title,
                        fontSize = 24.sp,
                        lineHeight = 32.sp,
                        fontWeight = FontWeight.W700,
                        color = FnColor.Fg,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(onClick = vm::openPlayer),
                    )
                }
                val fav = vm.isFavorite(track.id)
                GlassGhost(onClick = { vm.toggleFavorite(track) }, size = 44.dp) {
                    FavoriteIcon(fav, if (fav) FnColor.Brand else FnColor.Fg2, 20.dp)
                }
            }

            Spacer(Modifier.height(6.dp))

            // 标签行：歌手 / 格式。左对齐 —— 跟歌名同一起点，别居中，
            // 否则和上面那行差半个胶囊的宽度，看起来就是没对齐
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // 歌手名可能很长：可收缩 + 省略号，给后面的格式 / 流转胶囊让位
                GlassPill(Modifier.height(30.dp).weight(1f, fill = false), strong = false) {
                    Text(
                        track.artist,
                        fontSize = 12.sp,
                        color = FnColor.Fg2,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 11.dp),
                    )
                }
                Spacer(Modifier.width(6.dp))
                GlassPill(Modifier.height(30.dp), strong = false) {
                    Text(
                        track.format.ifBlank { "无损" },
                        fontSize = 12.sp,
                        color = FnColor.Fg2,
                        modifier = Modifier.padding(horizontal = 11.dp),
                    )
                }
                Spacer(Modifier.width(6.dp))
                CastChip(vm, height = 30.dp, fontSize = 12.sp, pad = 11.dp)
            }

            Spacer(Modifier.height(12.dp))

            Box(Modifier.fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = 0.08f)))

            Spacer(Modifier.height(10.dp))

            // 歌词区：4 行窗口，当前行停在第二格。QQ 音乐左栏就是歌词，不是待播列表
            Column(
                Modifier.weight(1f),
                verticalArrangement = Arrangement.Center,
            ) {
                ScrollingLyric(
                    lyrics = vm.lyrics,
                    positionMs = { vm.positionMs },
                    visibleLines = 3,
                    lineHeight = 44.dp,
                    activeSize = 20.sp,
                    idleSize = 14.sp,
                    activeLineHeight = 28.sp,
                    idleLineHeight = 21.sp,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            Spacer(Modifier.height(8.dp))

            TransportPill(
                playing = vm.playing,
                playMode = vm.playMode,
                onCycleMode = vm::cyclePlayMode,
                onPrev = vm::previous,
                onToggle = vm::toggle,
                onNext = vm::next,
                onQueue = vm::openQueue,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/**
 * 播放胶囊：一条圆角长胶囊，填充极淡、左上边缘亮 —— QQ 音乐同款。
 * 图标纯白细线，主控键不加底色，靠尺寸与位置区分。
 */
@Composable
fun TransportPill(
    playing: Boolean,
    playMode: PlayMode = PlayMode.ListLoop,
    onCycleMode: () -> Unit = {},
    onPrev: () -> Unit,
    onToggle: () -> Unit,
    onNext: () -> Unit,
    onQueue: () -> Unit,
    modifier: Modifier = Modifier,
) {
    GlassPill(modifier.height(94.dp)) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            GlassGhost(onClick = onCycleMode, size = 54.dp) {
                AnimatedContent(
                    targetState = playMode,
                    transitionSpec = modeSwap(),
                    label = "railPlayMode",
                ) { m ->
                    PlayModeIcon(
                        m,
                        if (m == PlayMode.ListLoop) FnColor.Fg.copy(alpha = 0.9f) else FnColor.Mint,
                        25.dp,
                    )
                }
            }
            GlassGhost(onClick = onPrev, size = 60.dp) {
                Icon(Icons.Rounded.SkipPrevious, "上一首", tint = FnColor.Fg, modifier = Modifier.size(31.dp))
            }
            GlassGhost(onClick = onToggle, size = 76.dp) {
                AnimatedContent(
                    targetState = playing,
                    transitionSpec = playSwap(),
                    label = "railPlayPause",
                ) { p ->
                    Icon(
                        if (p) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        if (p) "暂停" else "播放",
                        tint = Color.White,
                        modifier = Modifier.size(43.dp),
                    )
                }
            }
            GlassGhost(onClick = onNext, size = 60.dp) {
                Icon(Icons.Rounded.SkipNext, "下一首", tint = FnColor.Fg, modifier = Modifier.size(31.dp))
            }
            GlassGhost(onClick = onQueue, size = 54.dp) {
                Icon(Icons.Rounded.QueueMusic, "播放队列", tint = FnColor.Fg.copy(alpha = 0.9f), modifier = Modifier.size(25.dp))
            }
        }
    }
}
