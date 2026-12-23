package com.qingning.tvmusic.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.qingning.tvmusic.R
import com.qingning.tvmusic.data.OnlineAssets
import com.qingning.tvmusic.ui.components.AlbumArt
import com.qingning.tvmusic.ui.components.FavoriteIcon
import com.qingning.tvmusic.ui.components.Glass
import com.qingning.tvmusic.ui.components.playSwap
import com.qingning.tvmusic.ui.components.trackSwap
import com.qingning.tvmusic.ui.theme.FnColor
import com.qingning.tvmusic.ui.theme.FnShape

/** 与车机版一致的尺寸：顶栏 84dp / 左播放侧 380dp / 页面留白 36dp */
private val TopBarHeight: Dp = 84.dp
private val RailWidth: Dp = 380.dp
private val Gutter: Dp = 36.dp
/** 播放侧除封面之外的固定高度（封面下间距 / 歌名 / 标签 / 分隔线 / 底部播放胶囊及间距） */
private val RailFixed: Dp = 211.dp

/**
 * 顶部导航栏 —— 与车机版 CarTopNav 同构：
 * 圆形品牌 logo + 搜索胶囊（非搜索页显示，点了进搜索页）+ 文字 tab「推荐 / 音乐库」+ 右侧玻璃设置圆键。
 * 车机版是触摸操作，TV 版补上焦点能力：每个可点项都是 tvInteractive，遥控器方向键可直达。
 */
@Composable
fun TvTopNav(
    vm: TvViewModel,
    onFocusKey: (String, Boolean) -> Unit,
    requester: (String) -> FocusRequester,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .height(TopBarHeight)
            .padding(start = Gutter, end = Gutter, top = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Image(
            painter = painterResource(R.drawable.fn_logo),
            contentDescription = "青柠音乐",
            modifier = Modifier
                .size(44.dp)
                .clip(CircleShape),
        )
        Spacer(Modifier.width(18.dp))

        // 搜索胶囊：只在非搜索页显示；点了跳到搜索页（SearchScreen 自动聚焦并打开九宫格）
        if (vm.dest != Dest.Search) {
            val searchInteraction = remember { MutableInteractionSource() }
            val searchFocused by searchInteraction.collectIsFocusedAsState()
            Row(
                Modifier
                    .width(304.dp)
                    .height(52.dp)
                    .tvInteractive(searchInteraction, FnShape.Full, focusScale = 1.03f) { vm.select(Dest.Search) }
                    .background(Color.White.copy(alpha = if (searchFocused) 0.12f else 0.055f), FnShape.Full),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                Icon(
                    Icons.Rounded.Search,
                    "搜索",
                    tint = if (searchFocused) FnColor.Fg else FnColor.Fg2,
                    modifier = Modifier.size(22.dp),
                )
                Spacer(Modifier.width(10.dp))
                Text("搜索歌曲、歌手", fontSize = 15.sp, color = if (searchFocused) FnColor.Fg else FnColor.Fg2)
            }
            Spacer(Modifier.width(28.dp))
        }

        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            NavTab("推荐", vm.dest == Dest.Home, "home", onFocusKey, Modifier.focusRequester(requester("home"))) {
                vm.select(Dest.Home)
            }
            NavTab("音乐库", vm.dest == Dest.Library, "library", onFocusKey, Modifier.focusRequester(requester("library"))) {
                vm.select(Dest.Library)
            }
        }

        Spacer(Modifier.weight(1f))

        // 设置：车机同款 52dp 玻璃圆键
        NavGlassIcon(
            icon = Icons.Rounded.Settings,
            label = "设置",
            selected = vm.dest == Dest.Settings,
            focusKey = "settings",
            onFocusKey = onFocusKey,
            modifier = Modifier.focusRequester(requester("settings")),
        ) { vm.select(Dest.Settings) }
        Spacer(Modifier.width(6.dp))
    }
}

