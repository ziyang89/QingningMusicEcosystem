package com.qingning.hdmusic.ui.screens

import com.qingning.hdmusic.data.OnlineAssets
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Sort
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.qingning.hdmusic.data.model.Track
import com.qingning.hdmusic.ui.HdViewModel
import com.qingning.hdmusic.ui.LibrarySort
import com.qingning.hdmusic.ui.components.AlbumArt
import com.qingning.hdmusic.ui.components.FavoriteIcon
import com.qingning.hdmusic.ui.components.GlassPill
import com.qingning.hdmusic.ui.components.formatTime
import com.qingning.hdmusic.ui.theme.FnColor
import com.qingning.hdmusic.ui.theme.FnShape

/**
 * 音乐库：「全部歌曲 / 最近添加 / 收藏 / 歌单 / 按歌手」。
 * 左侧分类列 + 右侧歌曲列表（歌单分类显示我的歌单网格 / 歌单详情），点哪首就从当前列表开始播。
 * 右上排序胶囊可点：按最近添加 → 歌名 → 歌手 → 时长轮换。
 */
@Composable
fun LibraryScreen(vm: HdViewModel) {
    val tracks = vm.tracks
    val filter = vm.libraryFilter
    val sort = vm.librarySort

    // 歌手分组 + 曲目数排序（VM 缓存，按曲库引用只算一次；搜索页共用同一份）
    val artists = remember(tracks) {
        vm.artistGroups().map { (name, list) -> name to list.size }
    }

    val shownTracks = remember(tracks, vm.favorites, filter, sort) {
        val base = when {
            filter == "fav" -> tracks.filter { it.id in vm.favorites }
            filter == "recent" -> vm.recentLibrary
            filter.startsWith("artist:") -> {
                val name = filter.removePrefix("artist:")
                tracks.filter { it.artist.ifBlank { "未知歌手" } == name }
            }
            else -> tracks
        }
        when (sort) {
            LibrarySort.Recent -> base
            LibrarySort.Title -> base.sortedBy { it.title.lowercase() }
            LibrarySort.Artist -> base.sortedWith(
                compareBy({ it.artist.lowercase() }, { it.title.lowercase() }),
            )
            LibrarySort.Duration -> base.sortedByDescending { it.durationMs }
        }
    }

    val title = when {
        filter == "fav" -> "收藏"
        filter == "recent" -> "最近添加"
        filter.startsWith("artist:") -> filter.removePrefix("artist:")
        else -> "全部歌曲"
    }

    Row(Modifier.fillMaxSize().padding(top = 6.dp)) {

        // 左：分类列。选中用亮玻璃胶囊，未选中只有文字
        Column(Modifier.width(190.dp)) {
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(2.dp),
                contentPadding = PaddingValues(bottom = 24.dp),
            ) {
                item {
                    CategoryRow("全部歌曲", "${tracks.size} 首", filter == "all") {
                        vm.libraryFilter = "all"
                    }
                }
                item {
                    CategoryRow(
                        "最近添加",
                        "${vm.recentLibrary.size} 首",
                        filter == "recent",
                    ) {
                        vm.libraryFilter = "recent"
                    }
                }
                item {
                    CategoryRow("收藏", "${vm.favorites.size} 首", filter == "fav") {
                        vm.libraryFilter = "fav"
                    }
                }
                item {
                    CategoryRow("歌单", "${vm.playlists.size} 个", filter == "playlists") {
                        vm.libraryFilter = "playlists"
                    }
                }
                item {
                    Text(
                        "按歌手",
                        fontSize = 13.sp,
                        lineHeight = 20.sp,
                        fontWeight = FontWeight.W600,
                        color = FnColor.Fg3,
                        modifier = Modifier.padding(start = 16.dp, top = 14.dp, bottom = 6.dp),
                    )
                }
                items(artists, key = { it.first }) { (name, count) ->
                    CategoryRow(name, "$count 首", filter == "artist:$name") {
                        vm.libraryFilter = "artist:$name"
                    }
                }
            }
        }

        Spacer(Modifier.width(24.dp))

        // 右：歌曲列表 / 歌单
        Column(Modifier.weight(1f)) {
            if (filter == "playlists") {
                val detail = vm.playlistDetail
                if (detail != null) PlaylistDetailPane(vm, detail) else PlaylistsPane(vm)
            } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    title,
                    fontSize = 24.sp,
                    lineHeight = 32.sp,
                    fontWeight = FontWeight.W700,
                    color = FnColor.Fg,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.width(10.dp))
                Text("${shownTracks.size} 首", fontSize = 13.sp, color = FnColor.Fg3)
                Spacer(Modifier.weight(1f))
                // 播放全部：把「当前这一份列表」整份变成播放队列（受分类 + 排序影响，点了就是从第一首开始）
                if (shownTracks.isNotEmpty()) {
                    GlassPill(Modifier.height(42.dp), strong = false) {
                        Row(
                            Modifier
                                .clickable(interactionSource = null, indication = null) {
                                    vm.playAll(shownTracks)
                                }
                                .padding(horizontal = 16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                Icons.Rounded.PlayArrow,
                                null,
                                tint = FnColor.Mint,
                                modifier = Modifier.size(19.dp),
                            )
                            Spacer(Modifier.width(7.dp))
                            Text("播放全部", fontSize = 14.sp, color = FnColor.Mint)
                        }
                    }
                    Spacer(Modifier.width(10.dp))
                }
                GlassPill(Modifier.height(42.dp), strong = false) {
                    Row(
                        Modifier
                            .clickable(interactionSource = null, indication = null, onClick = vm::cycleLibrarySort)
                            .padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Rounded.Sort, null, tint = FnColor.Fg2, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(7.dp))
                        Text(sort.label, fontSize = 14.sp, color = FnColor.Fg2)
                    }
                }
            }
            Spacer(Modifier.height(12.dp))

            if (shownTracks.isEmpty()) {
                Text(
                    when {
                        tracks.isEmpty() -> "正在读取曲库…"
                        filter == "fav" -> "还没有收藏 · 点歌曲右侧爱心即可收藏"
                        else -> "这个分类下还没有歌曲"
                    },
                    fontSize = 15.sp,
                    lineHeight = 23.sp,
                    color = FnColor.Fg3,
                    modifier = Modifier.padding(vertical = 18.dp),
                )
            } else {
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                    contentPadding = PaddingValues(bottom = 24.dp),
                ) {
                    itemsIndexed(shownTracks, key = { _, t -> t.id }) { i, track ->
                        TrackRow(
                            index = i,
                            track = track,
                            playing = track.id == vm.current.id,
                            favorite = vm.isFavorite(track.id),
                            onClick = { vm.playTrack(track, shownTracks) },
                            onFavorite = { vm.toggleFavorite(track) },
                            onAdd = { vm.openPlaylistPicker(track) },
                        )
                    }
                }
            }
            }
        }
    }
}

