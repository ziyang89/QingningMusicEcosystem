package com.qingning.tvmusic.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.QueueMusic
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.qingning.tvmusic.data.OnlineAssets
import com.qingning.tvmusic.data.model.Track
import com.qingning.tvmusic.playback.PlayMode
import com.qingning.tvmusic.ui.Overlay
import com.qingning.tvmusic.ui.TvViewModel
import com.qingning.tvmusic.ui.components.AlbumArt
import com.qingning.tvmusic.ui.components.AmbientBackground
import com.qingning.tvmusic.ui.components.FavoriteIcon
import com.qingning.tvmusic.ui.components.Glass
import com.qingning.tvmusic.ui.components.PlayModeIcon
import com.qingning.tvmusic.ui.components.ScrollingLyric
import com.qingning.tvmusic.ui.components.formatBytes
import com.qingning.tvmusic.ui.components.formatTime
import com.qingning.tvmusic.ui.components.modeSwap
import com.qingning.tvmusic.ui.components.playSwap
import com.qingning.tvmusic.ui.components.trackSwap
import com.qingning.tvmusic.ui.theme.FnColor
import com.qingning.tvmusic.ui.theme.FnShape
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * 播放页 = 歌词页，版式与控件照车机版 PlayerScreen：
 * 左半屏一条中轴线（歌名/歌手 → 3.5 行滚动歌词 → 格式/收藏/歌曲信息胶囊 → 细线进度条 → 传输键），
 * 顺序：格式（展示）/ 收藏 / 歌曲信息，队列走传输行最右队列键。
 * TV 适配：所有可点控件都可聚焦（遥控器方向键可达），焦点样式与首页播放侧一致 —
 * 传输键选中 = 白色实心圆圈 + 深色图标，其余控件选中 = 细薄荷描边。
 * 15 秒无操作自动隐藏全部控件，只保留封面和歌词；隐藏后按任意键 / 返回键先唤回控件，
 * 控件显示时再按返回键退出播放页。
 */
