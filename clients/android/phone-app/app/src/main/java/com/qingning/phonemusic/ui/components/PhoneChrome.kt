package com.qingning.phonemusic.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.qingning.phonemusic.data.OnlineAssets
import com.qingning.phonemusic.data.model.Track
import com.qingning.phonemusic.ui.Dest
import com.qingning.phonemusic.ui.PhoneViewModel
import com.qingning.phonemusic.ui.theme.FnColor
import com.qingning.phonemusic.ui.theme.FnShape

/**
 * 底部导航：首页 / 音乐库 / 我的（搜索已移到首页右上角，不占底栏）。
 * 选中项图标进品牌色胶囊 + 品牌色文字，未选中 Fg3。
 */
@Composable
fun PhoneBottomNav(vm: PhoneViewModel) {
    Box(
        Modifier
            .fillMaxWidth()
            .background(Color(0xFF0B090D).copy(alpha = 0.88f))
    ) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = 0.06f)))
        Row(
            Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            NavItem("首页", Icons.Rounded.Home, vm.dest == Dest.Home) { vm.select(Dest.Home) }
            NavItem("音乐库", Icons.Rounded.LibraryMusic, vm.dest == Dest.Library) { vm.select(Dest.Library) }
            NavItem("我的", Icons.Rounded.Person, vm.dest == Dest.Settings) { vm.select(Dest.Settings) }
        }
    }
}

@Composable
private fun RowScope.NavItem(label: String, icon: ImageVector, selected: Boolean, onClick: () -> Unit) {
    Column(
        Modifier
            .weight(1f)
            .fillMaxSize()
            .clickable(interactionSource = null, indication = null, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            Modifier
                .width(44.dp)
                .height(26.dp)
                .clip(RoundedCornerShape(percent = 50))
                .background(if (selected) FnColor.Brand.copy(alpha = 0.16f) else Color.Transparent),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                icon,
                contentDescription = label,
                tint = if (selected) FnColor.Brand else FnColor.Fg3,
                modifier = Modifier.size(21.dp),
            )
        }
        Spacer(Modifier.height(1.dp))
        Text(
            label,
            fontSize = 10.sp,
            lineHeight = 13.sp,
            fontWeight = if (selected) FontWeight.W600 else FontWeight.W500,
            color = if (selected) FnColor.Brand else FnColor.Fg3,
        )
    }
}

/**
 * 底部迷你播放条：底导上方的悬浮玻璃条。
 * 左侧封面 + 歌名/歌手（流转中歌名前有 Cast 小标），右侧播放/暂停 + 下一首；底边一条细进度线。
 * 点整条打开全屏播放页。
 */
