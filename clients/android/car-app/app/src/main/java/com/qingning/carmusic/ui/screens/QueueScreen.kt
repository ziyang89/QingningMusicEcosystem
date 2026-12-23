package com.qingning.carmusic.ui.screens

import com.qingning.carmusic.data.OnlineAssets
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.qingning.carmusic.ui.CarViewModel
import com.qingning.carmusic.ui.components.AlbumArt
import com.qingning.carmusic.ui.components.Glass
import com.qingning.carmusic.ui.components.GlassIcon
import com.qingning.carmusic.ui.components.formatTime
import com.qingning.carmusic.ui.theme.Dim
import com.qingning.carmusic.ui.theme.FnColor
import com.qingning.carmusic.ui.theme.FnMotion
import com.qingning.carmusic.ui.theme.FnShape

/**
 * 播放队列：从**左侧**滑出的抽屉，不打断播放。
 * 左舵车驾驶员在左，队列是高频操作，放右侧等于让人跨过整个屏幕。
 *
 * 过渡：外层 [AnimatedVisibility] 让遮罩淡入淡出；抽屉本体用 [animateEnterExit] 从左侧滑入
 * （带一点弹性的 spring）/ emphasized 加速滑出，不再整屏从上往下滑。
 * 由 AppRoot 常驻调用、用 [visible] 控制显隐（收合动画播完后内容自动不组合）。
 */
@Composable
fun QueueScreen(vm: CarViewModel, visible: Boolean = true) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(240)),
        exit = fadeOut(tween(200)),
        modifier = Modifier.fillMaxSize(),
    ) {
        Box(Modifier.fillMaxSize()) {
            // 左侧点击关闭
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.45f))
                    .clickable(onClick = vm::closeOverlay)
            )

            Column(
                Modifier
                    .align(Alignment.CenterStart)
                    .animateEnterExit(
                        enter = slideInHorizontally(spring(dampingRatio = 0.82f, stiffness = 360f)) { -it },
                        exit = slideOutHorizontally(tween(240, easing = FnMotion.EaseEmphasizedIn)) { -it },
                    )
                    .width(Dim.Drawer)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(topEnd = 32.dp, bottomEnd = 32.dp))
                    // 抽屉是浮在内容上的，玻璃下面得有一层暗底兜住，否则底下封面透上来字就看不清
                    .background(Color(0xFF0C0A0E).copy(alpha = 0.972f))
                    .background(Glass.Fill)
                    .background(Glass.TopSheen)
                    .padding(horizontal = 24.dp, vertical = 20.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column {
                        Text("播放队列", fontSize = 26.sp, lineHeight = 34.sp, fontWeight = FontWeight.W700, color = FnColor.Fg)
                        Text(
                            "共 ${vm.queue.size} 首 · ${vm.playMode.label}",
                            style = MaterialTheme.typography.bodySmall,
                            color = FnColor.Fg3,
                        )
                    }
                    Spacer(Modifier.weight(1f))
                    GlassIcon(onClick = vm::closeOverlay, size = 52.dp) {
                        Icon(Icons.Rounded.Close, "关闭", tint = FnColor.Fg, modifier = Modifier.size(24.dp))
                    }
                }

                Spacer(Modifier.height(14.dp))

                LazyColumn(Modifier.weight(1f)) {
                    itemsIndexed(vm.queue, key = { _, t -> t.id }) { i, track ->
                        val isCurrent = track.id == vm.current.id
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .height(72.dp)
                                .clip(FnShape.Md)
                                .background(if (isCurrent) Color.White.copy(alpha = 0.10f) else Color.Transparent)
                                .clickable { vm.playTrack(track) }
                                .padding(horizontal = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                if (isCurrent) "▶" else "${i + 1}",
                                fontSize = 14.sp,
                                color = if (isCurrent) Color.White else FnColor.Fg3,
                                modifier = Modifier.width(24.dp),
                            )
                            AlbumArt(track.palette, Modifier.size(48.dp), RoundedCornerShape(14.dp), coverUrl = OnlineAssets.coverUrl(track))
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    track.title,
                                    fontSize = 17.sp,
                                    fontWeight = if (isCurrent) FontWeight.W700 else FontWeight.W500,
                                    color = if (isCurrent) Color.White else FnColor.Fg,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    track.artist,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = FnColor.Fg3,
                                    maxLines = 1,
                                )
                            }
                            Text(formatTime(track.durationMs), fontSize = 13.sp, color = FnColor.Fg3)
                        }
                    }
                }
            }
        }
    }
}
