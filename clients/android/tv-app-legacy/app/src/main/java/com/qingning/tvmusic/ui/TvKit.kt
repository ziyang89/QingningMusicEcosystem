package com.qingning.tvmusic.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.QueueMusic
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.qingning.tvmusic.data.OnlineAssets
import com.qingning.tvmusic.data.model.Track
import com.qingning.tvmusic.playback.PlayMode
import com.qingning.tvmusic.ui.components.AlbumArt
import com.qingning.tvmusic.ui.components.FavoriteIcon
import com.qingning.tvmusic.ui.components.FnChip
import com.qingning.tvmusic.ui.components.Glass
import com.qingning.tvmusic.ui.components.PlayModeIcon
import com.qingning.tvmusic.ui.components.modeSwap
import com.qingning.tvmusic.ui.components.playSwap
import com.qingning.tvmusic.ui.components.trackSwap
import com.qingning.tvmusic.ui.theme.FnColor
import com.qingning.tvmusic.ui.theme.FnShape
import com.qingning.tvmusic.ui.components.formatTime
import kotlinx.coroutines.launch

/**
 * 覆盖层（播放页 / 歌词页 / 队列）打开时，把底层主界面的可交互修饰符整体关掉，
 * 防止方向键把焦点搜到看不见的背景控件上。
 * 不用 focusGroup + canFocus=false：Compose 1.7 在混合焦点树里会触发
 * "ActiveParent must have a focusedChild" 崩溃（平板上实测踩到）。
 */
val LocalTvInteractiveEnabled = staticCompositionLocalOf { true }

/** 电视端焦点缩放：聚焦时轻微放大 + 薄荷绿描边，遥控器一眼能看清当前落在哪 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Modifier.tvInteractive(
    interaction: MutableInteractionSource,
    shape: Shape = FnShape.Lg,
    focusScale: Float = 1.05f,
    enabled: Boolean = true,
    onClick: () -> Unit,
): Modifier {
    val active = LocalTvInteractiveEnabled.current
    if (!active) return this.clip(shape)
    val focused by interaction.collectIsFocusedAsState()
    val pressed by interaction.collectIsPressedAsState()
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    // Compose 1.7 的 LazyColumn / LazyRow 不会在焦点移到屏幕外时自动滚动：
    // 聚焦时主动 bringIntoView，让列表跟随遥控器焦点滚动（库列表 / 搜索结果 / 队列 / 首页海报流都靠它）。
    // 可视区域向外多留 20dp：聚焦会放大（最多 1.10×）+ 外圈柔光，否则贴边的卡片描边和下方文字会被列表视口 / 底部播放条裁掉。
    val bringRequester = remember { BringIntoViewRequester() }
    // 用普通数组持有尺寸，不走 MutableState（滚动时每个可见项每帧都会回调 onGloballyPositioned，避免无谓的快照写入开销）
    val nodeSize = remember { intArrayOf(0, 0) }
    val haloMarginPx = with(density) { 20.dp.toPx() }
    val scale by animateFloatAsState(
        targetValue = when {
            !enabled -> 1f
            focused -> focusScale
            pressed -> 0.97f
            else -> 1f
        },
        // 临界阻尼：聚焦放大不回弹；刚度调高一点让反馈更跟手（盒子上帧率不高，动画要短）
        animationSpec = spring(dampingRatio = 1f, stiffness = 1200f),
        label = "tvFocusScale",
    )
    return this
        .bringIntoViewRequester(bringRequester)
        .onGloballyPositioned {
            nodeSize[0] = it.size.width
            nodeSize[1] = it.size.height
        }
        .onFocusChanged { st ->
            if (st.isFocused) {
                scope.launch {
                    val w = nodeSize[0].toFloat()
                    val h = nodeSize[1].toFloat()
                    val m = haloMarginPx
                    val rect = if (w > 0f && h > 0f) Rect(-m, -m, w + m, h + m) else null
                    runCatching {
                        if (rect != null) bringRequester.bringIntoView(rect) else bringRequester.bringIntoView()
                    }
                }
            }
        }
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
        // 柔光焦点环：用两圈半透明薄荷描边模拟外发光。
        // 不用 Modifier.shadow(自定义颜色) —— 在平板上与 graphicsLayer 缩放叠加会出现内部深色矩形渲染残影。
        .drawBehind {
            if (focused && enabled) {
                drawFocusHalo(shape, 14.dp.toPx(), FnColor.Mint.copy(alpha = 0.10f))
                drawFocusHalo(shape, 8.dp.toPx(), FnColor.Mint.copy(alpha = 0.22f))
            }
        }
        .clip(shape)
        .border(
            width = 3.dp,
            color = if (focused && enabled) FnColor.Mint else Color.Transparent,
            shape = shape,
        )
        // 禁用（如「连接中…」）时保留焦点、不响应点击并整体压暗，避免焦点凭空跳走
        .then(
            if (enabled) Modifier.clickable(interactionSource = interaction, indication = null, onClick = onClick)
            else Modifier,
        )
        .focusable(interactionSource = interaction)
        .then(if (enabled) Modifier else Modifier.alpha(0.42f))
}

/** 沿任意 Shape 的轮廓画一圈描边（用作焦点柔光，替代 Modifier.shadow） */
private fun DrawScope.drawFocusHalo(shape: Shape, width: Float, color: Color) {
    val outline = shape.createOutline(size, layoutDirection, this)
    val path = Path().apply {
        when (outline) {
            is Outline.Rounded -> addRoundRect(outline.roundRect)
            is Outline.Generic -> addPath(outline.path)
            is Outline.Rectangle -> addRect(outline.rect)
        }
    }
    drawPath(path, color, style = Stroke(width = width))
}

