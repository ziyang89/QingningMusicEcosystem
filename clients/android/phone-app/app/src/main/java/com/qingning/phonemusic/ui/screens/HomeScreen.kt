package com.qingning.phonemusic.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.qingning.eco.client.PlayProgressItem
import com.qingning.phonemusic.data.LibraryRepository
import com.qingning.phonemusic.data.OnlineAssets
import com.qingning.phonemusic.data.model.Track
import com.qingning.phonemusic.ui.PhoneViewModel
import com.qingning.phonemusic.ui.components.AlbumArt
import com.qingning.phonemusic.ui.components.Glass
import com.qingning.phonemusic.ui.components.GlassIcon
import com.qingning.phonemusic.ui.components.PhoneSectionTitle
import com.qingning.phonemusic.ui.components.PhoneTrackRow
import com.qingning.phonemusic.ui.components.formatTime
import com.qingning.phonemusic.ui.theme.FnColor
import com.qingning.phonemusic.ui.theme.FnShape
import kotlinx.coroutines.delay
import java.util.Calendar

/**
 * 手机端首页：问候（右上角搜索入口）→ 横向滑动推荐区（每日推荐大卡 + 右侧滑出的 TOP歌曲 / 漫游）
 * → 「继续聆听」卡（跨端续播，有未听完进度时显示）→ 三宫格统计卡 → 最近添加的歌曲列表。
 */