/** 顶栏文字 tab（车机同款）：选中 = 白色 8.5% 实心胶囊 + 品牌色粗体字；聚焦加薄荷柔光环 */
@Composable
private fun NavTab(
    label: String,
    selected: Boolean,
    focusKey: String,
    onFocusKey: (String, Boolean) -> Unit,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    LaunchedEffect(focused) { onFocusKey(focusKey, focused) }
    Box(
        modifier
            .height(46.dp)
            .tvInteractive(interaction, FnShape.Full, focusScale = 1.05f, onClick = onClick)
            .background(
                when {
                    selected -> SolidColor(Color.White.copy(alpha = 0.085f))
                    focused -> SolidColor(Color.White.copy(alpha = 0.12f))
                    else -> SolidColor(Color.Transparent)
                },
                FnShape.Full,
            )
            .padding(horizontal = 22.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            fontSize = 17.sp,
            fontWeight = if (selected) FontWeight.W700 else FontWeight.W500,
            color = if (selected) FnColor.Brand else if (focused) FnColor.Fg else FnColor.Fg2,
            maxLines = 1,
        )
    }
}

/** 顶栏玻璃圆键（车机 GlassIcon 同款 52dp：玻璃填充 + 描边，聚焦薄荷光环） */
@Composable
private fun NavGlassIcon(
    icon: ImageVector,
    label: String,
    selected: Boolean,
    focusKey: String,
    onFocusKey: (String, Boolean) -> Unit,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    LaunchedEffect(focused) { onFocusKey(focusKey, focused) }
    Box(
        modifier
            .size(52.dp)
            .tvInteractive(interaction, FnShape.Full, focusScale = 1.08f, onClick = onClick)
            .background(if (selected) Glass.FillStrong else Glass.Fill, FnShape.Full)
            .background(Glass.TopSheen, FnShape.Full)
            .border(1.dp, Glass.Stroke, FnShape.Full),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            icon,
            label,
            tint = if (selected || focused) FnColor.Fg else FnColor.Fg.copy(alpha = 0.9f),
            modifier = Modifier.size(25.dp),
        )
    }
}

/**
 * 左侧常驻播放侧（面向 TV 精简后）：
 * 大封面（细边框焦点）→ 歌名 + 收藏 → 歌手标签 → 分隔线 → 底部玻璃播放胶囊（只有 上一首 / 播放暂停 / 下一首）。
 * — 不再显示歌词预览与音质标签（歌词在播放页里看）；
 * — 播放胶囊聚焦时选中项就是一个白色实心圆圈（参考实拍图），图标变深色，不加厚边框/光晕；
 * — 封面聚焦时只是一圈细薄荷描边。
 */
@Composable
fun TvPlayerRail(vm: TvViewModel, modifier: Modifier = Modifier) {
    val track = vm.current
    BoxWithConstraints(
        modifier
            .width(RailWidth)
            .fillMaxHeight()
            .padding(start = 28.dp, end = 28.dp, top = 4.dp, bottom = 30.dp),
    ) {
        // 封面吃满剩余高度，宽度跟栏宽齐平 —— 和播放胶囊同宽，上下边界对齐
        val art = minOf(maxWidth, maxHeight - RailFixed).coerceAtLeast(140.dp)

        Column(
            Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // 大封面：可聚焦（细边框），确认键进播放页（播放页即歌词页）
            RailCover(
                coverUrl = OnlineAssets.coverUrl(track),
                palette = track.palette,
                size = art,
                onClick = vm::openPlayer,
            )

            Spacer(Modifier.height(26.dp))

            // 歌名 + 右侧收藏（收藏图标与歌名等高对齐）
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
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
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                // 收藏图标：与歌名同高（32dp），可聚焦，不加圆圈容器
                val fav = vm.isFavorite(track.id)
                val favInteraction = remember { MutableInteractionSource() }
                val favFocused by favInteraction.collectIsFocusedAsState()
                Box(
                    Modifier
                        .size(32.dp)
                        .tvInteractive(favInteraction, FnShape.Full, focusScale = 1.10f) {
                            vm.toggleFavorite(track)
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    FavoriteIcon(
                        fav,
                        if (fav) FnColor.Brand else if (favFocused) FnColor.Mint else FnColor.Fg2,
                        24.dp,
                    )
                }
            }

            Spacer(Modifier.height(8.dp))

            // 歌手名：去掉胶囊，直接文字，字号放大
            Text(
                track.artist,
                fontSize = 15.sp,
                lineHeight = 22.sp,
                color = FnColor.Fg2,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth(),
            )

            Spacer(Modifier.weight(1f))

            // 底部玻璃播放胶囊：只保留 上一首 / 播放•暂停 / 下一首；选中项 = 白色实心圆圈
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(94.dp)
                    .clip(FnShape.Full)
                    .background(Glass.FillStrong)
                    .background(Glass.TopSheen)
                    .border(1.dp, Glass.StrokePill, FnShape.Full),
                contentAlignment = Alignment.Center,
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceEvenly,
                ) {
                    TransportButton(
                        onClick = { if (vm.queue.isNotEmpty()) vm.previous() },
                        size = 66.dp,
                    ) { focused ->
                        Icon(
                            Icons.Rounded.SkipPrevious,
                            "上一首",
                            tint = if (focused) TransportFocusInk else Color.White,
                            modifier = Modifier.size(30.dp),
                        )
                    }
                    TransportButton(
                        onClick = { vm.toggle() },
                        size = 84.dp,
                    ) { focused ->
                        AnimatedContent(targetState = vm.playing, transitionSpec = playSwap(), label = "railPlay") { p ->
                            Icon(
                                if (p) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                if (p) "暂停" else "播放",
                                tint = if (focused) TransportFocusInk else Color.White,
                                modifier = Modifier.size(44.dp),
                            )
                        }
                    }
                    TransportButton(
                        onClick = { if (vm.queue.isNotEmpty()) vm.next() },
                        size = 66.dp,
                    ) { focused ->
                        Icon(
                            Icons.Rounded.SkipNext,
                            "下一首",
                            tint = if (focused) TransportFocusInk else Color.White,
                            modifier = Modifier.size(30.dp),
                        )
                    }
                }
            }
        }
    }
}

