package com.qingning.hdmusic.ui.screens

import com.qingning.hdmusic.data.OnlineAssets
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.QueueMusic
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
import com.qingning.hdmusic.playback.PlayMode
import com.qingning.hdmusic.ui.HdViewModel
import com.qingning.hdmusic.ui.components.AlbumArt
import com.qingning.hdmusic.ui.components.AmbientBackground
import com.qingning.hdmusic.ui.components.ChipTone
import com.qingning.hdmusic.ui.components.ClockReserve
import com.qingning.hdmusic.ui.components.FavoriteIcon
import com.qingning.hdmusic.ui.components.FnChip
import com.qingning.hdmusic.ui.components.Glass
import com.qingning.hdmusic.ui.components.GlassGhost
import com.qingning.hdmusic.ui.components.GlassIcon
import com.qingning.hdmusic.ui.components.CastChip
import com.qingning.hdmusic.ui.components.GlassPill
import com.qingning.hdmusic.ui.components.PlayModeIcon
import com.qingning.hdmusic.ui.components.ScrollingLyric
import com.qingning.hdmusic.ui.components.formatBytes
import com.qingning.hdmusic.ui.components.formatTime
import com.qingning.hdmusic.ui.components.modeSwap
import com.qingning.hdmusic.ui.components.playSwap
import com.qingning.hdmusic.ui.components.pressScale
import com.qingning.hdmusic.ui.components.trackSwap
import com.qingning.hdmusic.ui.theme.FnColor
import com.qingning.hdmusic.ui.theme.FnMotion
import com.qingning.hdmusic.ui.theme.FnShape
import kotlin.math.roundToInt

/**
 * 播放页：从左侧常驻栏点封面进入，全屏覆盖，但不重建播放器。
 *
 * 版式照QQ 音乐播放页：左半屏是一条**中轴线**，歌名/歌手、歌词、选项胶囊、
 * 进度条、传输键全部水平居中；右半屏只放大封面做展示。
 * 不要左对齐 —— QQ 这一页的视觉重心就是那条竖着的轴线，一左对齐就散了。
 *
 * 两个浮层：
 *  - 右上「…」→ 右侧 1/3 歌曲信息面板（封面 / 歌名 / 歌手 / 格式 / 码率 / 采样率 / 位深 / 声道 / 文件大小 / 时长）
 *  - 顶栏「定时」图标（收藏左边）→ 底部定时关闭面板（播完当前歌曲 / 15 / 30 / 60 分钟）
 */
