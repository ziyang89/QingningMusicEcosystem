package com.qingning.hdmusic.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.text.BasicTextField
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.qingning.eco.client.Playlist
import com.qingning.eco.client.PlaylistDetail
import com.qingning.hdmusic.data.OnlineAssets
import com.qingning.hdmusic.data.model.Track
import com.qingning.hdmusic.ui.HdViewModel
import com.qingning.hdmusic.ui.theme.FnColor
import com.qingning.hdmusic.ui.theme.FnShape
import kotlinx.coroutines.delay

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

/** 平板端弹窗外壳：深色卡片 + 方向性描边（与修改密码弹窗同款视觉） */
@Composable
private fun HdDialogCard(width: Int, content: @Composable () -> Unit) {
    Box(
        Modifier.padding(horizontal = 24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier
                .width(width.dp)
                .clip(FnShape.Xl)
                .background(Color(0xFF17131A))
                .background(Glass.Fill)
                .background(Glass.TopSheen)
                .border(1.dp, Glass.Stroke, FnShape.Xl)
                .padding(horizontal = 28.dp, vertical = 24.dp),
        ) {
            content()
        }
    }
}

/** 确认弹窗（删除歌单等） */
@Composable
fun HdConfirmDialog(
    title: String,
    text: String,
    confirmText: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        HdDialogCard(520) {
            Text(title, fontSize = 22.sp, fontWeight = FontWeight.W700, color = FnColor.Fg)
            Spacer(Modifier.height(10.dp))
            Text(text, fontSize = 15.sp, lineHeight = 24.sp, color = FnColor.Fg2)
            Spacer(Modifier.height(20.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                FnChip(
                    "取消",
                    modifier = Modifier.weight(1f),
                    tone = ChipTone.White,
                    height = 46.dp,
                    fontSize = 15.sp,
                    onClick = onDismiss,
                )
                FnChip(
                    confirmText,
                    modifier = Modifier.weight(1f),
                    tone = ChipTone.Brand,
                    height = 46.dp,
                    fontSize = 15.sp,
                    onClick = onConfirm,
                )
            }
        }
    }
}

/**
 * 单输入框弹窗（新建歌单等）：进入自动聚焦、输入即时校验长度、确认可异步失败（错误显示在提示行）。
 * [onSubmit] 收到 (输入内容, done)；done(true, _) 关闭弹窗，done(false, 错误信息) 留在弹窗里显示错误。
 */
