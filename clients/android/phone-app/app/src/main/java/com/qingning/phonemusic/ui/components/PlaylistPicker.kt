package com.qingning.phonemusic.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.qingning.eco.client.Playlist
import com.qingning.eco.client.PlaylistDetail
import com.qingning.phonemusic.data.OnlineAssets
import com.qingning.phonemusic.data.model.Track
import com.qingning.phonemusic.ui.PhoneViewModel
import com.qingning.phonemusic.ui.theme.FnColor
import com.qingning.phonemusic.ui.theme.FnShape

/** 歌单封面：优先服务端封面，其次封面对应曲目在本地曲库里的封面，都没有就用占位渐变 */
@Composable
fun PlaylistCover(
    coverTrackId: String?,
    coverUri: String?,
    key: String,
    tracks: List<Track>,
    modifier: Modifier = Modifier,
    shape: Shape = FnShape.Lg,
) {
    val t = remember(coverTrackId, tracks) {
        if (coverTrackId.isNullOrBlank()) null else tracks.firstOrNull { it.id == coverTrackId }
    }
    val url = coverUri?.takeIf { it.isNotBlank() } ?: t?.let { OnlineAssets.coverUrl(it) }
    val palette = t?.palette ?: (((key.hashCode() % 8) + 8) % 8)
    AlbumArt(palette, modifier, shape, coverUrl = url)
}

@Composable
fun PlaylistCover(p: Playlist, tracks: List<Track>, modifier: Modifier = Modifier, shape: Shape = FnShape.Lg) {
    PlaylistCover(p.coverTrackId, p.coverUri, p.id, tracks, modifier, shape)
}

@Composable
fun PlaylistCover(d: PlaylistDetail, tracks: List<Track>, modifier: Modifier = Modifier, shape: Shape = FnShape.Lg) {
    PlaylistCover(d.coverTrackId, d.coverUri, d.id, tracks, modifier, shape)
}

/**
 * 「添加到歌单」底部弹层（播放页 / 列表点「＋」打开）：
 * 列出我的歌单（点即添加并关闭）；底部「新建歌单并添加」（输入名称 → 创建 + 添加）。
 */
@Composable
fun PlaylistPickerSheet(vm: PhoneViewModel) {
    val track = vm.playlistPickerTrack
    var last by remember { mutableStateOf<Track?>(null) }
    LaunchedEffect(track) {
        if (track != null) last = track
    }
    var showNew by remember { mutableStateOf(false) }

    PhoneSheet(visible = track != null, onDismiss = { vm.closePlaylistPicker() }) {
        val t = track ?: last
        if (t == null) return@PhoneSheet
        SheetHandle()
        Text("添加到歌单", fontSize = 17.sp, fontWeight = FontWeight.W700, color = FnColor.Fg)
        Spacer(Modifier.height(2.dp))
        Text(
            "${t.title} · ${t.artist}",
            fontSize = 12.sp,
            color = FnColor.Fg3,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(10.dp))
        if (vm.playlists.isEmpty()) {
            Text(
                "还没有歌单，点下面「新建歌单并添加」创建一个。",
                fontSize = 13.sp,
                lineHeight = 19.sp,
                color = FnColor.Fg3,
                modifier = Modifier.padding(vertical = 10.dp),
            )
        } else {
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 300.dp)) {
                items(vm.playlists, key = { it.id }) { p ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .height(58.dp)
                            .clip(FnShape.Md)
                            .clickable(interactionSource = null, indication = null) {
                                vm.addToPlaylist(p.id, t) { ok, _ -> if (ok) vm.closePlaylistPicker() }
                            }
                            .padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        PlaylistCover(p, vm.tracks, Modifier.size(44.dp), FnShape.Sm)
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                p.name,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.W600,
                                color = FnColor.Fg,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text("${p.trackCount} 首", fontSize = 11.sp, color = FnColor.Fg3)
                        }
                        Icon(
                            Icons.Rounded.Add,
                            contentDescription = "添加到 ${p.name}",
                            tint = FnColor.Fg2,
                            modifier = Modifier.size(20.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                    }
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        FnChip(
            "新建歌单并添加",
            modifier = Modifier.fillMaxWidth(),
            tone = ChipTone.White,
            height = 44.dp,
            fontSize = 14.sp,
            onClick = { showNew = true },
        )
        Spacer(Modifier.height(4.dp))
    }

    if (showNew) {
        val t = track ?: last
        if (t != null) {
            PhoneInputDialog(
                title = "新建歌单并添加",
                lead = "新歌单创建后会自动把「${t.title}」加进去。",
                placeholder = "歌单名称（最多 60 个字符）",
                hint = "1–60 个字符",
                confirmText = "创建并添加",
                onSubmit = { name, done ->
                    vm.createPlaylistWithTrack(name, t) { ok, msg ->
                        if (ok) {
                            vm.closePlaylistPicker()
                            showNew = false
                        }
                        done(ok, msg)
                    }
                },
                onDismiss = { showNew = false },
            )
        }
    }
}
