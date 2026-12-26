package com.qingning.hdmusic.ui.screens

import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.qingning.eco.client.PlaylistDetail
import com.qingning.hdmusic.data.OnlineAssets
import com.qingning.hdmusic.ui.HdViewModel
import com.qingning.hdmusic.ui.components.AlbumArt
import com.qingning.hdmusic.ui.components.ChipTone
import com.qingning.hdmusic.ui.components.FavoriteIcon
import com.qingning.hdmusic.ui.components.FnChip
import com.qingning.hdmusic.ui.components.GlassIcon
import com.qingning.hdmusic.ui.components.GlassPill
import com.qingning.hdmusic.ui.components.HdConfirmDialog
import com.qingning.hdmusic.ui.components.HdInputDialog
import com.qingning.hdmusic.ui.components.PlaylistCover
import com.qingning.hdmusic.ui.components.formatTime
import com.qingning.hdmusic.ui.theme.FnColor
import com.qingning.hdmusic.ui.theme.FnShape

/**
 * 音乐库「歌单」分类：我的歌单网格（封面 = 歌单第一首有封面的歌）+ 新建歌单。
 * 点卡片进入歌单详情（[PlaylistDetailPane]）。
 */
@Composable
fun PlaylistsPane(vm: HdViewModel) {
    var showNew by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { vm.loadPlaylists() }

    Column(Modifier.fillMaxSize()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("我的歌单", fontSize = 24.sp, lineHeight = 32.sp, fontWeight = FontWeight.W700, color = FnColor.Fg)
            Spacer(Modifier.width(10.dp))
            Text("${vm.playlists.size} 个", fontSize = 13.sp, color = FnColor.Fg3)
            Spacer(Modifier.weight(1f))
            GlassPill(Modifier.height(42.dp), strong = false) {
                Row(
                    Modifier
                        .clickable(interactionSource = null, indication = null) { showNew = true }
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Rounded.Add, null, tint = FnColor.Fg, modifier = Modifier.size(19.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("新建歌单", fontSize = 14.sp, color = FnColor.Fg)
                }
            }
        }
        Spacer(Modifier.height(16.dp))

        if (vm.playlists.isEmpty()) {
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                Text(
                    "还没有歌单\n点右上角「新建歌单」，再把喜欢的歌加进来",
                    fontSize = 15.sp,
                    lineHeight = 24.sp,
                    color = FnColor.Fg3,
                    textAlign = TextAlign.Center,
                )
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 168.dp),
                modifier = Modifier.fillMaxWidth().weight(1f),
                contentPadding = PaddingValues(bottom = 24.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                gridItems(vm.playlists, key = { it.id }) { p ->
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clickable(interactionSource = null, indication = null) { vm.openPlaylist(p.id) },
                    ) {
                        PlaylistCover(p, vm.tracks, Modifier.fillMaxWidth().aspectRatio(1f), FnShape.Lg)
                        Spacer(Modifier.height(8.dp))
                        Text(
                            p.name,
                            fontSize = 17.sp,
                            lineHeight = 23.sp,
                            fontWeight = FontWeight.W600,
                            color = FnColor.Fg,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            "${p.trackCount} 首" + (if (p.description.isNotBlank()) " · ${p.description}" else ""),
                            fontSize = 13.sp,
                            lineHeight = 18.sp,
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
        HdInputDialog(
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
 * 歌单详情（音乐库右侧整页）：返回 + 封面/名称/曲目数/总时长 + 播放全部 / 删除歌单 + 曲目列表（右侧 × 移出歌单）。
 */
@Composable
fun PlaylistDetailPane(vm: HdViewModel, d: PlaylistDetail) {
    var showDel by remember { mutableStateOf(false) }
    var showRename by remember { mutableStateOf(false) }
    var reorder by remember { mutableStateOf(false) }
    val tracks = d.tracks
    val totalMs = remember(tracks) { tracks.sumOf { it.durationMs.coerceAtLeast(0L) } }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item(key = "head") {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    GlassIcon(onClick = { vm.closePlaylist() }, size = 48.dp) {
                        Icon(
                            Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "返回歌单列表",
                            tint = FnColor.Fg,
                            modifier = Modifier.size(24.dp),
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Text("歌单", fontSize = 17.sp, fontWeight = FontWeight.W600, color = FnColor.Fg2)
                }
                Spacer(Modifier.height(18.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    PlaylistCover(d, vm.tracks, Modifier.size(168.dp), FnShape.Lg)
                    Spacer(Modifier.width(24.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            d.name,
                            fontSize = 30.sp,
                            lineHeight = 38.sp,
                            fontWeight = FontWeight.W700,
                            color = FnColor.Fg,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            listOfNotNull(
                                "${tracks.size} 首",
                                if (totalMs > 0) formatTime(totalMs) else null,
                                d.description.takeIf { it.isNotBlank() },
                            ).joinToString(" · "),
                            fontSize = 14.sp,
                            lineHeight = 21.sp,
                            color = FnColor.Fg3,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(16.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            FnChip(
                                "播放全部",
                                modifier = Modifier.weight(1f),
                                tone = if (tracks.isEmpty()) ChipTone.Neutral else ChipTone.Brand,
                                height = 48.dp,
                                fontSize = 15.sp,
                                onClick = if (tracks.isEmpty()) null else ({ vm.playPlaylist() }),
                            )
                            FnChip(
                                "改名",
                                modifier = Modifier.weight(1f),
                                tone = ChipTone.White,
                                height = 48.dp,
                                fontSize = 15.sp,
                                onClick = { showRename = true },
                            )
                            FnChip(
                                if (vm.playlistBusy) "处理中…" else "删除歌单",
                                modifier = Modifier.weight(1f),
                                tone = ChipTone.White,
                                height = 48.dp,
                                fontSize = 15.sp,
                                onClick = { showDel = true },
                            )
                        }
                    }
                }
                Spacer(Modifier.height(22.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("曲目", fontSize = 20.sp, lineHeight = 28.sp, fontWeight = FontWeight.W700, color = FnColor.Fg)
                    Spacer(Modifier.width(10.dp))
                    Text(
                        "${tracks.size} 首 · " + if (reorder) "点 ↑ ↓ 调整顺序" else "点右侧 × 移出歌单",
                        fontSize = 13.sp,
                        color = FnColor.Fg3,
                        modifier = Modifier.weight(1f),
                    )
                    if (tracks.size > 1) {
                        FnChip(
                            if (reorder) "完成排序" else "调整顺序",
                            tone = if (reorder) ChipTone.Brand else ChipTone.Neutral,
                            height = 36.dp,
                            fontSize = 13.sp,
                            selected = reorder,
                            onClick = { reorder = !reorder },
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
            }
        }
        if (tracks.isEmpty()) {
            item(key = "empty") {
                Text(
                    "歌单还是空的 · 在歌曲列表点「＋」把歌曲加进来",
                    fontSize = 15.sp,
                    lineHeight = 23.sp,
                    color = FnColor.Fg3,
                    modifier = Modifier.padding(vertical = 18.dp),
                )
            }
        } else {
            itemsIndexed(tracks, key = { _, t -> t.id }) { i, t ->
                val playing = t.id == vm.current.id
                Row(
                    Modifier
                        .fillMaxWidth()
                        .height(72.dp)
                        .clip(FnShape.Md)
                        .background(if (playing) Color.White.copy(alpha = 0.085f) else Color.Transparent)
                        .clickable(interactionSource = null, indication = null) { vm.playTrack(t, tracks) }
                        .padding(start = 10.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        if (playing) "▶" else "${i + 1}",
                        fontSize = 13.sp,
                        color = if (playing) Color.White else FnColor.Fg3,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.width(34.dp),
                    )
                    AlbumArt(t.palette, Modifier.size(52.dp), RoundedCornerShape(12.dp), coverUrl = OnlineAssets.coverUrl(t))
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            t.title,
                            fontSize = 17.sp,
                            lineHeight = 24.sp,
                            fontWeight = if (playing) FontWeight.W700 else FontWeight.W500,
                            color = if (playing) Color.White else FnColor.Fg,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            "${t.artist} · ${t.format}",
                            fontSize = 12.sp,
                            lineHeight = 18.sp,
                            color = FnColor.Fg3,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Text(formatTime(t.durationMs), fontSize = 13.sp, color = FnColor.Fg3)
                    Spacer(Modifier.width(4.dp))
                    if (reorder) {
                        val canUp = i > 0
                        val canDown = i < tracks.lastIndex
                        Box(
                            Modifier
                                .size(44.dp)
                                .clip(FnShape.Full)
                                .clickable(enabled = canUp, interactionSource = null, indication = null) { vm.movePlaylistTrack(i, -1) },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                Icons.Rounded.KeyboardArrowUp,
                                contentDescription = "把 ${t.title} 上移",
                                tint = if (canUp) FnColor.Fg2 else FnColor.Fg3.copy(alpha = 0.35f),
                                modifier = Modifier.size(28.dp),
                            )
                        }
                        Box(
                            Modifier
                                .size(44.dp)
                                .clip(FnShape.Full)
                                .clickable(enabled = canDown, interactionSource = null, indication = null) { vm.movePlaylistTrack(i, 1) },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                Icons.Rounded.KeyboardArrowDown,
                                contentDescription = "把 ${t.title} 下移",
                                tint = if (canDown) FnColor.Fg2 else FnColor.Fg3.copy(alpha = 0.35f),
                                modifier = Modifier.size(28.dp),
                            )
                        }
                    }
                    Box(
                        Modifier
                            .size(48.dp)
                            .clip(FnShape.Full)
                            .clickable(interactionSource = null, indication = null) { vm.removeFromPlaylist(t.id) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Rounded.Close,
                            contentDescription = "把 ${t.title} 移出歌单",
                            tint = FnColor.Fg3,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                    Box(
                        Modifier
                            .size(48.dp)
                            .clip(FnShape.Full)
                            .clickable(interactionSource = null, indication = null) { vm.toggleFavorite(t) },
                        contentAlignment = Alignment.Center,
                    ) {
                        val fav = vm.isFavorite(t.id)
                        FavoriteIcon(fav, if (fav) FnColor.Brand else FnColor.Fg3)
                    }
                }
            }
        }
    }

    if (showRename) {
        HdInputDialog(
            title = "修改歌单名称",
            lead = "给「${d.name}」起个新名字（最多 60 个字符）。",
            placeholder = "歌单名称（最多 60 个字符）",
            hint = "1–60 个字符",
            initialValue = d.name,
            confirmText = "保存",
            onSubmit = { name, done ->
                vm.renamePlaylist(name) { ok, msg ->
                    if (ok) vm.toast("已改名为「$msg」")
                    done(ok, msg)
                }
            },
            onDismiss = { showRename = false },
        )
    }

    if (showDel) {
        HdConfirmDialog(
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