@Composable
fun PlayerScreen(vm: TvViewModel, seed: Color = Color(0xFF3A2430)) {
    val track = vm.current
    var showInfo by remember { mutableStateOf(false) }

    // 15 秒无操作自动隐藏控件（只保留封面和歌词）
    var controlsVisible by remember { mutableStateOf(true) }
    var lastActionAt by remember { mutableLongStateOf(System.currentTimeMillis()) }

    val focusPlay = remember { FocusRequester() }
    val rootFocus = remember { FocusRequester() }
    val queueBtnFocus = remember { FocusRequester() }
    val infoBtnFocus = remember { FocusRequester() }
    val scope = rememberCoroutineScope()

    // 首次进入播放页 → 聚焦播放键；关闭队列 → 焦点回到顶栏「队列」胶囊
    var prevOverlay by remember { mutableStateOf(vm.overlay) }
    LaunchedEffect(vm.overlay) {
        val cur = vm.overlay
        val from = if (prevOverlay != cur) prevOverlay else vm.lastClosedOverlay
        prevOverlay = cur
        if (cur == Overlay.Player) {
            lastActionAt = System.currentTimeMillis()
            controlsVisible = true
            val target = if (from == Overlay.PlayerQueue) queueBtnFocus else focusPlay
            delay(60)
            if (runCatching { target.requestFocus() }.isFailure) {
                delay(140)
                runCatching { target.requestFocus() }
            }
        }
    }

    // 暂停时控件常驻：播放状态变化时重置空闲计时；若隐藏状态下播放停了（如播到末尾自动暂停），把控件唤回来
    LaunchedEffect(vm.playing) {
        lastActionAt = System.currentTimeMillis()
        if (!vm.playing && !controlsVisible && vm.overlay == Overlay.Player) {
            controlsVisible = true
            scope.launch {
                delay(70)
                runCatching { focusPlay.requestFocus() }
            }
        }
    }

    // 自动隐藏计时：只在「播放中」计时（暂停时不隐藏），每 0.5s 检查一次空闲时长；浮层/面板打开或队列覆盖时不隐藏
    LaunchedEffect(controlsVisible, showInfo, vm.overlay, vm.playing) {
        while (controlsVisible && !showInfo && vm.overlay == Overlay.Player && vm.playing) {
            val left = 15_000L - (System.currentTimeMillis() - lastActionAt)
            if (left <= 0L) {
                controlsVisible = false
                // 等控件退出重组完成后把焦点交给根节点（隐藏期间由它接收遥控器按键来唤回控件）
                scope.launch {
                    repeat(12) {
                        delay(70)
                        if (!controlsVisible) runCatching { rootFocus.requestFocus() } else return@launch
                    }
                }
                break
            }
            delay(minOf(left, 500L).coerceAtLeast(40L))
        }
    }

    // 关闭面板后把焦点还给触发按钮
    fun dismissPanel() {
        showInfo = false
        lastActionAt = System.currentTimeMillis()
        scope.launch {
            delay(110)
            runCatching { infoBtnFocus.requestFocus() }
        }
    }

    BackHandler(enabled = showInfo) { dismissPanel() }

    // 返回键：控件隐藏时先唤回控件（不退出）；控件显示时再按一次才退出播放页回首页
    BackHandler(enabled = vm.overlay == Overlay.Player && !showInfo) {
        if (!controlsVisible) {
            lastActionAt = System.currentTimeMillis()
            controlsVisible = true
            scope.launch {
                delay(70)
                runCatching { focusPlay.requestFocus() }
            }
        } else {
            vm.closeOverlay()
        }
    }

    AmbientBackground(seed, Modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.22f))
                .focusRequester(rootFocus)
                // 控件隐藏时根节点持有焦点，保证遥控器任意键能唤回控件；控件可见时根节点不参与焦点搜索
                .onPreviewKeyEvent { e ->
                    if (e.type == KeyEventType.KeyDown && e.key != Key.Back) {
                        lastActionAt = System.currentTimeMillis()
                        if (!controlsVisible) {
                            controlsVisible = true
                            scope.launch {
                                delay(70)
                                runCatching { focusPlay.requestFocus() }
                            }
                            return@onPreviewKeyEvent true
                        }
                    }
                    false
                }
                .focusProperties { canFocus = !controlsVisible }
                .focusable(),
        ) {
            Column(
                Modifier
                    .fillMaxSize()
                    .padding(start = 56.dp, end = 56.dp, top = 16.dp, bottom = 12.dp),
            ) {
                // 顶部不再放队列胶囊与收藏/歌曲信息（队列走底部传输行队列键；收藏与歌曲信息移入选项胶囊行右端）
                Spacer(Modifier.height(8.dp))

                BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
                    // 封面 1:1，右半屏展示，底边与左侧「时长」行对齐
                    val art = minOf(maxHeight * 0.78f, maxWidth * 0.30f)
                    val transportHeight = 96.dp
                    val seekToTransportGap = 8.dp
                    val bottomLift = maxHeight * 0.16f

                    Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.Bottom) {
                        // ---------- 左半屏：一条中轴 ----------
                        Column(
                            Modifier.weight(1f).fillMaxHeight(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Spacer(Modifier.height(8.dp))

                            // 歌名 / 歌手（收起时与歌词形变同步：淡出 + 向上收拢高度）
                            AnimatedVisibility(
                                visible = controlsVisible,
                                enter = fadeIn(tween(260, delayMillis = 120)) +
                                    expandVertically(tween(420, easing = FastOutSlowInEasing), expandFrom = Alignment.Top),
                                exit = fadeOut(tween(200)) +
                                    shrinkVertically(tween(420, easing = FastOutSlowInEasing), shrinkTowards = Alignment.Top),
                            ) {
                                AnimatedContent(
                                    targetState = track,
                                    transitionSpec = trackSwap(),
                                    label = "playerTitle",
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
                            }

                            Spacer(Modifier.weight(0.18f))

                            // 滚动歌词（原文 + 译文）：同一个组件在「4 行紧凑」与「7 行沉浸」之间连续形变
                            // （行距撑开 + 字号缩放 + 当前行滑向居中），不再生硬地整块替换
                            AnimatedLyric(vm, controlsVisible, Modifier.fillMaxWidth())

                            Spacer(Modifier.weight(0.22f))

                            // 选项胶囊行：格式（展示）/ 收藏 / 歌曲信息
                            AnimatedVisibility(
                                visible = controlsVisible,
                                enter = fadeIn(tween(260, delayMillis = 120)) +
                                    expandVertically(tween(420, easing = FastOutSlowInEasing), expandFrom = Alignment.Bottom),
                                exit = fadeOut(tween(200)) +
                                    shrinkVertically(tween(420, easing = FastOutSlowInEasing), shrinkTowards = Alignment.Bottom),
                            ) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                        PlayerPill(onClick = {}, height = 34.dp, padH = 13.dp, enabled = false) {
                                            Text(
                                                track.format.ifBlank { "标准" },
                                                fontSize = 11.sp,
                                                color = FnColor.Fg2,
                                            )
                                        }
                                        val fav = vm.isFavorite(track.id)
                                        PlayerGlassIcon(onClick = { vm.toggleFavorite(track) }, size = 34.dp) { focused ->
                                            FavoriteIcon(
                                                fav,
                                                if (fav) FnColor.Brand else if (focused) FnColor.Mint else FnColor.Fg2,
                                                16.dp,
                                            )
                                        }
                                        PlayerGlassIcon(
                                            onClick = { showInfo = true },
                                            size = 34.dp,
                                            modifier = Modifier.focusRequester(infoBtnFocus),
                                        ) { focused ->
                                            Icon(
                                                Icons.Rounded.MoreHoriz,
                                                "歌曲信息",
                                                tint = if (focused) FnColor.Mint else FnColor.Fg2,
                                                modifier = Modifier.size(18.dp),
                                            )
                                        }
                                    }

                                    Spacer(Modifier.height(12.dp))

                                    // 进度条比左半屏窄一圈，居中摆放
                                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                                        TvSeekBar(vm, Modifier.fillMaxWidth(0.84f))
                                    }

                                    Spacer(Modifier.height(seekToTransportGap))

                                    TransportRow(vm, focusPlay, queueBtnFocus)
                                }
                            }

                            // 控件可见时把整体上抬 bottomLift；隐藏时随歌词形变平滑收拢，让歌词正好落在屏幕垂直中心
                            AnimatedVisibility(
                                visible = controlsVisible,
                                enter = fadeIn(tween(200)) +
                                    expandVertically(tween(420, easing = FastOutSlowInEasing), expandFrom = Alignment.Top),
                                exit = fadeOut(tween(200)) +
                                    shrinkVertically(tween(420, easing = FastOutSlowInEasing), shrinkTowards = Alignment.Top),
                            ) {
                                Spacer(Modifier.height(bottomLift))
                            }
                        }

                        Spacer(Modifier.width(64.dp))

                        // ---------- 右：只放大封面，不放可点元素 ----------
                        AlbumArt(
                            track.palette,
                            Modifier
                                .padding(bottom = bottomLift + seekToTransportGap + transportHeight)
                                .size(art),
                            FnShape.Lg,
                            coverUrl = OnlineAssets.coverUrl(track),
                        )
                    }
                }
            }

            // 歌曲信息面板（右侧 1/3，车机同款）
            if (showInfo) InfoPanel(track) { dismissPanel() }
        }
    }
}

