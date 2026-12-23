package com.qingning.phonemusic.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.qingning.eco.client.PlaylistDetail
import com.qingning.phonemusic.ui.PhoneViewModel
import com.qingning.phonemusic.ui.components.ChipTone
import com.qingning.phonemusic.ui.components.FnChip
import com.qingning.phonemusic.ui.components.GlassIcon
import com.qingning.phonemusic.ui.components.GlassPill
import com.qingning.phonemusic.ui.components.PhoneConfirmDialog
import com.qingning.phonemusic.ui.components.PhoneInputDialog
import com.qingning.phonemusic.ui.components.PhoneTrackRow
import com.qingning.phonemusic.ui.components.PlaylistCover
import com.qingning.phonemusic.ui.components.formatTime
import com.qingning.phonemusic.ui.theme.FnColor
import com.qingning.phonemusic.ui.theme.FnShape

/**
 * 音乐库「歌单」分类：我的歌单网格（两列，封面 = 歌单第一首有封面的歌）+ 新建歌单。
 * 点卡片进入歌单详情（[PlaylistDetailPane]）。
 */
@Composable
fun PlaylistsPane(vm: PhoneViewModel) {
    var showNew by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { vm.loadPlaylists() }

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("我的歌单", fontSize = 15.sp, fontWeight = FontWeight.W600, color = FnColor.Fg)
            Spacer(Modifier.width(6.dp))
            Text("${vm.playlists.size} 个", fontSize = 12.sp, color = FnColor.Fg3)
            Spacer(Modifier.weight(1f))
            GlassPill(Modifier.height(32.dp), strong = false) {
                Row(
                    Modifier
                        .clickable(interactionSource = null, indication = null) { showNew = true }
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        Icons.Rounded.Add,
                        contentDescription = null,
                        tint = FnColor.Fg,
                        modifier = Modifier.size(15.dp),
                    )
                    Spacer(Modifier.width(3.dp))
                    Text("新建歌单", fontSize = 12.5.sp, color = FnColor.Fg)
                }
            }
        }
        Spacer(Modifier.height(10.dp))

        if (vm.playlists.isEmpty()) {
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                Text(
                    "还没有歌单\n点右上角「新建歌单」，再把喜欢的歌加进来",
                    fontSize = 13.sp,
                    lineHeight = 20.sp,
                    color = FnColor.Fg3,
                    textAlign = TextAlign.Center,
                )
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                modifier = Modifier.fillMaxWidth().weight(1f),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                gridItems(vm.playlists, key = { it.id }) { p ->
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clickable(interactionSource = null, indication = null) { vm.openPlaylist(p.id) },
                    ) {
                        PlaylistCover(p, vm.tracks, Modifier.fillMaxWidth().aspectRatio(1f), FnShape.Lg)
                        Spacer(Modifier.height(7.dp))
                        Text(
                            p.name,
                            fontSize = 14.sp,
                            lineHeight = 19.sp,
                            fontWeight = FontWeight.W600,
                            color = FnColor.Fg,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            "${p.trackCount} 首" + (if (p.description.isNotBlank()) " · ${p.description}" else ""),
                            fontSize = 11.sp,
                            lineHeight = 15.sp,
                            color = FnColor.Fg3,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }

    if (showNew) {
        PhoneInputDialog(
            title = "新建歌单",
            lead = "给歌单起个名字，之后可以随时把喜欢的歌加进来。",
            placeholder = "歌单名称（最多 60 个字符）",
            hint = "1–60 个字符",
            confirmText = "创建歌单",
            onSubmit = { name, done ->
                vm.createPlaylist(name) { ok, msg ->
                    if (ok) showNew = false
                    done(ok, msg)
                }
            },
            onDismiss = { showNew = false },
        )
    }
}

/**
 * 歌单详情（音乐库内整页）：返回 + 封面/名称/曲目数/总时长 + 播放全部 / 删除歌单 + 曲目列表（右侧 × 移出歌单）。
 */
@Composable
fun PlaylistDetailPane(vm: PhoneViewModel, d: PlaylistDetail) {
    var showDel by remember { mutableStateOf(false) }
    val tracks = d.tracks
    val totalMs = remember(tracks) { tracks.sumOf { it.durationMs.coerceAtLeast(0L) } }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item(key = "head") {
            Column(Modifier.padding(horizontal = 16.dp)) {
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    GlassIcon(onClick = { vm.closePlaylist() }, size = 38.dp) {
                        Icon(
                            Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "返回歌单列表",
                            tint = FnColor.Fg,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    Text("歌单", fontSize = 15.sp, fontWeight = FontWeight.W600, color = FnColor.Fg2)
                }
                Spacer(Modifier.height(14.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    PlaylistCover(d, vm.tracks, Modifier.size(112.dp), FnShape.Lg)
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            d.name,
                            fontSize = 22.sp,
                            lineHeight = 29.sp,
                            fontWeight = FontWeight.W700,
                            color = FnColor.Fg,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            listOfNotNull(
                                "${tracks.size} 首",
                                if (totalMs > 0) formatTime(totalMs) else null,
                                d.description.takeIf { it.isNotBlank() },
                            ).joinToString(" · "),
                            fontSize = 11.5.sp,
                            lineHeight = 16.sp,
                            color = FnColor.Fg3,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    FnChip(
                        "播放全部",
                        modifier = Modifier.weight(1f),
                        tone = if (tracks.isEmpty()) ChipTone.Neutral else ChipTone.Brand,
                        height = 42.dp,
                        fontSize = 13.5.sp,
                        onClick = if (tracks.isEmpty()) null else ({ vm.playPlaylist() }),
                    )
                    FnChip(
                        if (vm.playlistBusy) "处理中…" else "删除歌单",
                        modifier = Modifier.weight(1f),
                        tone = ChipTone.White,
                        height = 42.dp,
                        fontSize = 13.5.sp,
                        onClick = { showDel = true },
                    )
                }
                Spacer(Modifier.height(16.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("曲目", fontSize = 15.sp, fontWeight = FontWeight.W600, color = FnColor.Fg)
                    Spacer(Modifier.width(6.dp))
                    Text("${tracks.size} 首 · 点右侧 × 移出歌单", fontSize = 11.5.sp, color = FnColor.Fg3)
                }
                Spacer(Modifier.height(4.dp))
            }
        }
        if (tracks.isEmpty()) {
            item(key = "empty") {
                Text(
                    "歌单还是空的 · 在歌曲列表点「＋」把歌曲加进来",
                    fontSize = 13.sp,
                    lineHeight = 20.sp,
                    color = FnColor.Fg3,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 18.dp),
                )
            }
        } else {
            itemsIndexed(tracks, key = { _, t -> t.id }) { i, t ->
                val playing = t.id == vm.current.id
                PhoneTrackRow(
                    track = t,
                    playing = playing,
                    favorite = vm.isFavorite(t.id),
                    onClick = { vm.playTrack(t, tracks) },
                    onFavorite = { vm.toggleFavorite(t) },
                    onRemove = { vm.removeFromPlaylist(t.id) },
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

    if (showDel) {
        PhoneConfirmDialog(
            title = "删除这个歌单？",
            text = "歌单「${d.name}」删除后无法恢复；曲库里的歌曲不受影响。",
            confirmText = "删除歌单",
            onConfirm = {
                showDel = false
                vm.deletePlaylist(d.id)
            },
            onDismiss = { showDel = false },
        )
    }
}
