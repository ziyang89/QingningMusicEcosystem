package com.qingning.phonemusic.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.qingning.phonemusic.ui.LibrarySort
import com.qingning.phonemusic.ui.PhoneViewModel
import com.qingning.phonemusic.ui.components.ChipTone
import com.qingning.phonemusic.ui.components.FnChip
import com.qingning.phonemusic.ui.components.GlassPill
import com.qingning.phonemusic.ui.components.PhoneTrackRow
import com.qingning.phonemusic.ui.theme.FnColor

/**
 * 手机端音乐库：顶部分类胶囊（全部歌曲 / 最近添加 / 收藏 / 按歌手…横滑）+ 排序胶囊 + 歌曲列表。
 * 点哪首就从当前列表开始播；「播放全部」把当前这一份列表整份变成播放队列。
 */
@Composable
fun LibraryScreen(vm: PhoneViewModel) {
    val detail = vm.playlistDetail
    if (detail != null) {
        PlaylistDetailPane(vm, detail)
        return
    }
    val tracks = vm.tracks
    val filter = vm.libraryFilter
    val sort = vm.librarySort

    // 歌手分组 + 曲目数排序（VM 缓存，按曲库引用只算一次）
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
        filter == "playlists" -> "歌单"
        filter.startsWith("artist:") -> filter.removePrefix("artist:")
        else -> "全部歌曲"
    }

    Column(Modifier.fillMaxSize()) {
        Column(Modifier.padding(horizontal = 16.dp)) {
            Spacer(Modifier.height(10.dp))
            Text("音乐库", fontSize = 24.sp, lineHeight = 32.sp, fontWeight = FontWeight.W700, color = FnColor.Fg)
            Spacer(Modifier.height(10.dp))

            // 分类胶囊（歌手直接接在后面，横滑）
            LazyRow(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item {
                    LibChip("全部歌曲", filter == "all") { vm.libraryFilter = "all" }
                }
                item {
                    LibChip("最近添加", filter == "recent") { vm.libraryFilter = "recent" }
                }
                item {
                    LibChip("收藏", filter == "fav") { vm.libraryFilter = "fav" }
                }
                item {
                    LibChip("歌单", filter == "playlists") { vm.libraryFilter = "playlists" }
                }
                items(artists, key = { "art-${it.first}" }) { (name, count) ->
                    LibChip("$name · $count", filter == "artist:$name") {
                        vm.libraryFilter = if (filter == "artist:$name") "all" else "artist:$name"
                    }
                }
            }

            Spacer(Modifier.height(12.dp))

        }

        if (filter == "playlists") {
            PlaylistsPane(vm)
            return@Column
        }

        Column(Modifier.padding(horizontal = 16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    title,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.W600,
                    color = FnColor.Fg,
                    maxLines = 1,
                )
                Spacer(Modifier.width(6.dp))
                Text("${shownTracks.size} 首", fontSize = 12.sp, color = FnColor.Fg3)
                Spacer(Modifier.weight(1f))
                if (shownTracks.isNotEmpty()) {
                    GlassPill(Modifier.height(32.dp), strong = false) {
                        Row(
                            Modifier
                                .clickable(interactionSource = null, indication = null) { vm.playAll(shownTracks) }
                                .padding(horizontal = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                Icons.Rounded.PlayArrow,
                                contentDescription = null,
                                tint = FnColor.Mint,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(Modifier.width(3.dp))
                            Text("播放全部", fontSize = 12.5.sp, color = FnColor.Mint)
                        }
                    }
                    Spacer(Modifier.width(8.dp))
                }
                GlassPill(Modifier.height(32.dp), strong = false) {
                    Row(
                        Modifier
                            .clickable(interactionSource = null, indication = null) { vm.cycleLibrarySort() }
                            .padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            Icons.AutoMirrored.Rounded.Sort,
                            contentDescription = null,
                            tint = FnColor.Fg2,
                            modifier = Modifier.size(14.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(sort.label, fontSize = 12.5.sp, color = FnColor.Fg2)
                    }
                }
            }
            Spacer(Modifier.height(4.dp))
        }

        if (shownTracks.isEmpty()) {
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                Text(
                    when {
                        tracks.isEmpty() -> "正在读取曲库…"
                        filter == "fav" -> "还没有收藏 · 点歌曲右侧爱心即可收藏"
                        else -> "这个分类下还没有歌曲"
                    },
                    fontSize = 13.sp,
                    lineHeight = 20.sp,
                    color = FnColor.Fg3,
                )
            }
        } else {
            LazyColumn(
                Modifier.fillMaxWidth().weight(1f),
                contentPadding = PaddingValues(bottom = 20.dp),
            ) {
                itemsIndexed(shownTracks, key = { _, t -> t.id }) { i, track ->
                    val playing = track.id == vm.current.id
                    PhoneTrackRow(
                        track = track,
                        playing = playing,
                        favorite = vm.isFavorite(track.id),
                        onClick = { vm.playTrack(track, shownTracks) },
                        onFavorite = { vm.toggleFavorite(track) },
                        onAdd = { vm.openPlaylistPicker(track) },
                        modifier = Modifier.padding(horizontal = 10.dp),
                        leading = {
                            Text(
                                if (playing) "▶" else "${i + 1}",
                                fontSize = 11.sp,
                                color = if (playing) FnColor.Brand else FnColor.Fg3,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.width(26.dp),
                            )
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun LibChip(label: String, selected: Boolean, onClick: () -> Unit) {
    FnChip(
        text = label,
        tone = if (selected) ChipTone.White else ChipTone.Neutral,
        height = 32.dp,
        fontSize = 12.5.sp,
        selected = selected,
        onClick = onClick,
    )
}