/** 歌词区：随控件显隐在「4 行紧凑」与「7 行沉浸」之间连续形变（只在自身范围内重组，不影响整页） */
@Composable
private fun AnimatedLyric(vm: TvViewModel, controlsVisible: Boolean, modifier: Modifier = Modifier) {
    val expand by animateFloatAsState(
        targetValue = if (controlsVisible) 0f else 1f,
        animationSpec = tween(durationMillis = 520, easing = FastOutSlowInEasing),
        label = "playerLyricExpand",
    )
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
        maxLines = 2,
        modifier = modifier,
        expand = expand,
        compactViewportLines = 4f,
        compactLineHeight = 50.dp,
        compactActiveSize = 24.sp,
        compactIdleSize = 17.sp,
        compactTranslationSize = 13.sp,
    )
}

/** 车机同款传输键：循环 / 上一首 / 播放·暂停（白色半透明圆）/ 下一首 / 队列；TV 聚焦 = 白色实心圆圈 + 深色图标 */
@Composable
private fun TransportRow(vm: TvViewModel, playFocus: FocusRequester, queueFocus: FocusRequester) {
    Row(
        Modifier.height(96.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        TransportBtn(onClick = vm::cyclePlayMode, size = 58.dp) { focused ->
            AnimatedContent(targetState = vm.playMode, transitionSpec = modeSwap(), label = "playerMode") { m ->
                PlayModeIcon(
                    m,
                    if (focused) TransportFocusInk
                    else if (m == PlayMode.ListLoop) Color.White.copy(alpha = 0.82f) else FnColor.Mint,
                    26.dp,
                )
            }
        }
        TransportBtn(onClick = { if (vm.queue.isNotEmpty()) vm.previous() }, size = 74.dp) { focused ->
            Icon(
                Icons.Rounded.SkipPrevious,
                "上一首",
                tint = if (focused) TransportFocusInk else Color.White,
                modifier = Modifier.size(36.dp),
            )
        }
        TransportBtn(
            onClick = { vm.toggle() },
            size = 92.dp,
            solidCircle = true,
            modifier = Modifier.focusRequester(playFocus),
        ) { focused ->
            AnimatedContent(targetState = vm.playing, transitionSpec = playSwap(), label = "playerPlay") { p ->
                Icon(
                    if (p) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    if (p) "暂停" else "播放",
                    tint = if (focused) TransportFocusInk else Color.White,
                    modifier = Modifier.size(44.dp),
                )
            }
        }
        TransportBtn(onClick = { if (vm.queue.isNotEmpty()) vm.next() }, size = 74.dp) { focused ->
            Icon(
                Icons.Rounded.SkipNext,
                "下一首",
                tint = if (focused) TransportFocusInk else Color.White,
                modifier = Modifier.size(36.dp),
            )
        }
        TransportBtn(onClick = vm::openQueue, size = 58.dp, modifier = Modifier.focusRequester(queueFocus)) { focused ->
            Icon(
                Icons.Rounded.QueueMusic,
                "队列",
                tint = if (focused) TransportFocusInk else Color.White.copy(alpha = 0.82f),
                modifier = Modifier.size(26.dp),
            )
        }
    }
}

private val TransportFocusInk = Color(0xFF1D2540)
private val TransportFocusCircle = Color(0xFFF1ECEF)

@Composable
private fun TransportBtn(
    onClick: () -> Unit,
    size: Dp,
    solidCircle: Boolean = false,
    modifier: Modifier = Modifier,
    content: @Composable (focused: Boolean) -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val scale by animateFloatAsState(
        targetValue = if (focused) 1.04f else 1f,
        animationSpec = spring(dampingRatio = 1f, stiffness = 1200f),
        label = "playerTransportScale",
    )
    Box(
        modifier
            .size(size)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(CircleShape)
            .background(
                when {
                    focused -> TransportFocusCircle
                    solidCircle -> Color.White.copy(alpha = 0.22f)
                    else -> Color.Transparent
                },
                CircleShape,
            )
            .then(
                if (!focused && solidCircle) Modifier.border(1.dp, Color.White.copy(alpha = 0.34f), CircleShape)
                else Modifier,
            )
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .focusable(interactionSource = interaction),
        contentAlignment = Alignment.Center,
    ) { content(focused) }
}

/** 顶栏玻璃圆键（车机 GlassIcon 同款）：聚焦只加一圈细薄荷描边 + 轻放大 */
@Composable
private fun PlayerGlassIcon(
    onClick: () -> Unit,
    size: Dp,
    modifier: Modifier = Modifier,
    content: @Composable (focused: Boolean) -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val scale by animateFloatAsState(
        targetValue = if (focused) 1.06f else 1f,
        animationSpec = spring(dampingRatio = 1f, stiffness = 1200f),
        label = "playerGlassScale",
    )
    Box(
        modifier
            .size(size)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(CircleShape)
            .background(Glass.Fill)
            .background(Glass.TopSheen)
            .border(1.dp, Glass.Stroke, CircleShape)
            .then(if (focused) Modifier.border(1.5.dp, FnColor.Mint, CircleShape) else Modifier)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .focusable(interactionSource = interaction),
        contentAlignment = Alignment.Center,
    ) { content(focused) }
}

/** 小号玻璃胶囊按钮（车机 GlassPill(strong=false) 同款）；enabled=false 时只作展示不可聚焦 */
@Composable
private fun PlayerPill(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    height: Dp = 40.dp,
    padH: Dp = 13.dp,
    enabled: Boolean = true,
    content: @Composable (focused: Boolean) -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    var m = modifier
    if (enabled) m = m.height(height)
    else m = m.height(height)
    val base = m
        .clip(FnShape.Full)
        .background(Glass.FillSoft)
        .background(Glass.TopSheen)
        .then(
            if (enabled && focused) Modifier.border(1.5.dp, FnColor.Mint, FnShape.Full)
            else Modifier.border(1.dp, Glass.Stroke, FnShape.Full),
        )
        .padding(horizontal = padH)
    Box(
        if (enabled) {
            base
                .clickable(interactionSource = interaction, indication = null, onClick = onClick)
                .focusable(interactionSource = interaction)
        } else base,
        contentAlignment = Alignment.Center,
    ) { content(enabled && focused) }
}

/** 进度条（车机同款细线样式）+ TV 遥控器快退/快进 5 秒 */
@Composable
private fun TvSeekBar(vm: TvViewModel, modifier: Modifier = Modifier) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    Box(
        modifier
            .height(50.dp)
            .clip(FnShape.Md)
            .border(1.5.dp, if (focused) FnColor.Mint else Color.Transparent, FnShape.Md)
            .onPreviewKeyEvent { e ->
                if (e.type == KeyEventType.KeyDown) {
                    when (e.key) {
                        Key.DirectionLeft -> {
                            vm.seekToMs((vm.positionMs - 5_000L).coerceAtLeast(0L))
                            true
                        }
                        Key.DirectionRight -> {
                            vm.seekToMs((vm.positionMs + 5_000L).coerceAtMost(vm.durationMs.coerceAtLeast(0L)))
                            true
                        }
                        else -> false
                    }
                } else false
            }
            .clickable(interactionSource = interaction, indication = null) { vm.toggle() }
            .focusable(interactionSource = interaction)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(Modifier.fillMaxWidth()) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(FnShape.Full)
                    .background(Color.White.copy(alpha = 0.22f)),
            ) {
                Box(
                    Modifier
                        .fillMaxWidth(vm.progress.coerceIn(0f, 1f))
                        .height(4.dp)
                        .clip(FnShape.Full)
                        .background(Color.White.copy(alpha = 0.96f)),
                )
            }
            Spacer(Modifier.height(6.dp))
            Row(Modifier.fillMaxWidth()) {
                Text(
                    formatTime(vm.positionMs),
                    fontSize = 14.sp,
                    color = if (focused) FnColor.Fg else FnColor.Fg2,
                )
                Spacer(Modifier.weight(1f))
                Text(formatTime(vm.durationMs), fontSize = 14.sp, color = FnColor.Fg3)
            }
        }
    }
}