@Composable
private fun CategoryRow(label: String, count: String, selected: Boolean, onClick: () -> Unit) {
    if (selected) {
        GlassPill(Modifier.fillMaxWidth().height(48.dp), strong = true) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    label,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.W700,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(count, fontSize = 12.sp, color = Color.White.copy(alpha = 0.66f))
            }
        }
    } else {
        Row(
            Modifier
                .fillMaxWidth()
                .height(46.dp)
                .clip(FnShape.Full)
                .clickable(interactionSource = null, indication = null, onClick = onClick)
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                label,
                fontSize = 15.sp,
                fontWeight = FontWeight.W500,
                color = FnColor.Fg2,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(count, fontSize = 12.sp, color = FnColor.Fg3)
        }
    }
}

@Composable
private fun TrackRow(
    index: Int,
    track: Track,
    playing: Boolean,
    favorite: Boolean,
    onClick: () -> Unit,
    onFavorite: () -> Unit,
    onAdd: (() -> Unit)? = null,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .height(72.dp)
            .clip(FnShape.Md)
            // 当前曲目用一条淡玻璃条标出来，不用整行实心色块
            .background(if (playing) Color.White.copy(alpha = 0.085f) else Color.Transparent)
            .clickable(interactionSource = null, indication = null, onClick = onClick)
            .padding(start = 10.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            if (playing) "▶" else "${index + 1}",
            fontSize = 13.sp,
            color = if (playing) Color.White else FnColor.Fg3,
            modifier = Modifier.width(34.dp),
        )
        AlbumArt(track.palette, Modifier.size(52.dp), RoundedCornerShape(12.dp), coverUrl = OnlineAssets.coverUrl(track))
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                track.title,
                fontSize = 17.sp,
                lineHeight = 24.sp,
                fontWeight = if (playing) FontWeight.W700 else FontWeight.W500,
                color = if (playing) Color.White else FnColor.Fg,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                "${track.artist} · ${track.format}",
                fontSize = 12.sp,
                lineHeight = 18.sp,
                color = FnColor.Fg3,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(formatTime(track.durationMs), fontSize = 13.sp, color = FnColor.Fg3)
        Spacer(Modifier.width(4.dp))
        if (onAdd != null) {
            Box(
                Modifier
                    .size(48.dp)
                    .clip(FnShape.Full)
                    .clickable(interactionSource = null, indication = null, onClick = onAdd),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Rounded.Add,
                    contentDescription = "把 ${track.title} 添加到歌单",
                    tint = FnColor.Fg3,
                    modifier = Modifier.size(22.dp),
                )
            }
        }
        Box(
            Modifier
                .size(48.dp)
                .clip(FnShape.Full)
                .clickable(interactionSource = null, indication = null, onClick = onFavorite),
            contentAlignment = Alignment.Center,
        ) {
            FavoriteIcon(favorite, if (favorite) FnColor.Brand else FnColor.Fg3)
        }
    }
}