@Composable
fun PlayerScreen(vm: HdViewModel, seed: Color = Color(0xFF3A2430)) {
    val track = vm.current
    var showInfo by remember { mutableStateOf(false) }
    var showSleep by remember { mutableStateOf(false) }

    // 覆盖层必须自带不透明底：只压一层半透明黑会让下面的音乐库透上来，顶栏和标题打架
    AmbientBackground(seed, Modifier.fillMaxSize()) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            // 非全屏时系统状态栏 + 导航栏常驻，可用高度有限。
            // 低于阈值切紧凑版式，保证传输键行永远不被父约束压扁。
            val compact = maxHeight < 620.dp
            val topPad = if (compact) 6.dp else 16.dp
            val bottomPad = if (compact) 6.dp else 12.dp
            val barHeight = if (compact) 52.dp else 64.dp
            val barIcon = if (compact) 44.dp else 56.dp
            val barGlyph = if (compact) 22.dp else 28.dp
            val queueHeight = if (compact) 40.dp else 48.dp
            val titleSize = if (compact) 26.sp else 34.sp
            val titleLine = if (compact) 32.sp else 44.sp
            val artistSize = if (compact) 14.sp else 16.sp
            val artistLine = if (compact) 19.sp else 23.sp
            val pillHeight = if (compact) 28.dp else 34.dp
            val pillPad = if (compact) 10.dp else 13.dp
            val pillFont = if (compact) 10.sp else 11.sp
            // 歌词：固定露 3 行半，行距收紧
            val lyricLineHeight = if (compact) 40.dp else 50.dp
            val lyricActiveSize = if (compact) 20.sp else 24.sp
            val lyricIdleSize = if (compact) 15.sp else 17.sp
            val lyricActiveLine = if (compact) 26.sp else 31.sp
            val lyricIdleLine = if (compact) 20.sp else 23.sp
            val lyricTransSize = if (compact) 10.sp else 12.sp
            val lyricTransLine = if (compact) 13.sp else 16.sp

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
                        .padding(
                            start = if (compact) 44.dp else 56.dp,
                            end = if (compact) 44.dp else 56.dp,
                            top = topPad,
                            bottom = bottomPad,
                        )
                ) {

                    // 顶栏：左侧返回，中间一枚状态胶囊，右侧收藏/更多（信息面板）
                    Row(Modifier.fillMaxWidth().height(barHeight), verticalAlignment = Alignment.CenterVertically) {
                        GlassIcon(onClick = vm::closeOverlay, size = barIcon) {
                            Icon(
                                Icons.Rounded.KeyboardArrowDown,
                                "收起",
                                tint = FnColor.Fg,
                                modifier = Modifier.size(barGlyph),
                            )
                        }

                        Spacer(Modifier.weight(1f))

                        GlassPill(Modifier.height(queueHeight), strong = false) {
                            Row(
                                Modifier.clickable(onClick = vm::openQueue).padding(horizontal = 20.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(Icons.Rounded.QueueMusic, null, tint = FnColor.Fg2, modifier = Modifier.size(20.dp))
                                Spacer(Modifier.width(9.dp))
                                Text(
                                    "队列 ${vm.index + 1} / ${vm.queue.size}",
                                    fontSize = 14.sp,
                                    color = FnColor.Fg2,
                                )
                            }
                        }

                        Spacer(Modifier.weight(1f))

                        // 定时关闭：紧挨收藏图标左侧；开启中图标为品牌红
                        GlassIcon(onClick = { showInfo = false; showSleep = !showSleep }, size = barIcon) {
                            Icon(
                                Icons.Rounded.Timer,
                                if (vm.sleepTimerOn) "定时关闭（已开启）" else "定时关闭",
                                tint = if (vm.sleepTimerOn) FnColor.Brand else FnColor.Fg,
                                modifier = Modifier.size(if (compact) 21.dp else 25.dp),
                            )
                        }
                        Spacer(Modifier.width(10.dp))
                        val fav = vm.isFavorite(track.id)
                        GlassIcon(onClick = { vm.toggleFavorite(track) }, size = barIcon) {
                            FavoriteIcon(fav, if (fav) FnColor.Brand else FnColor.Fg, if (compact) 21.dp else 25.dp)
                        }
                        Spacer(Modifier.width(10.dp))
                        GlassIcon(onClick = { showInfo = true }, size = barIcon) {
                            Icon(Icons.Rounded.MoreHoriz, "歌曲信息", tint = FnColor.Fg, modifier = Modifier.size(if (compact) 21.dp else 25.dp))
                        }

                        // 右上角固定留给时间胶囊（AppRoot 画在最上层），别让「…」压到它下面
                        Spacer(Modifier.width(ClockReserve))
                    }

                    Spacer(Modifier.height(if (compact) 4.dp else 6.dp))

                    BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
                        // 封面 1:1，较之前整体收小一圈；左半屏整块留给中轴
                        val art = minOf(
                            maxHeight * (if (compact) 0.72f else 0.78f),
                            maxWidth * (if (compact) 0.28f else 0.30f),
                        )
                        // 传输行高度与进度条到传输行的间距，封面底边按它反推，正好落在「时长」那一行底部
                        val transportHeight = if (compact) 72.dp else 96.dp
                        val seekToTransportGap = if (compact) 4.dp else 8.dp
                        // 控件整体上移量：按可用高度取比例，矮屏不会把控件顶出画面
                        val bottomLift = maxHeight * (if (compact) 0.10f else 0.16f)

                        Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.Bottom) {

                            // ---------- 左半屏：一条中轴 ----------
                            Column(
                                Modifier.weight(1f).fillMaxHeight(),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Spacer(Modifier.height(if (compact) 2.dp else 10.dp))

                                // 歌名/歌手：切歌时旧信息淡出、新信息从下浮入（不再硬切）
                                AnimatedContent(
                                    targetState = track,
                                    transitionSpec = trackSwap(),
                                    label = "playerTitle",
                                ) { t ->
                                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                        Text(
                                            t.title,
                                            fontSize = titleSize,
                                            lineHeight = titleLine,
                                            fontWeight = FontWeight.W700,
                                            color = FnColor.Fg,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Spacer(Modifier.height(if (compact) 2.dp else 4.dp))
                                        Text(
                                            t.artist,
                                            fontSize = artistSize,
                                            lineHeight = artistLine,
                                            color = FnColor.Fg2,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }

                                // 歌词块只占 3 行半高度，上下留白相应收紧；多出来的高度大头压到控件下面，控件整体上移
                                Spacer(Modifier.weight(0.18f))

                                // 真实滚动歌词：原文 + 译文，当前行居中高亮，窗口 3.5 行；点歌词进入沉浸歌词页
                                Box(
                                    Modifier
                                        .fillMaxWidth()
                                        .clickable(interactionSource = null, indication = null, onClick = vm::openLyrics),
                                ) {
                                    ScrollingLyric(
                                        lyrics = vm.lyrics,
                                        positionMs = { vm.positionMs },
                                        playing = { vm.playing },
                                        visibleLines = 4,
                                        viewportLines = 3.5f,
                                        lineHeight = lyricLineHeight,
                                        activeSize = lyricActiveSize,
                                        idleSize = lyricIdleSize,
                                        activeLineHeight = lyricActiveLine,
                                        idleLineHeight = lyricIdleLine,
                                        translationSize = lyricTransSize,
                                        translationLineHeight = lyricTransLine,
                                        showTranslation = true,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                }

                                Spacer(Modifier.weight(0.22f))

                                // 选项胶囊行：格式 / 下一首入口 / 流转到小爱（整行居中）
                                Row(
                                    Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(
                                        if (compact) 8.dp else 10.dp,
                                        Alignment.CenterHorizontally,
                                    ),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    GlassPill(Modifier.height(pillHeight), strong = false) {
                                        Text(
                                            track.format.ifBlank { "标准" },
                                            fontSize = pillFont,
                                            color = FnColor.Fg2,
                                            modifier = Modifier.padding(horizontal = pillPad),
                                        )
                                    }
                                    GlassPill(Modifier.height(pillHeight), strong = false) {
                                        Row(
                                            Modifier
                                                .clickable(interactionSource = null, indication = null, onClick = vm::next)
                                                .padding(horizontal = pillPad),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Text("下一首", fontSize = pillFont, color = FnColor.Fg3)
                                            Spacer(Modifier.width(if (compact) 5.dp else 7.dp))
                                            Text(
                                                vm.nextTrack?.title ?: "已到末尾",
                                                fontSize = pillFont,
                                                color = FnColor.Fg2,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.widthIn(max = if (compact) 96.dp else 130.dp),
                                            )
                                        }
                                    }
                                    CastChip(vm, height = pillHeight, fontSize = pillFont, pad = pillPad)
                                }

                                Spacer(Modifier.height(if (compact) 8.dp else 12.dp))

                                // 进度条比左栏窄一圈，居中摆放，左右留出呼吸感
                                Box(
                                    Modifier.fillMaxWidth(if (compact) 0.86f else 0.84f),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    SeekBar(vm, compact)
                                }

                                Spacer(Modifier.height(seekToTransportGap))

                                TransportRow(vm, compact)

                                // 底部固定上移量：控件整体抬高，同时作为封面底边对齐的基准
                                Spacer(Modifier.height(bottomLift))
                            }

                            Spacer(Modifier.width(if (compact) 36.dp else 64.dp))

                            // ---------- 右：放大封面，点击进入沉浸歌词页 ----------
                            // 底边与左侧「时长」文字底部对齐：从行底往上让出 上移量 + 间距 + 传输行
                            AlbumArt(
                                track.palette,
                                Modifier
                                    .padding(bottom = bottomLift + seekToTransportGap + transportHeight)
                                    .size(art)
                                    .clickable(interactionSource = null, indication = null, onClick = vm::openLyrics),
                                FnShape.Lg,
                                coverUrl = OnlineAssets.coverUrl(track),
                            )
                        }
                    }
                }

            // ---------- 定时关闭面板：遮罩 + 底部浮层 ----------
            AnimatedVisibility(visible = showSleep, enter = fadeIn(tween(220)), exit = fadeOut(tween(180))) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.34f))
                        .clickable(interactionSource = null, indication = null) { showSleep = false }
                )
            }
            AnimatedVisibility(
                visible = showSleep,
                enter = fadeIn(tween(180)) + slideInVertically(spring(dampingRatio = 0.80f, stiffness = 380f)) { it / 3 },
                exit = fadeOut(tween(140)) + slideOutVertically(tween(200, easing = FnMotion.EaseEmphasizedIn)) { it / 3 },
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 138.dp),
            ) {
                Column(
                    Modifier
                        .width(700.dp)
                        .clip(FnShape.Xl)
                        .background(Color(0xFF141018).copy(alpha = 0.98f))
                        .background(Glass.Fill)
                        .border(1.dp, Glass.Stroke, FnShape.Xl)
                        .padding(horizontal = 24.dp, vertical = 18.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Timer, null, tint = FnColor.Fg2, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(9.dp))
                        Text("定时关闭", fontSize = 17.sp, fontWeight = FontWeight.W700, color = FnColor.Fg)
                        Spacer(Modifier.weight(1f))
                        Text(
                            when {
                                vm.sleepAfterTrack -> "播完当前歌曲后暂停"
                                vm.sleepUntilMs > 0L -> "已开启 · 剩余 ${vm.sleepRemainMin} 分钟"
                                else -> "未开启"
                            },
                            fontSize = 12.sp,
                            color = if (vm.sleepTimerOn) FnColor.Mint else FnColor.Fg3,
                        )
                    }
                    Spacer(Modifier.height(14.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        FnChip(
                            "播完当前歌曲",
                            height = 44.dp,
                            fontSize = 15.sp,
                            tone = if (vm.sleepAfterTrack) ChipTone.Brand else ChipTone.Neutral,
                            onClick = { vm.setSleepAfterCurrent() },
                        )
                        listOf(15, 30, 60).forEach { m ->
                            FnChip(
                                "$m 分钟",
                                height = 44.dp,
                                fontSize = 15.sp,
                                tone = if (vm.sleepUntilMs > 0L && vm.sleepPresetMin == m) ChipTone.Brand else ChipTone.Neutral,
                                onClick = { vm.setSleepTimer(m) },
                            )
                        }
                        FnChip(
                            "关闭定时",
                            height = 44.dp,
                            fontSize = 15.sp,
                            tone = ChipTone.Neutral,
                            onClick = { vm.cancelSleepTimer() },
                        )
                    }
                }
            }

            // ---------- 歌曲信息面板：右侧 1/3 屏幕（从右向左滑入） ----------
            AnimatedVisibility(
                visible = showInfo,
                enter = fadeIn(tween(200)),
                exit = fadeOut(tween(180)),
            ) {
                Box(Modifier.fillMaxSize()) {
                    Row(Modifier.fillMaxSize()) {
                        // 左侧遮罩：点一下收起面板
                        Box(
                            Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .background(Color.Black.copy(alpha = 0.30f))
                                .clickable(interactionSource = null, indication = null) { showInfo = false }
                        )

                        Column(
                            Modifier
                                .fillMaxHeight()
                                .fillMaxWidth(0.34f)
                                .animateEnterExit(
                                    enter = slideInHorizontally(spring(dampingRatio = 0.84f, stiffness = 360f)) { it },
                                    exit = slideOutHorizontally(tween(240, easing = FnMotion.EaseEmphasizedIn)) { it },
                                )
                                .clip(RoundedCornerShape(topStart = 32.dp, bottomStart = 32.dp))
                                .background(Color(0xFF121016).copy(alpha = 0.985f))
                                .background(Glass.Fill)
                                .verticalScroll(rememberScrollState())
                                .padding(horizontal = 28.dp, vertical = 24.dp),
                        ) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text("歌曲信息", fontSize = 22.sp, fontWeight = FontWeight.W700, color = FnColor.Fg)
                                Spacer(Modifier.weight(1f))
                                GlassIcon(onClick = { showInfo = false }, size = 44.dp) {
                                    Icon(Icons.Rounded.Close, "关闭", tint = FnColor.Fg, modifier = Modifier.size(20.dp))
                                }
                                // 这块面板正好落在右上角时间胶囊下面，给它留出位置，关闭键别被盖住
                                Spacer(Modifier.width(ClockReserve))
                            }
                            Spacer(Modifier.height(16.dp))

                            AlbumArt(
                                track.palette,
                                Modifier
                                    .fillMaxWidth(0.76f)
                                    .aspectRatio(1f)
                                    .align(Alignment.CenterHorizontally),
                                FnShape.Lg,
                                coverUrl = OnlineAssets.coverUrl(track),
                            )
                            Spacer(Modifier.height(16.dp))

                            Text(
                                track.title,
                                fontSize = 22.sp,
                                lineHeight = 30.sp,
                                fontWeight = FontWeight.W700,
                                color = FnColor.Fg,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                track.artist,
                                fontSize = 15.sp,
                                lineHeight = 22.sp,
                                color = FnColor.Fg2,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )

                            Spacer(Modifier.height(14.dp))
                            Box(Modifier.fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = 0.08f)))
                            Spacer(Modifier.height(8.dp))

                            InfoRow("格式", track.format.ifBlank { track.codec.uppercase().ifBlank { "—" } })
                            InfoRow(
                                "码率",
                                if (track.bitrateBps > 0) "${(track.bitrateBps / 1000.0).roundToInt()} kbps" else "—",
                            )
                            InfoRow(
                                "采样率",
                                if (track.sampleRateHz > 0) formatSampleRate(track.sampleRateHz) else "—",
                            )
                            InfoRow("位深", if (track.bitDepth > 0) "${track.bitDepth} bit" else "—")
                            InfoRow("声道", channelText(track.channels))
                            InfoRow("文件大小", if (track.sizeBytes > 0) formatBytes(track.sizeBytes) else "—")
                            InfoRow("时长", if (track.durationMs > 0) formatTime(track.durationMs) else "—")
                        }
                    }
                }
            }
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