@Composable
fun HomeScreen(vm: PhoneViewModel) {
    // 「继续聆听」卡限时 20 秒：进入首页开始计时，到时自动隐藏（离开首页再回来重新计时）
    var resumeHidden by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(20_000L)
        resumeHidden = true
    }
    val recent = remember(vm.tracks) { vm.recentTracks }
    val favList = remember(vm.tracks, vm.favorites) { vm.favoriteTracks }
    val rec = vm.recommended
    // TOP 歌曲：本地收听次数（≥30s 才算）排序，不足按服务端历史补齐
    val topTracks = vm.topPlayedTracks()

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

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 20.dp),
    ) {
        // 顶部问候 + 右上角搜索入口（原底栏「搜索」tab 已去掉）
        item {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        greeting,
                        fontSize = 24.sp,
                        lineHeight = 32.sp,
                        fontWeight = FontWeight.W700,
                        color = FnColor.Fg,
                    )
                    Text(
                        "${LibraryRepository.serverLabel} 已连接 · ${vm.tracks.size.coerceAtLeast(vm.queue.size)} 首 · 高音质优先",
                        fontSize = 12.5.sp,
                        lineHeight = 18.sp,
                        color = FnColor.Fg2,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                GlassIcon(onClick = vm::openSearch, size = 42.dp) {
                    Icon(
                        Icons.Rounded.Search,
                        contentDescription = "搜索",
                        tint = FnColor.Fg,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
        }

        // 推荐区：全宽每日推荐大卡（卡内幻灯片）+ 下方两张半卡（TOP歌曲 / 漫游）
        item {
            if (rec.isEmpty()) {
                Text(
                    if (vm.tracks.isEmpty()) "正在读取曲库…" else "最近听过的歌 2 小时内不再推荐，稍后再来看看",
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                    color = FnColor.Fg3,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                )
                Spacer(Modifier.height(8.dp))
            } else {
                RecSection(vm, rec, topTracks)
                Spacer(Modifier.height(18.dp))
            }
        }

        // 跨端续播：服务端有一条未听完的进度 → 「继续聆听」卡（点按从上次听到的位置接着播）；显示 20 秒后自动隐藏
        vm.resumeEntry?.let { entry ->
            item(key = "resume-${entry.track.id}") {
                AnimatedVisibility(
                    visible = !resumeHidden,
                    enter = fadeIn(tween(180)),
                    exit = fadeOut(tween(180)),
                    modifier = Modifier.fillMaxWidth(),
                    label = "resumeCard",
                ) {
                    ResumeCard(vm, entry)
                }
            }
        }

        // 三宫格：全部歌曲 / 最近添加 / 收藏（点开对应分类）+ 最近添加的歌曲
        item {
            Column(Modifier.padding(horizontal = 16.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    StatTile("全部歌曲", "${vm.tracks.size} 首", vm.tracks.firstOrNull(), 0, Modifier.weight(1f)) {
                        vm.openLibrary("all")
                    }
                    StatTile("最近添加", "${vm.recentLibrary.size} 首", recent.firstOrNull(), 2, Modifier.weight(1f)) {
                        vm.openLibrary("recent")
                    }
                    StatTile("收藏", "${vm.favorites.size} 首", favList.firstOrNull(), 4, Modifier.weight(1f)) {
                        vm.openLibrary("fav")
                    }
                }
                Spacer(Modifier.height(22.dp))
                PhoneSectionTitle("最近添加的歌曲", action = "查看全部") { vm.openLibrary("recent") }
                Spacer(Modifier.height(4.dp))
            }
        }

        if (recent.isEmpty()) {
            item {
                Text(
                    "正在读取曲库…",
                    fontSize = 13.sp,
                    color = FnColor.Fg3,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                )
            }
        } else {
            items(recent.take(6), key = { it.id }) { track ->
                PhoneTrackRow(
                    track = track,
                    playing = track.id == vm.current.id,
                    favorite = vm.isFavorite(track.id),
                    onClick = { vm.playTrack(track, recent) },
                    onFavorite = { vm.toggleFavorite(track) },
                    onAdd = { vm.openPlaylistPicker(track) },
                    modifier = Modifier.padding(horizontal = 10.dp),
                )
            }
        }
    }
}

/** 「继续聆听」卡（跨端续播）：封面 + 上次听到的位置 / 总时长 + 细进度线 + 播放圆钮；整卡点按接着播 */
@Composable
private fun ResumeCard(vm: PhoneViewModel, entry: PlayProgressItem) {
    val t = entry.track
    val dur = if (entry.durationMs > 0) entry.durationMs else t.durationMs
    val frac = if (dur > 0) (entry.positionMs.toFloat() / dur).coerceIn(0f, 1f) else 0f
    Box(Modifier.padding(horizontal = 16.dp).padding(bottom = 18.dp)) {
        Row(
            Modifier
                .fillMaxWidth()
                .clip(FnShape.Lg)
                .background(Color(0xFF1B161D).copy(alpha = 0.94f))
                .background(Glass.Fill)
                .background(Glass.TopSheen)
                .border(1.dp, Glass.Stroke, FnShape.Lg)
                .clickable(interactionSource = null, indication = null) { vm.continuePlayback(entry) }
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AlbumArt(t.palette, Modifier.size(52.dp), FnShape.Md, coverUrl = OnlineAssets.coverUrl(t))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    "继续聆听 · 上次听到 ${formatTime(entry.positionMs)} / ${formatTime(dur)}",
                    fontSize = 10.5.sp,
                    lineHeight = 14.sp,
                    color = FnColor.Fg3,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    t.title,
                    fontSize = 15.sp,
                    lineHeight = 20.sp,
                    fontWeight = FontWeight.W700,
                    color = FnColor.Fg,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    t.artist,
                    fontSize = 11.5.sp,
                    lineHeight = 16.sp,
                    color = FnColor.Fg3,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(7.dp))
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(3.dp)
                        .clip(FnShape.Full)
                        .background(Color.White.copy(alpha = 0.12f))
                ) {
                    Box(
                        Modifier
                            .fillMaxWidth(frac)
                            .fillMaxHeight()
                            .clip(FnShape.Full)
                            .background(FnColor.Brand)
                    )
                }
            }
            Spacer(Modifier.width(12.dp))
            Box(
                Modifier.size(40.dp).clip(FnShape.Full).background(FnColor.Brand),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Rounded.PlayArrow,
                    contentDescription = "继续播放",
                    tint = Color.White,
                    modifier = Modifier.size(24.dp),
                )
            }
        }
    }
}

/**
 * 推荐区：一条横向滑动行，三张卡同高（170dp）。
 * 每日推荐 = 全宽大卡（约屏宽 87%，对应原 170dp 的 2 倍），
 * TOP歌曲 / 漫游 = 它的一半宽（约 43.5%，各 17dp 宽 170dp），排在右边，滑动可达。
 */
