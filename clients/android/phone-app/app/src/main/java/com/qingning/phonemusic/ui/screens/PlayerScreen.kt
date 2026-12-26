package com.qingning.phonemusic.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.qingning.phonemusic.data.LibraryRepository
import com.qingning.phonemusic.playback.PlayMode
import com.qingning.phonemusic.ui.PhoneViewModel
import com.qingning.phonemusic.ui.components.AmbientBackground
import com.qingning.phonemusic.ui.components.CastChip
import com.qingning.phonemusic.ui.components.ChipTone
import com.qingning.phonemusic.ui.components.DiscArt
import com.qingning.phonemusic.ui.components.FavoriteIcon
import com.qingning.phonemusic.ui.components.FnChip
import com.qingning.phonemusic.ui.components.GlassGhost
import com.qingning.phonemusic.ui.components.GlassIcon
import com.qingning.phonemusic.ui.components.GlassPill
import com.qingning.phonemusic.ui.components.PhoneSheet
import com.qingning.phonemusic.ui.components.PlayModeIcon
import com.qingning.phonemusic.ui.components.ScrollingLyric
import com.qingning.phonemusic.ui.components.SheetHandle
import com.qingning.phonemusic.ui.components.formatBytes
import com.qingning.phonemusic.ui.components.formatTime
import com.qingning.phonemusic.ui.components.modeSwap
import com.qingning.phonemusic.ui.components.playSwap
import com.qingning.phonemusic.ui.components.pressScale
import com.qingning.phonemusic.ui.components.trackSwap
import com.qingning.phonemusic.ui.theme.FnColor
import com.qingning.phonemusic.ui.theme.FnShape
import kotlin.math.roundToInt

/**
 * 手机端全屏播放页（竖屏）：黑胶封面（银白唱臂随进度摆动）→ 歌名/歌手（上移）→ 4.5 行歌词预览
 * → 选项胶囊（格式 / 定时关闭 / 收藏 / 流转）→ 进度条 → 播放控制；两个底部弹层：定时关闭、歌曲信息。
 * 点封面或歌词进入沉浸歌词页；点流转胶囊打开小爱流转底部弹层。
 */