@Composable
fun PhoneMiniBar(vm: PhoneViewModel) {
    if (vm.queue.isEmpty()) return
    val track = vm.current
    Box(
        Modifier
            .padding(horizontal = 10.dp)
            .padding(bottom = 6.dp)
            .fillMaxWidth()
            .height(58.dp)
            .clip(FnShape.Lg)
            .background(Color(0xFF17141B).copy(alpha = 0.95f))
            .background(Glass.Fill)
            .background(Glass.TopSheen)
            .border(1.dp, Glass.Stroke, FnShape.Lg)
            .clickable(interactionSource = null, indication = null, onClick = vm::openPlayer)
    ) {
        Row(
            Modifier.fillMaxSize().padding(start = 8.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AlbumArt(
                track.palette,
                Modifier.size(42.dp),
                RoundedCornerShape(12.dp),
                coverUrl = OnlineAssets.coverUrl(track),
            )
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (vm.castOn) {
                        Icon(
                            Icons.Rounded.Cast,
                            contentDescription = "小爱音箱流转中",
                            tint = FnColor.Fg,
                            modifier = Modifier.size(12.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                    }
                    Text(
                        track.title,
                        fontSize = 13.5.sp,
                        lineHeight = 18.sp,
                        fontWeight = FontWeight.W600,
                        color = FnColor.Fg,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    if (vm.castOn) "小爱音箱 · ${track.artist}" else track.artist,
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                    color = if (vm.castOn) FnColor.Fg2 else FnColor.Fg3,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            // 小爱流转入口（只放图标；流转中亮白）
            CastChip(vm, height = 28.dp, pad = 7.dp)
            GlassGhost(onClick = vm::toggle, size = 38.dp) {
                AnimatedContent(
                    targetState = vm.playing,
                    transitionSpec = playSwap(),
                    label = "miniBarPlay",
                ) { p ->
                    Icon(
                        if (p) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = if (p) "暂停" else "播放",
                        tint = Color.White,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
            GlassGhost(onClick = vm::next, size = 38.dp) {
                Icon(
                    Icons.Rounded.SkipNext,
                    contentDescription = "下一首",
                    tint = FnColor.Fg,
                    modifier = Modifier.size(24.dp),
                )
            }
        }
        // 细进度线贴底边
        Box(
            Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth(vm.progress.coerceIn(0f, 1f))
                .height(2.dp)
                .background(FnColor.Brand.copy(alpha = 0.85f))
        )
    }
}

/** 手机端歌曲行：列表通用（首页最近添加 / 音乐库 / 搜索 / 队列之外） */
@Composable
fun PhoneTrackRow(
    track: Track,
    playing: Boolean,
    favorite: Boolean,
    onClick: () -> Unit,
    onFavorite: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    leading: (@Composable () -> Unit)? = null,
    showFavorite: Boolean = true,
    /** 点「＋」把这首加到歌单（传 null 不显示） */
    onAdd: (() -> Unit)? = null,
    /** 歌单详情里点「×」把这首移出歌单（传 null 不显示） */
    onRemove: (() -> Unit)? = null,
) {
    Row(
        modifier
            .fillMaxWidth()
            .height(58.dp)
            .clip(FnShape.Md)
            .background(if (playing) Color.White.copy(alpha = 0.08f) else Color.Transparent)
            .clickable(interactionSource = null, indication = null, onClick = onClick)
            .padding(start = 6.dp, end = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leading != null) {
            leading()
        }
        AlbumArt(
            track.palette,
            Modifier.size(44.dp),
            RoundedCornerShape(12.dp),
            coverUrl = OnlineAssets.coverUrl(track),
        )
        Spacer(Modifier.width(11.dp))
        Column(Modifier.weight(1f)) {
            Text(
                track.title,
                fontSize = 14.sp,
                lineHeight = 19.sp,
                fontWeight = if (playing) FontWeight.W600 else FontWeight.W500,
                color = if (playing) FnColor.Brand else FnColor.Fg,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                track.artist + (if (track.format.isNotBlank()) " · ${track.format}" else ""),
                fontSize = 11.sp,
                lineHeight = 15.sp,
                color = FnColor.Fg3,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(6.dp))
        Text(formatTime(track.durationMs), fontSize = 11.sp, color = FnColor.Fg3)
        if (onAdd != null) {
            Box(
                Modifier
                    .size(34.dp)
                    .clip(FnShape.Full)
                    .clickable(interactionSource = null, indication = null, onClick = onAdd),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Rounded.Add,
                    contentDescription = "把 ${track.title} 添加到歌单",
                    tint = FnColor.Fg3,
                    modifier = Modifier.size(19.dp),
                )
            }
        }
        if (onRemove != null) {
            Box(
                Modifier
                    .size(34.dp)
                    .clip(FnShape.Full)
                    .clickable(interactionSource = null, indication = null, onClick = onRemove),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Rounded.Close,
                    contentDescription = "把 ${track.title} 移出歌单",
                    tint = FnColor.Fg3,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
        if (showFavorite && onFavorite != null) {
            Box(
                Modifier
                    .size(40.dp)
                    .clip(FnShape.Full)
                    .clickable(interactionSource = null, indication = null, onClick = onFavorite),
                contentAlignment = Alignment.Center,
            ) {
                FavoriteIcon(favorite, if (favorite) FnColor.Brand else FnColor.Fg3, 19.dp)
            }
        }
    }
}

/** 手机端区块标题：左侧标题 + 右侧可选操作 */
@Composable
fun PhoneSectionTitle(
    title: String,
    modifier: Modifier = Modifier,
    action: String? = null,
    onAction: (() -> Unit)? = null,
) {
    Row(
        modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            title,
            fontSize = 17.sp,
            lineHeight = 24.sp,
            fontWeight = FontWeight.W700,
            color = FnColor.Fg,
        )
        Spacer(Modifier.weight(1f))
        if (action != null && onAction != null) {
            Text(
                action,
                fontSize = 12.sp,
                fontWeight = FontWeight.W500,
                color = FnColor.Fg2,
                modifier = Modifier
                    .clip(FnShape.Full)
                    .clickable(interactionSource = null, indication = null, onClick = onAction)
                    .padding(horizontal = 8.dp, vertical = 6.dp),
            )
        }
    }
}