@Composable
fun HdInputDialog(
    title: String,
    lead: String? = null,
    placeholder: String,
    hint: String = "",
    initialValue: String = "",
    minLen: Int = 1,
    maxLen: Int = 60,
    confirmText: String = "确定",
    onSubmit: (String, (Boolean, String) -> Unit) -> Unit,
    onDismiss: () -> Unit,
) {
    var value by remember { mutableStateOf(initialValue) }
    var busy by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    val n = value.trim().length
    val canOk = n in minLen..maxLen && !busy

    LaunchedEffect(Unit) {
        delay(160)
        runCatching { focus.requestFocus() }
    }

    val hintText = when {
        err.isNotBlank() -> err
        n == 0 -> hint
        n < minLen -> "至少 $minLen 个字符，还差 ${minLen - n} 个"
        n > maxLen -> "最多 $maxLen 个字符"
        else -> hint
    }
    val hintBad = err.isNotBlank() || n > maxLen || (n in 1 until minLen)

    val submit = {
        if (canOk) {
            busy = true
            err = ""
            onSubmit(value.trim()) { ok, msg ->
                busy = false
                if (ok) onDismiss() else err = msg.ifBlank { "操作失败，请重试" }
            }
        }
    }

    Dialog(
        onDismissRequest = { if (!busy) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        HdDialogCard(520) {
            Text(title, fontSize = 22.sp, fontWeight = FontWeight.W700, color = FnColor.Fg)
            if (lead != null) {
                Spacer(Modifier.height(8.dp))
                Text(lead, fontSize = 14.sp, lineHeight = 21.sp, color = FnColor.Fg2)
            }
            Spacer(Modifier.height(16.dp))
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(54.dp)
                    .clip(FnShape.Lg)
                    .background(Glass.FillStrong)
                    .background(Glass.TopSheen)
                    .border(1.dp, Glass.StrokePill, FnShape.Lg)
                    .padding(horizontal = 18.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.weight(1f)) {
                    if (value.isEmpty()) {
                        Text(placeholder, fontSize = 16.sp, color = FnColor.Fg3, maxLines = 1)
                    }
                    BasicTextField(
                        value = value,
                        onValueChange = { if (it.length <= maxLen + 20) { value = it; err = "" } },
                        singleLine = true,
                        textStyle = TextStyle(color = FnColor.Fg, fontSize = 16.sp, fontWeight = FontWeight.W500),
                        cursorBrush = SolidColor(FnColor.Brand),
                        modifier = Modifier.fillMaxWidth().focusRequester(focus),
                    )
                }
            }
            if (hintText.isNotBlank()) {
                Spacer(Modifier.height(10.dp))
                Text(
                    hintText,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    color = if (hintBad) FnColor.Alarm else FnColor.Fg3,
                )
            }
            Spacer(Modifier.height(20.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                FnChip(
                    "取消",
                    modifier = Modifier.weight(1f),
                    tone = ChipTone.White,
                    height = 46.dp,
                    fontSize = 15.sp,
                    onClick = { if (!busy) onDismiss() },
                )
                FnChip(
                    if (busy) "处理中…" else confirmText,
                    modifier = Modifier.weight(1f),
                    tone = if (canOk) ChipTone.Brand else ChipTone.Neutral,
                    height = 46.dp,
                    fontSize = 15.sp,
                    onClick = if (canOk) submit else null,
                )
            }
        }
    }
}

/**
 * 「添加到歌单」弹窗（歌曲行点「＋」打开）：
 * 列出我的歌单（点即添加并关闭）；底部「新建歌单并添加」（输入名称 → 创建 + 添加）。
 */
@Composable
fun PlaylistPickerDialog(vm: HdViewModel) {
    val track = vm.playlistPickerTrack
    var last by remember { mutableStateOf<Track?>(null) }
    LaunchedEffect(track) {
        if (track != null) last = track
    }
    var showNew by remember { mutableStateOf(false) }
    val t = track ?: last
    if (track == null) return

    Dialog(
        onDismissRequest = { vm.closePlaylistPicker() },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        HdDialogCard(560) {
            if (t != null) {
                Text("添加到歌单", fontSize = 22.sp, fontWeight = FontWeight.W700, color = FnColor.Fg)
                Spacer(Modifier.height(4.dp))
                Text(
                    "${t.title} · ${t.artist}",
                    fontSize = 14.sp,
                    color = FnColor.Fg3,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(14.dp))
                if (vm.playlists.isEmpty()) {
                    Text(
                        "还没有歌单，点下面「新建歌单并添加」创建一个。",
                        fontSize = 15.sp,
                        lineHeight = 23.sp,
                        color = FnColor.Fg3,
                        modifier = Modifier.padding(vertical = 12.dp),
                    )
                } else {
                    LazyColumn(
                        Modifier.fillMaxWidth().heightIn(max = 380.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        items(vm.playlists, key = { it.id }) { p ->
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .height(66.dp)
                                    .clip(FnShape.Md)
                                    .clickable(interactionSource = null, indication = null) {
                                        vm.addToPlaylist(p.id, t) { ok, _ -> if (ok) vm.closePlaylistPicker() }
                                    }
                                    .padding(horizontal = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                PlaylistCover(p, vm.tracks, Modifier.size(50.dp), FnShape.Sm)
                                Spacer(Modifier.width(14.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        p.name,
                                        fontSize = 17.sp,
                                        fontWeight = FontWeight.W600,
                                        color = FnColor.Fg,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text("${p.trackCount} 首", fontSize = 13.sp, color = FnColor.Fg3)
                                }
                                Icon(
                                    Icons.Rounded.Add,
                                    contentDescription = "添加到 ${p.name}",
                                    tint = FnColor.Fg2,
                                    modifier = Modifier.size(24.dp),
                                )
                                Spacer(Modifier.width(10.dp))
                            }
                        }
                    }
                }
                Spacer(Modifier.height(14.dp))
                FnChip(
                    "新建歌单并添加",
                    modifier = Modifier.fillMaxWidth(),
                    tone = ChipTone.White,
                    height = 48.dp,
                    fontSize = 15.sp,
                    onClick = { showNew = true },
                )
            }
        }
    }

    if (showNew && t != null) {
        HdInputDialog(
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