@Composable
private fun RecSection(vm: PhoneViewModel, rec: List<Track>, topTracks: List<Track>) {
    if (rec.isEmpty()) return
    // TOP歌曲：最常播放的前 3 首封面（不足用曲库补齐）
    val topCovers = remember(topTracks, vm.tracks) {
        (topTracks + vm.tracks).distinctBy { it.id }.take(3)
    }
    // 漫游：随机 3 张封面
    val roamPicks = remember(vm.tracks) { vm.tracks.shuffled().take(3) }
    LazyRow(
        Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.Top,
    ) {
        item(key = "hero") {
            RecHero(vm, rec, Modifier.fillParentMaxWidth(0.87f))
        }
        item(key = "top") {
            HalfTile(
                title = "TOP歌曲",
                covers = topCovers,
                base = FnColor.WarmDeep,
                modifier = Modifier.fillParentMaxWidth(0.435f),
            ) {
                if (topTracks.isNotEmpty()) vm.playAll(topTracks)
            }
        }
        item(key = "roam") {
            HalfTile(
                title = "漫游",
                covers = roamPicks,
                base = FnColor.CoolDeep,
                modifier = Modifier.fillParentMaxWidth(0.435f),
            ) { vm.playShuffled() }
        }
    }
}

/**
 * 全宽「每日推荐」大卡：卡片外框固定，内部横向幻灯片轮播（4 秒一页，底部圆点在卡外居中）。
 * 每页样式：品牌红渐变底 + 左侧歌名/歌手/播放圆钮 + 右侧倾斜专辑封面。
 */
@Composable
private fun RecHero(vm: PhoneViewModel, rec: List<Track>, modifier: Modifier = Modifier) {
    val slides = remember(rec) { rec.take(5) }
    if (slides.isEmpty()) return
    val pager = rememberPagerState(pageCount = { slides.size })
    LaunchedEffect(slides.size, slides.first().id) {
        if (slides.size <= 1) return@LaunchedEffect
        while (true) {
            delay(4_000L)
            if (!pager.isScrollInProgress) {
                pager.animateScrollToPage((pager.currentPage + 1) % slides.size)
            }
        }
    }
    Column(modifier) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(170.dp)
                .clip(FnShape.Xxl),
        ) {
            HorizontalPager(
                state = pager,
                modifier = Modifier.fillMaxSize(),
            ) { page ->
                val t = slides[page]
                val active = vm.current.id == t.id
                HeroSlide(
                    track = t,
                    playing = active && vm.playing,
                    onClick = {
                        if (active && vm.recQueue) vm.toggle() else vm.playTrack(t, rec)
                    },
                )
            }
            // 左上角标签：卡内幻灯片不换标签
            Box(
                Modifier
                    .align(Alignment.TopStart)
                    .padding(start = 14.dp, top = 14.dp)
                    .clip(FnShape.Full)
                    .background(Color.White.copy(alpha = 0.16f))
                    .padding(horizontal = 10.dp, vertical = 4.dp),
            ) {
                Text(
                    "每日推荐",
                    fontSize = 10.5.sp,
                    lineHeight = 14.sp,
                    fontWeight = FontWeight.W600,
                    color = Color.White.copy(alpha = 0.95f),
                )
            }
        }
        Spacer(Modifier.height(9.dp))
        // 卡外圆点：当前页红色长条，其余小圆点
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            slides.indices.forEach { i ->
                val on = pager.currentPage == i
                val w by animateDpAsState(if (on) 22.dp else 6.dp, label = "heroDot")
                Box(
                    Modifier
                        .height(6.dp)
                        .width(w)
                        .clip(FnShape.Full)
                        .background(if (on) FnColor.Brand else Color.White.copy(alpha = 0.22f)),
                )
            }
        }
    }
}

/** 大卡内的一页：红渐变底 + 左侧歌名/歌手/播放钮 + 右侧倾斜封面 */
@Composable
private fun HeroSlide(
    track: Track,
    playing: Boolean,
    onClick: () -> Unit,
) {
    Box(
        Modifier
            .fillMaxSize()
            .clickable(interactionSource = null, indication = null, onClick = onClick)
            .background(
                Brush.linearGradient(
                    colors = listOf(Color(0xFFC22C4A), FnColor.ForYouTop, Color(0xFF5A1020)),
                )
            ),
    ) {
        // 右侧专辑封面：略顺时针倾斜 + 投影
        Box(
            Modifier
                .align(Alignment.CenterEnd)
                .padding(end = 20.dp)
                .size(134.dp)
                .rotate(5f)
                .shadow(
                    elevation = 18.dp,
                    shape = FnShape.Lg,
                    clip = false,
                    ambientColor = Color.Black.copy(alpha = 0.45f),
                    spotColor = Color.Black.copy(alpha = 0.55f),
                ),
        ) {
            AlbumArt(
                track.palette,
                Modifier.fillMaxSize(),
                FnShape.Lg,
                coverUrl = OnlineAssets.coverUrl(track),
            )
        }
        // 左下：歌名 / 歌手 / 播放圆钮
        Column(
            Modifier
                .align(Alignment.BottomStart)
                .padding(start = 18.dp, bottom = 16.dp, end = 160.dp),
        ) {
            Text(
                track.title,
                fontSize = 26.sp,
                lineHeight = 32.sp,
                fontWeight = FontWeight.W700,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                track.artist,
                fontSize = 13.sp,
                lineHeight = 18.sp,
                color = Color.White.copy(alpha = 0.74f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(12.dp))
            Box(
                Modifier
                    .size(44.dp)
                    .clip(FnShape.Full)
                    .background(Color.White.copy(alpha = 0.14f))
                    .border(1.2.dp, Color.White.copy(alpha = 0.46f), FnShape.Full),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    contentDescription = if (playing) "暂停" else "播放推荐",
                    tint = Color.White,
                    modifier = Modifier.size(24.dp),
                )
            }
        }
    }
}

