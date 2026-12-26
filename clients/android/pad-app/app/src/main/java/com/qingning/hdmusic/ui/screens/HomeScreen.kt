package com.qingning.hdmusic.ui.screens

import com.qingning.hdmusic.data.LibraryRepository
import com.qingning.hdmusic.data.OnlineAssets
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowForwardIos
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.qingning.hdmusic.data.model.Track
import com.qingning.hdmusic.ui.HdViewModel
import com.qingning.hdmusic.ui.components.AlbumArt
import com.qingning.hdmusic.ui.components.FavoriteIcon
import com.qingning.hdmusic.ui.components.GlassPanel
import com.qingning.hdmusic.ui.components.GlassPill
import com.qingning.hdmusic.ui.components.formatTime
import com.qingning.hdmusic.ui.theme.FnColor
import com.qingning.hdmusic.ui.theme.FnShape
import kotlinx.coroutines.delay
import java.util.Calendar

/**
 * 首页：不在按专辑分类，只有「为你推荐 / 最近添加的歌曲 / 收藏」。
 * 节奏照QQ 音乐：扁统计卡 → 异形推荐卡横滑 → 歌曲横卡。
 */
@Composable
fun HomeScreen(vm: HdViewModel) {
    val recent = remember(vm.tracks) { vm.recentTracks }
    // 收藏要过一遍全库（几千首）：只在曲库或收藏变化时重算，别跟着每次重组跑
    val favList = remember(vm.tracks, vm.favorites) { vm.favoriteTracks }
    val rec = vm.recommended

    // For You 卡跟随「猜你喜欢」队列：正在播推荐队列时显示当前这首（换歌/播完自动切歌都会跟着变），
    // 否则显示推荐第一位。之前固定 rec.first()，播完下一首后卡片还停在第一首，看起来像「还是刚那首歌」。
    val recFeatured = if (vm.recQueue) rec.firstOrNull { it.id == vm.current.id } else null
    val forYouTrack = recFeatured ?: rec.firstOrNull()

    // 按本地时间问候，每 30 秒校一次（跨小时/跨天都会自动换）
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

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(top = 6.dp)
    ) {
        Row(verticalAlignment = Alignment.Bottom) {
            Column {
                Text(greeting, fontSize = 30.sp, lineHeight = 40.sp, fontWeight = FontWeight.W700, color = FnColor.Fg)
                Text(
                    "${LibraryRepository.serverLabel} 已连接 · ${vm.tracks.size.coerceAtLeast(vm.queue.size)} 首 · 高音质优先",
                    fontSize = 15.sp,
                    lineHeight = 22.sp,
                    color = FnColor.Fg2,
                )
            }
        }

        Spacer(Modifier.height(18.dp))

        // ---- 三宫格：全部歌曲 / 最近添加 / 收藏（封面上的播放键 = 播这一整类）----
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            StatCard(
                title = "全部歌曲",
                subtitle = "${vm.tracks.size} 首",
                cover = vm.tracks.firstOrNull()?.let { OnlineAssets.coverUrl(it) },
                palette = 0,
                playLabel = "播放全部歌曲",
                modifier = Modifier.weight(1f),
                onClick = { vm.openLibrary("all") },
                onPlay = { vm.playAll(vm.tracks) },
            )
            StatCard(
                title = "最近添加",
                subtitle = recent.firstOrNull()?.title ?: "—",
                cover = recent.firstOrNull()?.let { OnlineAssets.coverUrl(it) },
                palette = 2,
                playLabel = "播放最近添加",
                modifier = Modifier.weight(1f),
                onClick = { vm.openLibrary("recent") },
                onPlay = { vm.playAll(vm.recentLibrary) },
            )
            StatCard(
                title = "收藏",
                subtitle = "${vm.favorites.size} 首",
                cover = favList.firstOrNull()?.let { OnlineAssets.coverUrl(it) },
                palette = 4,
                playLabel = "播放收藏",
                modifier = Modifier.weight(1f),
                onClick = { vm.openLibrary("fav") },
                onPlay = { vm.playAll(favList) },
            )
        }

        Spacer(Modifier.height(24.dp))

        SectionTitle("为你推荐", "换一批") { vm.refreshRecommended() }
        Spacer(Modifier.height(12.dp))

        // ---- 推荐行：品牌大卡 + 两张新碟宽卡 + 两张歌单窄卡 ----
        LazyRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            item {
                ForYouCard(
                    track = forYouTrack,
                    playing = vm.playing && forYouTrack?.id == vm.current.id,
                    onPlay = {
                        val t = forYouTrack
                        if (t != null) {
                            // 正在播推荐队列里的当前曲 → 点圆钮是暂停/继续；否则从这首起播推荐队列
                            if (vm.recQueue && t.id == vm.current.id) vm.toggle() else vm.playTrack(t, rec)
                        }
                    },
                )
            }
            items(rec.drop(1).take(2), key = { it.id }) { track ->
                TrackReleaseCard(track) { vm.playTrack(track, rec) }
            }
            item {
                CoolTile("随机播放", "${vm.tracks.size} 首轮播", FnColor.Cool, FnColor.CoolDeep) {
                    vm.playShuffled()
                }
            }
            item {
                CoolTile("我的收藏", "${vm.favorites.size} 首", FnColor.Warm, FnColor.WarmDeep) {
                    vm.openLibrary("fav")
                }
            }
        }

        Spacer(Modifier.height(24.dp))

        SectionTitle("最近添加的歌曲", "查看全部") { vm.openLibrary("recent") }
        Spacer(Modifier.height(12.dp))

        if (recent.isEmpty()) {
            EmptyHint("正在读取曲库…")
        } else {
            // 歌曲横卡：扁宽，信息是歌名 / 歌手 / 格式 + 时长，右侧爱心直接可点
            LazyRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                items(recent, key = { it.id }) { track ->
                    SongCard(
                        track = track,
                        playing = track.id == vm.current.id,
                        favorite = vm.isFavorite(track.id),
                        onClick = { vm.playTrack(track, vm.tracks) },
                        onFavorite = { vm.toggleFavorite(track) },
                        onAdd = { vm.openPlaylistPicker(track) },
                    )
                }
            }
        }

        Spacer(Modifier.height(24.dp))

        SectionTitle("收藏", "查看全部") { vm.openLibrary("fav") }
        Spacer(Modifier.height(12.dp))

        if (favList.isEmpty()) {
            GlassPanel(Modifier.fillMaxWidth().height(96.dp), soft = true) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.CenterStart) {
                    Text(
                        "还没有收藏 · 点歌曲右侧的爱心收藏，歌会出现在这里",
                        fontSize = 15.sp,
                        color = FnColor.Fg3,
                        modifier = Modifier.padding(horizontal = 22.dp),
                    )
                }
            }
        } else {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                items(favList.take(10), key = { it.id }) { track ->
                    SongCard(
                        track = track,
                        playing = track.id == vm.current.id,
                        favorite = true,
                        onClick = { vm.playTrack(track, favList) },
                        onFavorite = { vm.toggleFavorite(track) },
                        onAdd = { vm.openPlaylistPicker(track) },
                    )
                }
            }
        }

        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun EmptyHint(text: String) {
    Text(
        text,
        fontSize = 15.sp,
        lineHeight = 23.sp,
        color = FnColor.Fg3,
        modifier = Modifier.padding(vertical = 18.dp),
    )
}