/** 歌曲信息面板的一行：左标签右数值 */
@Composable
private fun InfoRow(label: String, value: String) {
    Row(
        Modifier.fillMaxWidth().height(42.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, fontSize = 14.sp, color = FnColor.Fg3, modifier = Modifier.width(78.dp))
        Text(
            value,
            fontSize = 15.sp,
            fontWeight = FontWeight.W600,
            color = FnColor.Fg,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

/**
 * 进度条：点一下跳过去，按住可以拖。
 *
 * 拖动时先只改本地 fraction（界面跟手），松手才真正 seek —— 否则每一帧都向 ExoPlayer
 * 发一次 seekTo，FLAC 直连会卡成一段一段的。
 * 触摸区做成 34dp 高：4dp 的细线在车里根本点不中。
 */
@Composable
private fun SeekBar(vm: HdViewModel, compact: Boolean = false) {
    var dragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableStateOf(0f) }

    val fraction = if (dragging) dragFraction else vm.progress
    val shownMs = if (dragging) (vm.durationMs * dragFraction).toLong() else vm.positionMs
    val timeFont = if (compact) 12.sp else 14.sp

    Column(Modifier.fillMaxWidth()) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(if (compact) 28.dp else 34.dp)
                .pointerInput(Unit) {
                    // 点按与拖动用同一个手势循环处理：按下即定位，移动就跟手，松手才 seek。
                    // 拆成 detectTapGestures + detectHorizontalDragGestures 两个 modifier 会互相抢事件。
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
            // 轨道
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(FnShape.Full)
                    .background(Color.White.copy(alpha = 0.22f))
            )
            // 已播部分
            Box(
                Modifier
                    .fillMaxWidth(fraction)
                    .height(4.dp)
                    .clip(FnShape.Full)
                    .background(Color.White.copy(alpha = 0.96f))
            )
            // 拖拽头：只在按住时出现，静止时保持 QQ 那种「一条线」的干净。
            // 外层容器必须是 34dp 全高 —— 套在 6dp 的进度条里会被父约束压成扁椭圆。
            if (dragging) {
                Box(
                    Modifier
                        .fillMaxWidth(fraction)
                        .height(if (compact) 28.dp else 34.dp),
                    contentAlignment = Alignment.CenterEnd,
                ) {
                    Box(
                        Modifier
                            .size(if (compact) 14.dp else 16.dp)
                            .clip(FnShape.Full)
                            .background(Color.White)
                    )
                }
            }
        }

        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                formatTime(shownMs),
                fontSize = timeFont,
                color = if (dragging) FnColor.Fg else FnColor.Fg2,
            )
            Spacer(Modifier.weight(1f))
            Text(formatTime(vm.durationMs), fontSize = timeFont, color = FnColor.Fg3)
        }
    }
}