@Composable
fun PlayerScreen(vm: PhoneViewModel, seed: Color = Color(0xFF3A2430)) {
    val track = vm.current
    var showInfo by remember { mutableStateOf(false) }
    var showSleep by remember { mutableStateOf(false) }

    AmbientBackground(seed, Modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxSize()
                // 覆盖层拦截子控件未消费的触摸，避免穿透到后面的主界面
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            val e = awaitPointerEvent(PointerEventPass.Main)
                            e.changes.forEach { it.consume() }
                        }
                    }
                },
        ) {
            Column(
                Modifier
                    .fillMaxSize()
                    .padding(horizontal = 20.dp)
            ) {
                // 顶栏：收起 / 输出与服务器 / 收藏 / 歌曲信息
                Row(
                    Modifier.fillMaxWidth().height(50.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    GlassIcon(onClick = vm::closeOverlay, size = 40.dp) {
                        Icon(
                            Icons.Rounded.KeyboardArrowDown,
                            "收起",
                            tint = FnColor.Fg,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                    Column(
                        Modifier.weight(1f).padding(horizontal = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            if (vm.castOn) {
                                "小爱音箱" + (if (vm.castDeviceName.isNotBlank()) " · ${vm.castDeviceName}" else "")
                            } else "正在播放",
                            fontSize = 10.5.sp,
                            lineHeight = 14.sp,
                            color = if (vm.castOn) FnColor.Mint else FnColor.Fg3,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            LibraryRepository.serverLabel,
                            fontSize = 12.sp,
                            lineHeight = 16.sp,
                            fontWeight = FontWeight.W600,
                            color = FnColor.Fg2,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    // 右上角只留歌曲信息（收藏与定时关闭在下方胶囊行）
                    GlassIcon(onClick = { showInfo = true }, size = 40.dp) {
                        Icon(
                            Icons.Rounded.MoreHoriz,
                            "歌曲信息",
                            tint = FnColor.Fg,
                            modifier = Modifier.size(21.dp),
                        )
                    }
                }

                // 黑胶封面（与 Web 端同款：黑色唱片 + 同心纹 + 银白唱臂，点进沉浸歌词）
                BoxWithConstraints(
                    Modifier.fillMaxWidth().weight(1f),
                    contentAlignment = Alignment.Center,
                ) {
                    val disc = minOf(maxWidth * 0.88f, maxHeight * 0.94f)
                    DiscArt(
                        track = track,
                        size = disc,
                        playing = vm.playing,
                        progress = { vm.progress },
                        modifier = Modifier.clickable(interactionSource = null, indication = null) { vm.openLyrics() },
                    )
                }

                Spacer(Modifier.height(8.dp))

                // 歌名 / 歌手
                AnimatedContent(
                    targetState = track,
                    transitionSpec = trackSwap(),
                    label = "phonePlayerTitle",
                    modifier = Modifier.fillMaxWidth(),
                ) { t ->
                    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            t.title,
                            fontSize = 20.sp,
                            lineHeight = 27.sp,
                            fontWeight = FontWeight.W700,
                            color = FnColor.Fg,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            t.artist,
                            fontSize = 13.sp,
                            lineHeight = 18.sp,
                            color = FnColor.Fg2,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                Spacer(Modifier.height(4.dp))

                // 歌词预览（4.5 行窗口：居中当前行、上下各露出半行，点开沉浸歌词页）
                Box(
                    Modifier
                        .fillMaxWidth()
                        .clickable(interactionSource = null, indication = null, onClick = vm::openLyrics),
                ) {
                    ScrollingLyric(
                        lyrics = vm.lyrics,
                        positionMs = { vm.positionMs },
                        playing = { vm.playing },
                        visibleLines = 5,
                        viewportLines = 4.5f,
                        lineHeight = 28.dp,
                        activeSize = 16.sp,
                        idleSize = 12.5.sp,
                        activeLineHeight = 21.sp,
                        idleLineHeight = 17.sp,
                        translationSize = 10.5.sp,
                        translationLineHeight = 14.sp,
                        showTranslation = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                Spacer(Modifier.height(4.dp))

                // 选项胶囊行：格式 / 定时关闭 / 收藏 / 流转到小爱（只图标）——整行居中
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    GlassPill(Modifier.height(30.dp), strong = false) {
                        Text(
                            track.format.ifBlank { "标准" },
                            fontSize = 11.sp,
                            color = FnColor.Fg2,
                            modifier = Modifier.padding(horizontal = 11.dp),
                        )
                    }
                    // 定时关闭：仅播放页、收藏图标左边；开启中图标为品牌红
                    GlassPill(Modifier.height(30.dp), strong = false) {
                        Box(
                            Modifier
                                .clickable(interactionSource = null, indication = null) {
                                    showInfo = false
                                    showSleep = !showSleep
                                }
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                Icons.Rounded.Timer,
                                if (vm.sleepTimerOn) "定时关闭（已开启）" else "定时关闭",
                                tint = if (vm.sleepTimerOn) FnColor.Brand else FnColor.Fg2,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                    // 收藏：心形胶囊，已收藏为品牌红
                    GlassPill(Modifier.height(30.dp), strong = false) {
                        val fav = vm.isFavorite(track.id)
                        Box(
                            Modifier
                                .clickable(interactionSource = null, indication = null) { vm.toggleFavorite(track) }
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            FavoriteIcon(fav, if (fav) FnColor.Brand else FnColor.Fg2, 16.dp)
                        }
                    }
                    CastChip(vm, height = 30.dp, pad = 11.dp)
                }

                Spacer(Modifier.height(6.dp))

                PhoneSeekBar(vm)

                Spacer(Modifier.height(2.dp))

                PhoneTransportRow(vm)

                Spacer(Modifier.height(8.dp))
            }

            // 定时关闭面板
            PhoneSheet(visible = showSleep, onDismiss = { showSleep = false }) {
                SheetHandle()
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Timer, null, tint = FnColor.Fg2, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("定时关闭", fontSize = 16.sp, fontWeight = FontWeight.W700, color = FnColor.Fg)
                    Spacer(Modifier.weight(1f))
                    Text(
                        when {
                            vm.sleepAfterTrack -> "播完当前歌曲后暂停"
                            vm.sleepUntilMs > 0L -> "已开启 · 剩余 ${vm.sleepRemainMin} 分钟"
                            else -> "未开启"
                        },
                        fontSize = 11.sp,
                        color = if (vm.sleepTimerOn) FnColor.Mint else FnColor.Fg3,
                    )
                }
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FnChip(
                        "播完当前歌曲",
                        height = 36.dp,
                        fontSize = 13.sp,
                        tone = if (vm.sleepAfterTrack) ChipTone.Brand else ChipTone.Neutral,
                        onClick = { vm.setSleepAfterCurrent() },
                    )
                    listOf(15, 30).forEach { m ->
                        FnChip(
                            "$m 分钟",
                            height = 36.dp,
                            fontSize = 13.sp,
                            tone = if (vm.sleepUntilMs > 0L && vm.sleepPresetMin == m) ChipTone.Brand else ChipTone.Neutral,
                            onClick = { vm.setSleepTimer(m) },
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FnChip(
                        "60 分钟",
                        height = 36.dp,
                        fontSize = 13.sp,
                        tone = if (vm.sleepUntilMs > 0L && vm.sleepPresetMin == 60) ChipTone.Brand else ChipTone.Neutral,
                        onClick = { vm.setSleepTimer(60) },
                    )
                    FnChip(
                        "关闭定时",
                        height = 36.dp,
                        fontSize = 13.sp,
                        tone = ChipTone.Neutral,
                        onClick = { vm.cancelSleepTimer() },
                    )
                }
                Spacer(Modifier.height(4.dp))
            }

            // 歌曲信息面板
            PhoneSheet(visible = showInfo, onDismiss = { showInfo = false }) {
                SheetHandle()
                Text("歌曲信息", fontSize = 16.sp, fontWeight = FontWeight.W700, color = FnColor.Fg)
                Spacer(Modifier.height(8.dp))
                Text(
                    track.title,
                    fontSize = 15.sp,
                    lineHeight = 21.sp,
                    fontWeight = FontWeight.W600,
                    color = FnColor.Fg,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    track.artist + if (track.album.isNotBlank()) " · ${track.album}" else "",
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    color = FnColor.Fg2,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(8.dp))
                Box(Modifier.fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = 0.08f)))
                PhoneInfoRow("格式", track.format.ifBlank { track.codec.uppercase().ifBlank { "—" } })
                PhoneInfoRow("码率", if (track.bitrateBps > 0) "${(track.bitrateBps / 1000.0).roundToInt()} kbps" else "—")
                PhoneInfoRow("采样率", if (track.sampleRateHz > 0) formatSampleRate(track.sampleRateHz) else "—")
                PhoneInfoRow("位深", if (track.bitDepth > 0) "${track.bitDepth} bit" else "—")
                PhoneInfoRow("声道", channelText(track.channels))
                PhoneInfoRow("文件大小", if (track.sizeBytes > 0) formatBytes(track.sizeBytes) else "—")
                PhoneInfoRow("时长", if (track.durationMs > 0) formatTime(track.durationMs) else "—")
                Spacer(Modifier.height(4.dp))
            }
        }
    }
}

private fun formatSampleRate(hz: Int): String =
    if (hz % 1000 == 0) "${hz / 1000} kHz" else "%.1f kHz".format(hz / 1000f)

private fun channelText(ch: Int): String = when (ch) {
    0 -> "—"
    1 -> "1 声道 · 单声道"
    2 -> "2 声道 · 立体声"
    else -> "$ch 声道"
}

@Composable
private fun PhoneInfoRow(label: String, value: String) {
    Row(
        Modifier.fillMaxWidth().height(38.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, fontSize = 12.5.sp, color = FnColor.Fg3, modifier = Modifier.width(68.dp))
        Text(
            value,
            fontSize = 13.5.sp,
            fontWeight = FontWeight.W600,
            color = FnColor.Fg,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

/**
 * 进度条：点一下跳过去，按住可以拖；拖动时先只改本地 fraction（界面跟手），松手才 seek。
 * 触摸区 30dp 高：细线 4dp 在手机上要好点中。
 */
@Composable
private fun PhoneSeekBar(vm: PhoneViewModel) {
    var dragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableStateOf(0f) }

    val fraction = if (dragging) dragFraction else vm.progress
    val shownMs = if (dragging) (vm.durationMs * dragFraction).toLong() else vm.positionMs

    Column(Modifier.fillMaxWidth()) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(30.dp)
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        val w = size.width.toFloat().coerceAtLeast(1f)
                        dragging = true
                        dragFraction = (down.position.x / w).coerceIn(0f, 1f)
                        down.consume()
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) break
                            dragFraction = (change.position.x / w).coerceIn(0f, 1f)
                            change.consume()
                        }
                        dragging = false
                        vm.seekTo(dragFraction)
                    }
                },
            contentAlignment = Alignment.CenterStart,
        ) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(FnShape.Full)
                    .background(Color.White.copy(alpha = 0.22f))
            )
            Box(
                Modifier
                    .fillMaxWidth(fraction)
                    .height(4.dp)
                    .clip(FnShape.Full)
                    .background(Color.White.copy(alpha = 0.96f))
            )
            if (dragging) {
                Box(
                    Modifier.fillMaxWidth(fraction).height(30.dp),
                    contentAlignment = Alignment.CenterEnd,
                ) {
                    Box(
                        Modifier
                            .size(16.dp)
                            .clip(FnShape.Full)
                            .background(Color.White)
                    )
                }
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                formatTime(shownMs),
                fontSize = 12.sp,
                color = if (dragging) FnColor.Fg else FnColor.Fg2,
            )
            Spacer(Modifier.weight(1f))
            Text(formatTime(vm.durationMs), fontSize = 12.sp, color = FnColor.Fg3)
        }
    }
}