/** 焦点态白色圆圈上的深色图标（参考实拍图：白底圆 + 深色播放/暂停图标） */
private val TransportFocusInk = Color(0xFF1D2540)
/** 焦点态圆圈填充色（近白，比纯白柔和一点） */
private val TransportFocusCircle = Color(0xFFF1ECEF)

/** 播放侧封面：聚焦只画一圈细薄荷描边（1.5dp），不放大、不加光晕 */
@Composable
private fun RailCover(coverUrl: String?, palette: Int, size: Dp, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    Box(
        Modifier
            .size(size)
            .clip(FnShape.Lg)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .focusable(interactionSource = interaction),
    ) {
        AlbumArt(palette, Modifier.fillMaxSize(), FnShape.Lg, coverUrl = coverUrl)
        if (focused) {
            Box(Modifier.matchParentSize().border(1.5.dp, FnColor.Mint, FnShape.Lg))
        }
    }
}

/** 播放胶囊里的传输键：聚焦时显示一个白色实心圆圈 + 图标变深色；未聚焦只是白色图标 */
@Composable
private fun TransportButton(
    onClick: () -> Unit,
    size: Dp,
    content: @Composable (focused: Boolean) -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val scale by animateFloatAsState(
        targetValue = if (focused) 1.04f else 1f,
        animationSpec = spring(dampingRatio = 1f, stiffness = 1200f),
        label = "transportScale",
    )
    Box(
        Modifier
            .size(size)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(CircleShape)
            .background(if (focused) TransportFocusCircle else Color.Transparent, CircleShape)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .focusable(interactionSource = interaction),
        contentAlignment = Alignment.Center,
    ) { content(focused) }
}

/** 细边框圆形按钮（收藏心形）：聚焦只加一圈 1.5dp 薄荷描边 */
@Composable
private fun ThinFocusCircle(
    onClick: () -> Unit,
    size: Dp,
    content: @Composable (focused: Boolean) -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    Box(
        Modifier
            .size(size)
            .clip(CircleShape)
            .border(1.5.dp, if (focused) FnColor.Mint else Color.Transparent, CircleShape)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .focusable(interactionSource = interaction),
        contentAlignment = Alignment.Center,
    ) { content(focused) }
}

/** 小号玻璃标签胶囊（车机 GlassPill(strong=false) 同款） */
@Composable
private fun GlassMiniPill(content: @Composable () -> Unit) {
    Box(
        Modifier
            .height(30.dp)
            .clip(FnShape.Full)
            .background(Glass.FillSoft)
            .background(Glass.TopSheen)
            .border(1.dp, Glass.Stroke, FnShape.Full),
        contentAlignment = Alignment.Center,
    ) { content() }
}