/**
 * 底部一排控制：循环 / 上一首 / 播放 / 下一首 / 队列，整体居中于左半屏。
 * 中间播放键是白色半透明圆 —— QQ 音乐就这一个键有「实体」，其余都是裸图标。
 */
@Composable
private fun TransportRow(vm: HdViewModel, compact: Boolean = false) {
    val modeBtn = if (compact) 48.dp else 58.dp
    val skipBtn = if (compact) 62.dp else 74.dp
    val mainBtn = if (compact) 76.dp else 92.dp
    val modeIcon = if (compact) 22.dp else 26.dp
    val skipIcon = if (compact) 30.dp else 36.dp
    val mainIcon = if (compact) 36.dp else 44.dp
    Row(
        Modifier.height(if (compact) 72.dp else 96.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(if (compact) 12.dp else 18.dp),
    ) {
        GlassGhost(onClick = vm::cyclePlayMode, size = modeBtn) {
            // 模式三态切换：旧图标缩退淡出，新图标带弹性放大淡入
            AnimatedContent(
                targetState = vm.playMode,
                transitionSpec = modeSwap(),
                label = "playMode",
            ) { m ->
                PlayModeIcon(
                    m,
                    if (m == PlayMode.ListLoop) Color.White.copy(alpha = 0.82f) else FnColor.Mint,
                    modeIcon,
                )
            }
        }
        GlassGhost(onClick = vm::previous, size = skipBtn) {
            Icon(Icons.Rounded.SkipPrevious, "上一首", tint = Color.White, modifier = Modifier.size(skipIcon))
        }
        val mainInteraction = remember { MutableInteractionSource() }
        Box(
            Modifier
                .size(mainBtn)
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
                label = "playPause",
            ) { p ->
                Icon(
                    if (p) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    if (p) "暂停" else "播放",
                    tint = Color.White,
                    modifier = Modifier.size(mainIcon),
                )
            }
        }
        GlassGhost(onClick = vm::next, size = skipBtn) {
            Icon(Icons.Rounded.SkipNext, "下一首", tint = Color.White, modifier = Modifier.size(skipIcon))
        }
        GlassGhost(onClick = vm::openQueue, size = modeBtn) {
            Icon(Icons.Rounded.QueueMusic, "队列", tint = Color.White.copy(alpha = 0.82f), modifier = Modifier.size(modeIcon))
        }
    }
}