/** 播放控制：循环 / 上一首 / 播放 / 下一首 / 队列，中间播放键是白色半透明圆 */
@Composable
private fun PhoneTransportRow(vm: PhoneViewModel) {
    Row(
        Modifier.fillMaxWidth().height(74.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceEvenly,
    ) {
        GlassGhost(onClick = vm::cyclePlayMode, size = 42.dp) {
            AnimatedContent(
                targetState = vm.playMode,
                transitionSpec = modeSwap(),
                label = "phonePlayMode",
            ) { m ->
                PlayModeIcon(
                    m,
                    if (m == PlayMode.ListLoop) Color.White.copy(alpha = 0.82f) else FnColor.Mint,
                    21.dp,
                )
            }
        }
        GlassGhost(onClick = vm::previous, size = 50.dp) {
            Icon(Icons.Rounded.SkipPrevious, "上一首", tint = Color.White, modifier = Modifier.size(29.dp))
        }
        val mainInteraction = remember { MutableInteractionSource() }
        Box(
            Modifier
                .size(64.dp)
                .pressScale(mainInteraction, pressedScale = 0.90f)
                .clip(FnShape.Full)
                .background(Color.White.copy(alpha = 0.22f))
                .border(1.dp, Color.White.copy(alpha = 0.34f), FnShape.Full)
                .clickable(interactionSource = mainInteraction, indication = null, onClick = vm::toggle),
            contentAlignment = Alignment.Center,
        ) {
            AnimatedContent(
                targetState = vm.playing,
                transitionSpec = playSwap(),
                label = "phonePlayPause",
            ) { p ->
                Icon(
                    if (p) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    if (p) "暂停" else "播放",
                    tint = Color.White,
                    modifier = Modifier.size(32.dp),
                )
            }
        }
        GlassGhost(onClick = vm::next, size = 50.dp) {
            Icon(Icons.Rounded.SkipNext, "下一首", tint = Color.White, modifier = Modifier.size(29.dp))
        }
        GlassGhost(onClick = vm::openQueue, size = 42.dp) {
            Icon(
                Icons.AutoMirrored.Rounded.QueueMusic,
                "队列",
                tint = Color.White.copy(alpha = 0.82f),
                modifier = Modifier.size(21.dp),
            )
        }
    }
}