/** 电视端圆形玻璃按钮：焦点环 + 聚焦放大 */
@Composable
fun TvIconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 62.dp,
    selected: Boolean = false,
    background: Color? = null,
    content: @Composable () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    Box(
        modifier
            .size(size)
            .tvInteractive(interaction, FnShape.Full, focusScale = 1.10f, onClick = onClick)
            .background(
                when {
                    selected -> SolidColor(FnColor.Mint.copy(alpha = 0.22f))
                    background != null -> SolidColor(background)
                    else -> Glass.FillStrong
                },
                FnShape.Full,
            )
            .background(Glass.TopSheen, FnShape.Full)
            .then(
                if (selected && !focused) Modifier.border(1.5.dp, FnColor.Mint.copy(alpha = 0.65f), FnShape.Full)
                else Modifier.border(1.dp, Glass.Stroke, FnShape.Full),
            ),
        contentAlignment = Alignment.Center,
    ) { content() }
}

/** 电视端胶囊按钮：文字 + 可选图标，聚焦时描边 + 放大 */
@Composable
fun TvPillButton(
    text: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    selected: Boolean = false,
    primary: Boolean = false,
    enabled: Boolean = true,
    height: Dp = 46.dp,
    fontSize: Int = 16,
    padH: Dp = 20.dp,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val bg: Brush = when {
        primary -> Brush.verticalGradient(listOf(FnColor.Brand, FnColor.BrandDeep))
        selected -> Brush.verticalGradient(
            listOf(FnColor.Mint.copy(alpha = 0.26f), FnColor.Mint.copy(alpha = 0.16f)),
        )
        else -> Glass.Fill
    }
    val fg = when {
        primary -> FnColor.OnBrand
        selected -> FnColor.Mint
        else -> FnColor.Fg
    }
    Row(
        modifier
            .height(height)
            .tvInteractive(interaction, RoundedCornerShape(percent = 50), focusScale = 1.10f, enabled = enabled, onClick = onClick)
            .background(bg)
            .background(Glass.TopSheen)
            .border(
                1.dp,
                if (focused) FnColor.Mint else Color.White.copy(alpha = 0.10f),
                RoundedCornerShape(percent = 50),
            )
            .padding(horizontal = padH),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        if (selected && !primary) {
            // 选中态不止换颜色：再加一个对勾，色弱/远看也能分辨
            Icon(Icons.Rounded.Check, null, tint = fg, modifier = Modifier.size((fontSize + 4).dp))
            Spacer(Modifier.width(6.dp))
        } else if (icon != null) {
            Icon(icon, null, tint = fg, modifier = Modifier.size((fontSize + 6).dp))
            Spacer(Modifier.width(8.dp))
        }
        Text(text, color = fg, fontSize = fontSize.sp, fontWeight = FontWeight.W600, maxLines = 1)
    }
}

