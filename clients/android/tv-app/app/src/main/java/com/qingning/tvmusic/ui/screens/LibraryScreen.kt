package com.qingning.tvmusic.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Sort
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.qingning.tvmusic.ui.LibrarySort
import com.qingning.tvmusic.ui.TvPillButton
import com.qingning.tvmusic.ui.TvTrackRow
import com.qingning.tvmusic.ui.TvViewModel
import com.qingning.tvmusic.ui.theme.FnColor
import com.qingning.tvmusic.ui.theme.FnShape
import com.qingning.tvmusic.ui.tvInteractive
import kotlinx.coroutines.delay

/** 电视音乐库：左侧分类（全部/最近/收藏/按歌手）+ 右侧歌曲列表，支持播放全部与排序 */
@Composable
fun LibraryScreen(vm: TvViewModel, refocusTick: Int = 0, autoFocus: Boolean = true) {
    val tracks = vm.tracks
    val filter = vm.libraryFilter
    val sort = vm.librarySort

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

    val firstFocus = remember { FocusRequester() }
    // 从侧栏点「音乐库」进入时 autoFocus=false：焦点留在侧栏图标上（方便继续上下切换栏目），按右键再进内容区
    LaunchedEffect(Unit) {
        if (autoFocus) {
            delay(180)
            runCatching { firstFocus.requestFocus() }
        }
    }
    LaunchedEffect(refocusTick) {
        if (refocusTick > 0) {
            delay(120)
            runCatching { firstFocus.requestFocus() }
        }
    }

    Row(Modifier.fillMaxSize()) {
        // 左侧分类列
        LazyColumn(
            Modifier.width(196.dp).fillMaxHeight(),
            verticalArrangement = Arrangement.spacedBy(4.dp),
            contentPadding = PaddingValues(bottom = 30.dp),
        ) {
            item(key = "cat-all") {
                CategoryRow("全部歌曲", "${tracks.size} 首", filter == "all") { vm.libraryFilter = "all" }
            }
            item(key = "cat-recent") {
                CategoryRow("最近添加", "${vm.recentLibrary.size} 首", filter == "recent") {
                    vm.libraryFilter = "recent"
                }
            }
            item(key = "cat-fav") {
                CategoryRow("收藏", "${vm.favorites.size} 首", filter == "fav") {
                    vm.libraryFilter = "fav"
                }
            }
            item(key = "cat-artist-title") {
                Text(
                    "按歌手",
                    fontSize = 13.sp,
                    lineHeight = 20.sp,
                    fontWeight = FontWeight.W600,
                    color = FnColor.Fg3,
                    modifier = Modifier.padding(start = 16.dp, top = 12.dp, bottom = 4.dp),
                )
            }
            items(artists, key = { it.first }) { (name, count) ->
                CategoryRow(name, "$count 首", filter == "artist:$name") {
                    vm.libraryFilter = "artist:$name"
                }
            }
        }

        Spacer(Modifier.width(22.dp))

        // 右侧歌曲列表
        Column(Modifier.weight(1f).fillMaxHeight()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    title,
                    fontSize = 31.sp,
                    lineHeight = 38.sp,
                    fontWeight = FontWeight.W800,
                    color = FnColor.Fg,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.width(10.dp))
                Text("${shownTracks.size} 首", fontSize = 14.sp, color = FnColor.Fg3, modifier = Modifier.padding(top = 6.dp))
                Spacer(Modifier.weight(1f))
                if (shownTracks.isNotEmpty()) {
                    TvPillButton(
                        text = "播放全部",
                        icon = Icons.Rounded.PlayArrow,
                        primary = true,
                        height = 42.dp,
                        fontSize = 15,
                        padH = 18.dp,
                        onClick = { vm.playAll(shownTracks) },
                    )
                    Spacer(Modifier.width(10.dp))
                }
                TvPillButton(
                    text = sort.label,
                    icon = Icons.Rounded.Sort,
                    height = 42.dp,
                    fontSize = 15,
                    padH = 18.dp,
                    onClick = vm::cycleLibrarySort,
                )
            }
            Spacer(Modifier.height(12.dp))

            if (shownTracks.isEmpty()) {
                Text(
                    when {
                        tracks.isEmpty() -> "正在读取曲库…"
                        filter == "fav" -> "还没有收藏 · 在播放页按爱心即可收藏"
                        else -> "这个分类下还没有歌曲"
                    },
                    fontSize = 16.sp,
                    lineHeight = 24.sp,
                    color = FnColor.Fg3,
                    modifier = Modifier.padding(vertical = 18.dp),
                )
            } else {
                LazyColumn(
                    Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                    contentPadding = PaddingValues(bottom = 30.dp),
                ) {
                    itemsIndexed(shownTracks, key = { _, t -> t.id }) { i, track ->
                        TvTrackRow(
                            index = i,
                            track = track,
                            playing = track.id == vm.current.id,
                            favorite = vm.isFavorite(track.id),
                            onClick = { vm.playTrack(track, shownTracks) },
                            modifier = if (i == 0) Modifier.focusRequester(firstFocus) else Modifier,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CategoryRow(label: String, count: String, selected: Boolean, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    Row(
        Modifier
            .fillMaxWidth()
            .height(48.dp)
            .tvInteractive(interaction, RoundedCornerShape(percent = 50), focusScale = 1.03f, onClick = onClick)
            .background(
                when {
                    selected -> FnColor.Mint.copy(alpha = 0.20f)
                    focused -> Color.White.copy(alpha = 0.12f)
                    else -> Color.Transparent
                },
            )
            .padding(start = 12.dp, end = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 选中态：对勾 + 底色双编码
        if (selected) {
            Icon(Icons.Rounded.Check, null, tint = FnColor.Mint, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
        } else {
            Spacer(Modifier.width(24.dp))
        }
        Text(
            label,
            fontSize = 15.5.sp,
            fontWeight = if (selected) FontWeight.W700 else FontWeight.W500,
            color = if (selected || focused) Color.White else FnColor.Fg2,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Text(
            count,
            fontSize = 12.sp,
            color = if (selected) FnColor.Mint else FnColor.Fg3,
        )
    }
}
