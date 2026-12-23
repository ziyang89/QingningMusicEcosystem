package com.qingning.tvmusic.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.qingning.tvmusic.data.LibraryRepository
import com.qingning.tvmusic.data.OnlineAssets
import com.qingning.tvmusic.data.model.Track
import com.qingning.tvmusic.ui.TvPillButton
import com.qingning.tvmusic.ui.TvSectionHeader
import com.qingning.tvmusic.ui.TvViewModel
import com.qingning.tvmusic.ui.components.AlbumArt
import com.qingning.tvmusic.ui.components.Glass
import com.qingning.tvmusic.ui.theme.FnColor
import com.qingning.tvmusic.ui.theme.FnShape
import com.qingning.tvmusic.ui.tvInteractive
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Calendar

/** 电视首页：顶部问候 + 推荐大卡 / 快捷入口 + 横向海报流（最近添加 / 收藏 / 全部歌曲） */
@Composable
fun HomeScreen(vm: TvViewModel, refocusTick: Int = 0) {
    val recent = remember(vm.tracks) { vm.recentTracks }
    val favList = remember(vm.tracks, vm.favorites) { vm.favoriteTracks }
    val rec = vm.recommended
    val recFeatured = if (vm.recQueue) rec.firstOrNull { it.id == vm.current.id } else null
    // 沉浸式精选：焦点落到「为你推荐」海报上时，大卡实时切换成该曲预览。
    // 用 State 对象传进 HeroCard，只在 HeroCard 内部读取 —— 预览切换不再让整个首页重组
    val previewRecId = remember { mutableStateOf<String?>(null) }

    val hour by produceState(initialValue = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)) {
        while (true) {
            value = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
            delay(30_000L)
        }
    }
    val greeting = when (hour) {
        in 0..4 -> "凌晨好"
        in 5..10 -> "早上好"
        in 11..12 -> "中午好"
        in 13..17 -> "下午好"
        else -> "晚上好"
    }

    val firstFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        delay(160)
        runCatching { firstFocus.requestFocus() }
    }
    LaunchedEffect(refocusTick) {
        if (refocusTick > 0) {
            delay(120)
            runCatching { firstFocus.requestFocus() }
        }
    }

    // 首页顶部的问候语不是焦点项：从下方列表按「上」回到推荐大卡/快捷入口时，
    // bringIntoView 只保证当前焦点项可见，问候语会一直留在视口上方。这里检测到顶部第一行获得焦点
    // （或列表已经不在一级）时把列表滚回最顶，问候语就能重新露出来。
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var topRowFocused by remember { mutableStateOf(false) }
    LaunchedEffect(topRowFocused) {
        if (topRowFocused && listState.firstVisibleItemIndex > 0) {
            scope.launch { listState.animateScrollToItem(0) }
        }
    }

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        contentPadding = PaddingValues(bottom = 30.dp),
    ) {
        item(key = "greeting") {
            Row(verticalAlignment = Alignment.Bottom) {
                Column {
                    Text(greeting, fontSize = 36.sp, lineHeight = 44.sp, fontWeight = FontWeight.W800, color = FnColor.Fg)
                    Text(
                        "${LibraryRepository.serverLabel} 已连接 · ${vm.tracks.size.coerceAtLeast(vm.queue.size)} 首 · 高音质优先",
                        fontSize = 15.sp,
                        lineHeight = 22.sp,
                        color = FnColor.Fg2,
                    )
                }
            }
        }

        item(key = "hero") {
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(184.dp)
                    .onFocusChanged { topRowFocused = it.hasFocus },
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                HeroCard(
                    vm = vm,
                    rec = rec,
                    recFeatured = recFeatured,
                    previewRecId = previewRecId,
                    modifier = Modifier.weight(1f).focusRequester(firstFocus),
                    onPlay = { t ->
                        if (t != null) {
                            if (vm.recQueue && t.id == vm.current.id) vm.toggle() else vm.playTrack(t, rec)
                        }
                    },
                )
                Column(Modifier.width(250.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    QuickTile(
                        title = "随机播放",
                        subtitle = "${vm.tracks.size} 首轮播",
                        icon = Icons.Rounded.Shuffle,
                        tint = FnColor.Cool,
                        modifier = Modifier.weight(1f),
                        onClick = { vm.playShuffled() },
                    )
                    QuickTile(
                        title = "我的收藏",
                        subtitle = "${vm.favorites.size} 首",
                        icon = Icons.Rounded.Favorite,
                        tint = FnColor.Brand,
                        modifier = Modifier.weight(1f),
                        onClick = { vm.openLibrary("fav") },
                    )
                }
            }
        }

        item(key = "rec-header") {
            TvSectionHeader("为你推荐", actionLabel = "换一批") { vm.refreshRecommended() }
        }
        item(key = "rec-row") {
            if (rec.isEmpty()) {
                EmptyRow("正在准备推荐…")
            } else {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    contentPadding = PaddingValues(start = 20.dp, end = 24.dp),
                ) {
                    items(rec.take(14), key = { it.id }) { track ->
                        PosterCard(
                            track = track,
                            playing = vm.current.id == track.id && vm.playing,
                            onFocused = { previewRecId.value = track.id },
                            memCacheKey = track.let { "home:" + OnlineAssets.coverUrl(it) },
                            onClick = { vm.playTrack(track, rec) },
                        )
                    }
                }
            }
        }

        item(key = "recent-header") {
            TvSectionHeader("最近添加", actionLabel = "查看全部") { vm.openLibrary("recent") }
        }
        item(key = "recent-row") {
            if (recent.isEmpty()) {
                EmptyRow("正在读取曲库…")
            } else {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    contentPadding = PaddingValues(start = 20.dp, end = 24.dp),
                ) {
                    items(recent, key = { it.id }) { track ->
                        PosterCard(
                            track = track,
                            playing = vm.current.id == track.id && vm.playing,
                            onClick = { vm.playTrack(track, vm.recentLibrary) },
                        )
                    }
                }
            }
        }

        item(key = "fav-header") {
            TvSectionHeader("收藏", actionLabel = "查看全部") { vm.openLibrary("fav") }
        }
        item(key = "fav-row") {
            if (favList.isEmpty()) {
                EmptyRow("还没有收藏 · 在播放页按爱心收藏，歌会出现在这里")
            } else {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    contentPadding = PaddingValues(start = 20.dp, end = 24.dp),
                ) {
                    items(favList.take(16), key = { it.id }) { track ->
                        PosterCard(
                            track = track,
                            playing = vm.current.id == track.id && vm.playing,
                            onClick = { vm.playTrack(track, favList) },
                        )
                    }
                }
            }
        }

        item(key = "all-header") {
            TvSectionHeader("全部歌曲", actionLabel = "查看全部") { vm.openLibrary("all") }
        }
        item(key = "all-row") {
            if (vm.tracks.isEmpty()) {
                EmptyRow("正在读取曲库…")
            } else {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    contentPadding = PaddingValues(start = 20.dp, end = 24.dp),
                ) {
                    items(vm.tracks.take(14), key = { it.id }) { track ->
                        PosterCard(
                            track = track,
                            playing = vm.current.id == track.id && vm.playing,
                            onClick = { vm.playTrack(track, vm.tracks) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyRow(text: String) {
    Box(
        Modifier
            .fillMaxWidth()
            .height(96.dp)
            .background(Color.White.copy(alpha = 0.04f), FnShape.Lg),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(text, fontSize = 15.sp, color = FnColor.Fg3, modifier = Modifier.padding(horizontal = 24.dp))
    }
}

@Composable
private fun HeroCard(
    vm: TvViewModel,
    rec: List<Track>,
    recFeatured: Track?,
    previewRecId: State<String?>,
    modifier: Modifier = Modifier,
    onPlay: (Track?) -> Unit,
) {
    val previewRec = previewRecId.value?.let { id -> rec.firstOrNull { it.id == id } }
    // 自动轮播：每 10 秒切到下一首推荐并循环；正在预览海报或正在放推荐队列时停在当前曲
    var autoIndex by remember(rec) { mutableIntStateOf(0) }
    LaunchedEffect(rec, previewRec, recFeatured) {
        if (rec.size <= 1 || previewRec != null || recFeatured != null) return@LaunchedEffect
        while (true) {
            delay(10_000L)
            autoIndex = (autoIndex + 1) % rec.size
        }
    }
    val autoTrack = rec.getOrNull(autoIndex % rec.size.coerceAtLeast(1))
    val track = previewRec ?: recFeatured ?: autoTrack
    val playing = track != null && vm.playing && vm.current.id == track.id
    val previewing = previewRec != null
    val page = rec.indexOfFirst { it.id == track?.id }.coerceAtLeast(0)
    val pageCount = rec.size
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    Box(modifier.fillMaxHeight()) {
        Box(
            Modifier
                .fillMaxSize()
                .tvInteractive(interaction, FnShape.Xxl, focusScale = 1.015f) { onPlay(track) }
                .background(
                    Brush.linearGradient(
                        listOf(
                            if (focused) Color(0xFFC4263D) else FnColor.ForYouTop,
                            FnColor.ForYouBottom,
                        ),
                    ),
                )
                .background(Glass.TopSheen)
                .border(1.dp, Glass.Stroke, FnShape.Xxl)
                .padding(horizontal = 24.dp, vertical = 16.dp),
        ) {
            AnimatedContent(
                targetState = track,
                transitionSpec = {
                    (fadeIn(tween(420)) + slideInHorizontally(tween(420)) { it / 12 }) togetherWith
                        (fadeOut(tween(300)) + slideOutHorizontally(tween(300)) { -it / 12 })
                },
                label = "heroSlide",
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.CenterStart,
            ) { t ->
                Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                    AlbumArt(
                        palette = t?.palette ?: 0,
                        modifier = Modifier.size(150.dp),
                        shape = RoundedCornerShape(20.dp),
                        coverUrl = t?.let { OnlineAssets.coverUrl(it) },
                        memCacheKey = t?.let { "home:" + OnlineAssets.coverUrl(it) },
                    )
                    Spacer(Modifier.width(24.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            when {
                                playing -> "正在播放 · 为你推荐"
                                previewing -> "精选预览 · 按确认键播放"
                                else -> "为你推荐"
                            },
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.W700,
                            color = FnColor.Mint,
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            t?.title ?: "正在准备推荐…",
                            fontSize = 38.sp,
                            lineHeight = 46.sp,
                            fontWeight = FontWeight.W800,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            t?.let { "${it.artist} · ${it.album.ifBlank { it.format }}" } ?: "根据你的收藏和播放记录生成",
                            fontSize = 16.sp,
                            lineHeight = 22.sp,
                            color = Color.White.copy(alpha = 0.78f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(14.dp))
                        Row(
                            Modifier
                                .height(46.dp)
                                .background(Color.White.copy(alpha = if (focused) 0.24f else 0.15f), FnShape.Full)
                                .background(Glass.TopSheen, FnShape.Full)
                                .border(1.dp, Color.White.copy(alpha = 0.16f), FnShape.Full)
                                .padding(horizontal = 18.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                null,
                                tint = Color.White,
                                modifier = Modifier.size(22.dp),
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                if (playing) "暂停" else "播放推荐",
                                fontSize = 16.sp,
                                fontWeight = FontWeight.W700,
                                color = Color.White,
                            )
                        }
                    }
                }
            }
        }
        // 精选轮播分页指示：当前曲目随焦点海报切换
        if (pageCount > 1) {
            Row(
                Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 22.dp, bottom = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // 最多 8 个点；条目多于 8 时按比例映射当前页，避免第 9 首以后没有高亮点
                val dotCount = minOf(pageCount, 8)
                val activeDot = if (pageCount <= dotCount) page.coerceIn(0, dotCount - 1)
                else ((page.toFloat() / pageCount) * dotCount).toInt().coerceIn(0, dotCount - 1)
                repeat(dotCount) { i ->
                    Box(
                        Modifier
                            .height(6.dp)
                            .width(if (i == activeDot) 18.dp else 6.dp)
                            .background(
                                if (i == activeDot) FnColor.Mint else Color.White.copy(alpha = 0.35f),
                                RoundedCornerShape(percent = 50),
                            ),
                    )
                }
            }
        }
    }
}


@Composable
private fun QuickTile(
    title: String,
    subtitle: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    tint: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    Row(
        modifier
            .fillMaxWidth()
            .tvInteractive(interaction, FnShape.Xxl, focusScale = 1.04f, onClick = onClick)
            .background(
                Brush.linearGradient(
                    listOf(
                        tint.copy(alpha = if (focused) 0.75f else 0.55f),
                        tint.copy(alpha = if (focused) 0.50f else 0.34f),
                    ),
                ),
            )
            .background(Glass.TopSheen)
            .border(1.dp, Glass.Stroke, FnShape.Xxl)
            .padding(horizontal = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(46.dp)
                .background(Color.Black.copy(alpha = 0.24f), FnShape.Full)
                .border(1.dp, Color.White.copy(alpha = 0.10f), FnShape.Full),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, null, tint = Color.White, modifier = Modifier.size(24.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column {
            Text(title, fontSize = 19.sp, fontWeight = FontWeight.W800, color = Color.White)
            Text(subtitle, fontSize = 12.5.sp, color = Color.White.copy(alpha = 0.75f))
        }
    }
}

@Composable
private fun PosterCard(
    track: Track,
    playing: Boolean,
    onFocused: (() -> Unit)? = null,
    memCacheKey: String? = null,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    // 焦点停稳 45ms 再切大卡预览：按住方向键快速划过海报时不反复请求封面，跟手且不卡
    LaunchedEffect(focused) {
        if (focused) {
            delay(45)
            onFocused?.invoke()
        }
    }
    Column(
        Modifier
            .width(164.dp)
            .tvInteractive(interaction, FnShape.Lg, focusScale = 1.10f, onClick = onClick)
            .background(if (focused) Glass.FillSoft else SolidColor(Color.Transparent), FnShape.Lg)
            .padding(8.dp),
    ) {
        Box {
            AlbumArt(
                track.palette,
                Modifier.fillMaxWidth().aspectRatio(1f),
                FnShape.Md,
                coverUrl = OnlineAssets.coverUrl(track),
                memCacheKey = memCacheKey,
            )
            if (playing) {
                Box(
                    Modifier
                        .align(Alignment.BottomEnd)
                        .padding(8.dp)
                        .size(32.dp)
                        .background(FnColor.Brand, FnShape.Full),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Rounded.Pause, "正在播放", tint = FnColor.OnBrand, modifier = Modifier.size(18.dp))
                }
            }
        }
        Spacer(Modifier.height(7.dp))
        Text(
            track.title,
            fontSize = 16.sp,
            lineHeight = 21.sp,
            fontWeight = if (playing) FontWeight.W700 else FontWeight.W600,
            color = if (playing) FnColor.BrandSoft else FnColor.Fg,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            track.artist,
            fontSize = 12.5.sp,
            lineHeight = 16.sp,
            color = FnColor.Fg3,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