/** 歌曲信息面板（车机同款右侧 1/3 浮层） */
@Composable
private fun InfoPanel(track: Track, onClose: () -> Unit) {
    val closeFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        delay(140)
        runCatching { closeFocus.requestFocus() }
    }
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.30f)))
        Column(
            Modifier
                .align(Alignment.CenterEnd)
                .fillMaxHeight()
                .fillMaxWidth(0.34f)
                .clip(RoundedCornerShape(topStart = 32.dp, bottomStart = 32.dp))
                .background(Color(0xFF121016).copy(alpha = 0.985f))
                .background(Glass.Fill)
                .padding(horizontal = 28.dp, vertical = 24.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("歌曲信息", fontSize = 22.sp, fontWeight = FontWeight.W700, color = FnColor.Fg)
                Spacer(Modifier.weight(1f))
                PlayerGlassIcon(
                    onClick = onClose,
                    size = 44.dp,
                    modifier = Modifier.focusRequester(closeFocus),
                ) { focused ->
                    Icon(
                        Icons.Rounded.Close,
                        "关闭",
                        tint = if (focused) FnColor.Mint else FnColor.Fg,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            Spacer(Modifier.height(12.dp))

            AlbumArt(
                track.palette,
                Modifier
                    .fillMaxWidth(0.62f)
                    .aspectRatio(1f)
                    .align(Alignment.CenterHorizontally),
                FnShape.Lg,
                coverUrl = OnlineAssets.coverUrl(track),
            )
            Spacer(Modifier.height(12.dp))

            Text(
                track.title,
                fontSize = 22.sp,
                lineHeight = 30.sp,
                fontWeight = FontWeight.W700,
                color = FnColor.Fg,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                track.artist,
                fontSize = 15.sp,
                lineHeight = 22.sp,
                color = FnColor.Fg2,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )

            Spacer(Modifier.height(10.dp))
            Box(Modifier.fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = 0.08f)))
            Spacer(Modifier.height(6.dp))

            InfoRow("格式", track.format.ifBlank { track.codec.uppercase().ifBlank { "—" } })
            InfoRow(
                "码率",
                if (track.bitrateBps > 0) "${(track.bitrateBps / 1000.0).roundToInt()} kbps" else "—",
            )
            InfoRow("采样率", if (track.sampleRateHz > 0) formatSampleRate(track.sampleRateHz) else "—")
            InfoRow("位深", if (track.bitDepth > 0) "${track.bitDepth} bit" else "—")
            InfoRow("声道", channelText(track.channels))
            InfoRow("文件大小", if (track.sizeBytes > 0) formatBytes(track.sizeBytes) else "—")
            InfoRow("时长", if (track.durationMs > 0) formatTime(track.durationMs) else "—")
        }
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row(
        Modifier.fillMaxWidth().height(38.dp),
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

private fun formatSampleRate(hz: Int): String =
    if (hz % 1000 == 0) "${hz / 1000} kHz" else "%.1f kHz".format(hz / 1000f)

private fun channelText(ch: Int): String = when (ch) {
    0 -> "—"
    1 -> "1 声道 · 单声道"
    2 -> "2 声道 · 立体声"
    else -> "$ch 声道"
}