/** 区块标题 + 右侧可聚焦操作（如「查看全部」「换一批」） */
@Composable
fun TvSectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    Row(
        modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            title,
            fontSize = 27.sp,
            lineHeight = 34.sp,
            fontWeight = FontWeight.W700,
            color = FnColor.Fg,
            modifier = Modifier.weight(1f),
        )
        if (actionLabel != null && onAction != null) {
            TvPillButton(actionLabel, height = 38.dp, fontSize = 14, padH = 16.dp, onClick = onAction)
        }
    }
}

/** 列表里的歌曲行：左边序号/封面/歌名歌手，右边爱心 + 时长；整行可聚焦 */
@Composable
fun TvTrackRow(
    index: Int,
    track: Track,
    playing: Boolean,
    favorite: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    focusScale: Float = 1.015f,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    Row(
        modifier
            .fillMaxWidth()
            .height(64.dp)
            .tvInteractive(interaction, FnShape.Md, focusScale = focusScale, onClick = onClick)
            .background(
                when {
                    focused -> SolidColor(Color.White.copy(alpha = 0.13f))
                    playing -> Glass.FillSoft
                    else -> SolidColor(Color.Transparent)
                },
                FnShape.Md,
            )
            .background(
                if (focused) Glass.TopSheen else SolidColor(Color.Transparent),
                FnShape.Md,
            )
            .padding(start = 12.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            if (playing) "▶" else "${index + 1}",
            fontSize = 13.sp,
            color = if (playing || focused) Color.White else FnColor.Fg3,
            textAlign = TextAlign.Center,
            modifier = Modifier.width(34.dp),
        )
        AlbumArt(
            track.palette,
            Modifier.size(46.dp),
            RoundedCornerShape(12.dp),
            coverUrl = OnlineAssets.coverUrl(track),
        )
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                track.title,
                fontSize = 17.sp,
                lineHeight = 23.sp,
                fontWeight = if (playing || focused) FontWeight.W700 else FontWeight.W600,
                color = if (playing) FnColor.BrandSoft else FnColor.Fg,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                "${track.artist} · ${track.album.ifBlank { track.format }}",
                fontSize = 12.5.sp,
                lineHeight = 17.sp,
                color = FnColor.Fg3,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            track.formatDisplay(),
            fontSize = 12.sp,
            color = FnColor.Fg3,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.width(84.dp),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            formatTime(track.durationMs),
            fontSize = 13.5.sp,
            color = FnColor.Fg2,
            textAlign = TextAlign.End,
            modifier = Modifier.width(46.dp),
        )
        // 列表行内不放可聚焦按钮：爱心只做静态状态展示，收藏操作在播放页
        if (favorite) {
            Spacer(Modifier.width(6.dp))
            Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
                FavoriteIcon(true, FnColor.Brand, 19.dp)
            }
        }
    }
}