/** 小封面点缀：圆角 + 细白边 + 柔投影 */
@Composable
private fun MiniCover(track: Track, modifier: Modifier = Modifier, border: Dp = 1.2.dp) {
    Box(
        modifier
            .shadow(
                elevation = 8.dp,
                shape = FnShape.Md,
                clip = false,
                ambientColor = Color.Black.copy(alpha = 0.35f),
                spotColor = Color.Black.copy(alpha = 0.45f),
            )
            .clip(FnShape.Md)
            .border(border, Color.White.copy(alpha = 0.24f), FnShape.Md),
    ) {
        AlbumArt(
            track.palette,
            Modifier.matchParentSize(),
            FnShape.Md,
            coverUrl = OnlineAssets.coverUrl(track),
        )
    }
}

/** 半宽功能卡：TOP歌曲 / 漫游 —— 整卡三张封面扇形叠放，仅底部压暗 + 标题 */
@Composable
private fun HalfTile(
    title: String,
    covers: List<Track>,
    base: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Box(
        modifier
            .height(170.dp)
            .clip(FnShape.Lg)
            .background(Brush.linearGradient(listOf(base, FnColor.Ink)))
            .border(1.dp, Color.White.copy(alpha = 0.10f), FnShape.Lg)
            .clickable(interactionSource = null, indication = null, onClick = onClick),
    ) {
        // 扇形三封面：左后 / 右后 / 中间压前，铺满整张卡（出血由卡片圆角裁切）
        covers.getOrNull(1)?.let {
            MiniCover(
                it,
                Modifier
                    .align(Alignment.TopStart)
                    .offset(x = (-28).dp, y = 22.dp)
                    .size(122.dp)
                    .rotate(-16f),
            )
        }
        covers.getOrNull(2)?.let {
            MiniCover(
                it,
                Modifier
                    .align(Alignment.TopEnd)
                    .offset(x = 28.dp, y = 24.dp)
                    .size(122.dp)
                    .rotate(16f),
            )
        }
        covers.getOrNull(0)?.let {
            MiniCover(
                it,
                Modifier
                    .align(Alignment.TopCenter)
                    .offset(y = 8.dp)
                    .size(128.dp)
                    .rotate(-2f),
            )
        }
        // 底部压暗保证标题可读
        Box(
            Modifier
                .matchParentSize()
                .background(
                    Brush.verticalGradient(
                        0.50f to Color.Transparent,
                        1.00f to Color.Black.copy(alpha = 0.78f),
                    )
                )
        )
        Text(
            title,
            fontSize = 16.sp,
            lineHeight = 21.sp,
            fontWeight = FontWeight.W700,
            color = Color.White,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(start = 12.dp, end = 12.dp, bottom = 10.dp),
        )
    }
}

@Composable
private fun StatTile(
    title: String,
    sub: String,
    sample: Track?,
    palette: Int,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Column(
        modifier.clickable(interactionSource = null, indication = null, onClick = onClick),
    ) {
        AlbumArt(
            palette = sample?.palette ?: palette,
            modifier = Modifier.fillMaxWidth().aspectRatio(1f),
            shape = FnShape.Lg,
            coverUrl = sample?.let { OnlineAssets.coverUrl(it) },
        )
        Spacer(Modifier.height(6.dp))
        Text(
            title,
            fontSize = 12.5.sp,
            lineHeight = 17.sp,
            fontWeight = FontWeight.W600,
            color = FnColor.Fg,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            sub,
            fontSize = 10.5.sp,
            lineHeight = 14.sp,
            color = FnColor.Fg3,
            maxLines = 1,
        )
    }
}
