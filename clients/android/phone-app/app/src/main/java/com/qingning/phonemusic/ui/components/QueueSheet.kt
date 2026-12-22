package com.qingning.phonemusic.ui.components

import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.qingning.phonemusic.data.OnlineAssets
import com.qingning.phonemusic.ui.PhoneViewModel
import com.qingning.phonemusic.ui.theme.FnColor
import com.qingning.phonemusic.ui.theme.FnShape

/**
 * 播放队列底部弹层：从播放页 / 主页 / 歌词页点「队列」滑出，点某首从该项播放。
 */
@Composable
fun QueueSheet(vm: PhoneViewModel, visible: Boolean) {
    PhoneSheet(visible = visible, onDismiss = vm::closeOverlay) {
        SheetHandle()
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("播放队列", fontSize = 16.sp, fontWeight = FontWeight.W700, color = FnColor.Fg)
                Text(
                    "共 ${vm.queue.size} 首 · ${vm.playMode.label}",
                    fontSize = 11.sp,
                    color = FnColor.Fg3,
                )
            }
            GlassIcon(onClick = vm::closeOverlay, size = 34.dp) {
                Icon(Icons.Rounded.Close, "关闭", tint = FnColor.Fg, modifier = Modifier.size(17.dp))
            }
        }
        Spacer(Modifier.height(8.dp))
        LazyColumn(
            Modifier.fillMaxWidth().heightIn(max = 400.dp),
        ) {
            itemsIndexed(vm.queue, key = { _, t -> t.id }) { i, track ->
                val isCurrent = track.id == vm.current.id
                Row(
                    Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .clip(FnShape.Md)
                        .background(if (isCurrent) Color.White.copy(alpha = 0.10f) else Color.Transparent)
                        .clickable(interactionSource = null, indication = null) { vm.playTrack(track) }
                        .padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        if (isCurrent) "▶" else "${i + 1}",
                        fontSize = 11.5.sp,
                        color = if (isCurrent) Color.White else FnColor.Fg3,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.width(24.dp),
                    )
                    AlbumArt(
                        track.palette,
                        Modifier.size(38.dp),
                        RoundedCornerShape(10.dp),
                        coverUrl = OnlineAssets.coverUrl(track),
                    )
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            track.title,
                            fontSize = 13.5.sp,
                            fontWeight = if (isCurrent) FontWeight.W700 else FontWeight.W500,
                            color = if (isCurrent) Color.White else FnColor.Fg,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            track.artist,
                            fontSize = 11.sp,
                            color = FnColor.Fg3,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Text(formatTime(track.durationMs), fontSize = 11.sp, color = FnColor.Fg3)
                }
            }
        }
        Spacer(Modifier.height(6.dp))
    }
}