/** 底部常驻播放条：柔光玻璃浮条；封面 / 歌名 / 进度 / 传输键 / 队列 / 歌词；整条可聚焦进播放页 */
@Composable
fun TvNowPlayingBar(
    vm: TvViewModel,
    modifier: Modifier = Modifier,
) {
    val track = vm.current
    val interaction = remember { MutableInteractionSource() }
    val barShape = RoundedCornerShape(24.dp)
    Row(
        modifier
            .fillMaxWidth()
            .height(92.dp)
            .tvInteractive(interaction, barShape, focusScale = 1.012f, onClick = { vm.openPlayer() })
            .background(Color(0xFF15131A).copy(alpha = 0.90f), barShape)
            .background(Glass.FillSoft, barShape)
            .background(Glass.TopSheen, barShape)
            .border(1.dp, Glass.Stroke, barShape)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AlbumArt(
            track.palette,
            Modifier.size(64.dp),
            RoundedCornerShape(15.dp),
            coverUrl = OnlineAssets.coverUrl(track),
        )
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            AnimatedContent(
                targetState = track,
                transitionSpec = trackSwap(),
                label = "tvBarTitle",
                modifier = Modifier.fillMaxWidth(),
            ) { t ->
                Column {
                    Text(
                        t.title,
                        fontSize = 19.sp,
                        lineHeight = 25.sp,
                        fontWeight = FontWeight.W700,
                        color = FnColor.Fg,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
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
        }
        Spacer(Modifier.width(14.dp))
        // 进度条：仅在播放条上做展示；进播放页可遥控快进/快退。
        // 单独抽成 composable：播放位置每 300ms 更新一次，只重组这一小块，不再带着整条播放条 + 封面一起重组
        TvBarProgress(vm, Modifier.width(180.dp))
        Spacer(Modifier.width(14.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TvIconButton(onClick = { if (vm.queue.isNotEmpty()) vm.previous() }, size = 42.dp) {
                Icon(Icons.Rounded.SkipPrevious, "上一首", tint = FnColor.Fg, modifier = Modifier.size(22.dp))
            }
            // 播放 / 暂停（主按钮，大一号）
            val playInteraction = remember { MutableInteractionSource() }
            Box(
                Modifier
                    .size(54.dp)
                    .tvInteractive(playInteraction, FnShape.Full, focusScale = 1.10f) { vm.toggle() }
                    .background(FnColor.Brand, FnShape.Full)
                    .background(Glass.TopSheen, FnShape.Full)
                    .border(2.dp, FnColor.BrandSoft.copy(alpha = 0.35f), FnShape.Full),
                contentAlignment = Alignment.Center,
            ) {
                AnimatedContent(targetState = vm.playing, transitionSpec = playSwap(), label = "tvBarPlay") { p ->
                    Icon(
                        if (p) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        if (p) "暂停" else "播放",
                        tint = FnColor.OnBrand,
                        modifier = Modifier.size(28.dp),
                    )
                }
            }
            TvIconButton(onClick = { if (vm.queue.isNotEmpty()) vm.next() }, size = 42.dp) {
                Icon(Icons.Rounded.SkipNext, "下一首", tint = FnColor.Fg, modifier = Modifier.size(22.dp))
            }
            TvIconButton(onClick = vm::cyclePlayMode, size = 42.dp) {
                AnimatedContent(targetState = vm.playMode, transitionSpec = modeSwap(), label = "tvBarMode") { m ->
                    PlayModeIcon(m, FnColor.Fg2, 19.dp)
                }
            }
            TvIconButton(onClick = vm::openQueue, size = 42.dp) {
                Icon(Icons.Rounded.QueueMusic, "播放队列", tint = FnColor.Fg, modifier = Modifier.size(21.dp))
            }
            TvPillButton("歌词", height = 40.dp, fontSize = 13, padH = 13.dp, onClick = vm::openLyrics)
        }
    }
}


/** 列表右侧格式列：把 PCM_S16LE 16bit 这类长编码名收敛成 PCM 16bit，避免被截断 */
fun Track.formatDisplay(): String {
    val raw = format.trim()
    val codec = raw.substringBefore(' ').uppercase()
    val suffix = raw.substringAfter(' ', "")
    val short = when {
        codec.startsWith("PCM") || codec.startsWith("DSD") -> codec.substringBefore('_')
        else -> codec
    }
    return if (suffix.isBlank()) short else "$short $suffix"
}


/** 底部播放条的进度区（单独读取 positionMs / durationMs，把每 300ms 一次的重组限制在最小范围） */
@Composable
private fun TvBarProgress(vm: TvViewModel, modifier: Modifier = Modifier) {
    val progress = vm.progress.coerceIn(0f, 1f)
    val pos = vm.positionMs
    val duration = vm.durationMs
    Column(modifier) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(5.dp)
                .clip(RoundedCornerShape(percent = 50))
                .background(Color.White.copy(alpha = 0.14f)),
        ) {
            Box(
                Modifier
                    .fillMaxWidth(progress)
                    .height(5.dp)
                    .background(FnColor.Mint, RoundedCornerShape(percent = 50)),
            )
        }
        Spacer(Modifier.height(5.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(formatTime(pos), fontSize = 11.5.sp, color = FnColor.Fg3)
            Text(formatTime(duration), fontSize = 11.5.sp, color = FnColor.Fg3)
        }
    }
}