@Composable
private fun SectionTitle(title: String, action: String?, onClick: (() -> Unit)? = null) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            title,
            fontSize = 23.sp,
            lineHeight = 31.sp,
            fontWeight = FontWeight.W700,
            color = FnColor.Fg,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (action != null) {
            Row(
                Modifier
                    .clip(FnShape.Full)
                    .clickable(
                        interactionSource = null,
                        indication = null,
                    ) { onClick?.invoke() }
                    .padding(horizontal = 6.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(action, fontSize = 14.sp, color = FnColor.Fg3)
                Spacer(Modifier.width(5.dp))
                Icon(Icons.Rounded.ArrowForwardIos, null, tint = FnColor.Fg3, modifier = Modifier.size(12.dp))
            }
        }
    }
}

/** 扁统计卡：左文右图，高 92dp */
/**
 * 三宫格卡片：左边标题 + 数量，右边封面。
 * 封面上叠一枚播放键——点播放键 = 播这一整类（全部/最近添加/收藏），点卡片其他地方 = 进列表。
 */
@Composable
private fun StatCard(
    title: String,
    subtitle: String,
    cover: String?,
    palette: Int,
    playLabel: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    onPlay: () -> Unit,
) {
    Row(
        modifier
            .height(92.dp)
            .clip(FnShape.Md)
            .background(FnColor.Card)
            .clickable(onClick = onClick)
            .padding(start = 18.dp, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 17.sp, lineHeight = 24.sp, fontWeight = FontWeight.W600, color = FnColor.Fg)
            Text(
                subtitle,
                fontSize = 13.sp,
                lineHeight = 20.sp,
                color = FnColor.Fg3,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Box(contentAlignment = Alignment.Center) {
            AlbumArt(palette, Modifier.size(58.dp), RoundedCornerShape(10.dp), coverUrl = cover)
            // 整块封面都是播放键的点击区，圆键只做视觉提示；深底 + 白描边在亮封面（白底插画）上也看得清
            Box(
                Modifier
                    .size(58.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(onClick = onPlay),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier
                        .size(32.dp)
                        .clip(FnShape.Full)
                        .background(Color.Black.copy(alpha = 0.34f))
                        .border(1.dp, Color.White.copy(alpha = 0.62f), FnShape.Full),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Rounded.PlayArrow,
                        playLabel,
                        tint = Color.White,
                        modifier = Modifier.size(19.dp),
                    )
                }
            }
        }
    }
}

/** For You：品牌红方卡，英文斜体压阵，右下播放圆 */
@Composable
private fun ForYouCard(track: Track?, playing: Boolean, onPlay: () -> Unit) {
    Box(
        Modifier
            .width(300.dp)
            .height(206.dp)
            .clip(FnShape.Lg)
            .background(Brush.linearGradient(listOf(FnColor.ForYouTop, FnColor.ForYouBottom)))
    ) {
        // 右上出血的小封面，被卡片圆角裁掉一角
        AlbumArt(
            track?.palette ?: 0,
            Modifier
                .align(Alignment.TopEnd)
                .padding(top = 14.dp, end = 14.dp)
                .size(96.dp),
            RoundedCornerShape(10.dp),
            coverUrl = track?.let { OnlineAssets.coverUrl(it) },
        )

        Column(Modifier.fillMaxSize().padding(20.dp)) {
            Text(
                "For You",
                fontSize = 30.sp,
                lineHeight = 36.sp,
                fontWeight = FontWeight.W900,
                fontStyle = FontStyle.Italic,
                color = Color.White,
            )
            Spacer(Modifier.height(2.dp))
            Text("猜你喜欢", fontSize = 14.sp, color = Color.White.copy(alpha = 0.82f))
            Spacer(Modifier.weight(1f))
            Text(
                track?.title ?: "开始收听",
                fontSize = 16.sp,
                lineHeight = 23.sp,
                fontWeight = FontWeight.W600,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        Box(
            Modifier
                .align(Alignment.BottomEnd)
                .padding(18.dp)
                .size(52.dp)
                .clip(FnShape.Full)
                .background(Color.White.copy(alpha = 0.22f))
                .border(1.dp, Color.White.copy(alpha = 0.30f), FnShape.Full)
                .clickable(onClick = onPlay),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                "播放",
                tint = Color.White,
                modifier = Modifier.size(26.dp),
            )
        }
    }
}

/** 新碟：封面铺满、文字压在底部渐隐上，左上角一枚「新碟」 */
@Composable
private fun TrackReleaseCard(track: Track, onClick: () -> Unit) {
    Box(
        Modifier
            .width(300.dp)
            .height(206.dp)
            .clip(FnShape.Lg)
            .background(FnColor.Card)
            .clickable(onClick = onClick)
    ) {
        AlbumArt(track.palette, Modifier.fillMaxSize(), FnShape.Lg, coverUrl = OnlineAssets.coverUrl(track))
        Box(
            Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0.45f to Color.Transparent,
                        1.0f to Color.Black.copy(alpha = 0.78f),
                    )
                )
        )
        GlassPill(Modifier.align(Alignment.TopStart).padding(12.dp).height(26.dp), strong = false) {
            Text(
                "新碟",
                fontSize = 11.sp,
                fontWeight = FontWeight.W700,
                color = Color.White,
                modifier = Modifier.padding(horizontal = 11.dp),
            )
        }
        Column(
            Modifier
                .align(Alignment.BottomStart)
                .padding(start = 16.dp, end = 16.dp, bottom = 16.dp)
        ) {
            Text(
                track.title,
                fontSize = 17.sp,
                lineHeight = 24.sp,
                fontWeight = FontWeight.W700,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                track.artist,
                fontSize = 12.sp,
                lineHeight = 18.sp,
                color = Color.White.copy(alpha = 0.68f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** 歌单窄卡：纯色底 + 文字 + 右下箭头，没有封面 */
@Composable
private fun CoolTile(title: String, subtitle: String, top: Color, bottom: Color, onClick: () -> Unit) {
    Column(
        Modifier
            .width(206.dp)
            .height(206.dp)
            .clip(FnShape.Lg)
            .background(Brush.linearGradient(listOf(top, bottom)))
            .clickable(onClick = onClick)
            .padding(18.dp)
    ) {
        Text(title, fontSize = 18.sp, lineHeight = 25.sp, fontWeight = FontWeight.W700, color = Color.White)
        Spacer(Modifier.height(2.dp))
        Text(subtitle, fontSize = 13.sp, lineHeight = 19.sp, color = Color.White.copy(alpha = 0.72f))
        Spacer(Modifier.weight(1f))
        Box(
            Modifier
                .align(Alignment.End)
                .size(38.dp)
                .clip(FnShape.Full)
                .background(Color.White.copy(alpha = 0.20f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Rounded.ArrowForwardIos, null, tint = Color.White, modifier = Modifier.size(16.dp))
        }
    }
}

/** 歌曲横卡：高 104，左封面右文字，右侧爱心可点收藏 */
@Composable
private fun SongCard(
    track: Track,
    playing: Boolean,
    favorite: Boolean,
    onClick: () -> Unit,
    onFavorite: () -> Unit,
    onAdd: (() -> Unit)? = null,
) {
    Row(
        Modifier
            .width(330.dp)
            .height(104.dp)
            .clip(FnShape.Md)
            .background(FnColor.Card)
            .clickable(
                interactionSource = null,
                indication = null,
                onClick = onClick,
            )
            .padding(start = 12.dp, end = 6.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AlbumArt(track.palette, Modifier.size(80.dp), RoundedCornerShape(10.dp), coverUrl = OnlineAssets.coverUrl(track))
        Spacer(Modifier.width(13.dp))
        Column(Modifier.weight(1f)) {
            Text(
                track.title,
                fontSize = 17.sp,
                lineHeight = 24.sp,
                fontWeight = FontWeight.W600,
                color = if (playing) FnColor.Brand else FnColor.Fg,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                track.artist,
                fontSize = 13.sp,
                lineHeight = 20.sp,
                color = FnColor.Fg3,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                "${track.format} · ${formatTime(track.durationMs)}",
                fontSize = 12.sp,
                lineHeight = 18.sp,
                color = FnColor.Fg3,
            )
        }
        if (onAdd != null) {
            Box(
                Modifier
                    .size(46.dp)
                    .clip(FnShape.Full)
                    .clickable(
                        interactionSource = null,
                        indication = null,
                        onClick = onAdd,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Rounded.Add,
                    contentDescription = "把 ${track.title} 添加到歌单",
                    tint = FnColor.Fg3,
                    modifier = Modifier.size(21.dp),
                )
            }
        }
        Box(
            Modifier
                .size(46.dp)
                .clip(FnShape.Full)
                .clickable(
                    interactionSource = null,
                    indication = null,
                    onClick = onFavorite,
                ),
            contentAlignment = Alignment.Center,
        ) {
            FavoriteIcon(favorite, if (favorite) FnColor.Brand else FnColor.Fg3, 21.dp)
        }
    }
}
