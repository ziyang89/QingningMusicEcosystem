package com.qingning.hdmusic.ui.screens

import com.qingning.hdmusic.data.OnlineAssets
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.qingning.hdmusic.ui.HdViewModel
import com.qingning.hdmusic.ui.components.AlbumArt
import com.qingning.hdmusic.ui.components.FavoriteIcon
import com.qingning.hdmusic.ui.components.Glass
import com.qingning.hdmusic.ui.components.IconBox
import com.qingning.hdmusic.ui.components.formatTime
import com.qingning.hdmusic.ui.theme.FnColor
import com.qingning.hdmusic.ui.theme.FnShape
import kotlinx.coroutines.delay

/**
 * 搜索：在真实曲库里按 歌名 / 歌手 过滤（不按专辑）。
 * 没有输入时列「按歌手浏览」，取曲库里曲目最多的前 12 位。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SearchScreen(vm: HdViewModel) {
    val query = vm.search
    // 点整条搜索胶囊（不只是文字那一行）都能聚焦输入框并唤起软键盘：
    // BasicTextField 自身只有一行高，平板上点在 84dp 胶囊的上下留白里原本没反应
    val focusRequester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val results = remember(query, vm.tracks) {
        if (query.isBlank()) emptyList()
        else vm.tracks.filter {
            it.title.contains(query, true) || it.artist.contains(query, true)
        }.take(300)
    }
    val artists = remember(vm.tracks) {
        vm.artistGroups().take(12)
    }

    // 进入搜索页就自动聚焦 + 唤起软键盘（点顶栏搜索框 → 直接能输入，不用再点一次输入框）。
    // 等布局完成、窗口拿到焦点后再请求：MIUI 上刚组合就 requestFocus 经常被吞，键盘弹不出来。
    LaunchedEffect(Unit) {
        delay(180)
        runCatching { focusRequester.requestFocus() }
        delay(120)
        keyboard?.show()
    }

    // 键盘弹着时，返回键先收键盘（留在搜索页看结果）；键盘收起后返回键再交给上层回首页
    val imeVisible = WindowInsets.isImeVisible
    BackHandler(enabled = imeVisible) { keyboard?.hide() }

    Column(
        Modifier
            .fillMaxSize()
            .padding(top = 6.dp)
    ) {
        // 搜索框玻璃胶囊
        Row(
            Modifier
                .fillMaxWidth()
                .height(84.dp)
                .clip(FnShape.Full)
                .background(Glass.FillStrong)
                .background(Glass.TopSheen)
                .border(1.dp, Glass.StrokePill, FnShape.Full)
                .clickable(interactionSource = null, indication = null) {
                    focusRequester.requestFocus()
                    keyboard?.show()
                }
                .padding(horizontal = 22.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Rounded.Search, null, tint = FnColor.Fg3, modifier = Modifier.size(28.dp))
            Spacer(Modifier.width(14.dp))
            Box(Modifier.weight(1f)) {
                if (query.isEmpty()) {
                    Text(
                        "搜索歌曲或歌手",
                        fontSize = 20.sp,
                        color = FnColor.Fg3,
                    )
                }
                BasicTextField(
                    value = query,
                    onValueChange = { vm.search = it },
                    singleLine = true,
                    textStyle = TextStyle(color = FnColor.Fg, fontSize = 20.sp, fontWeight = FontWeight.W500),
                    cursorBrush = SolidColor(FnColor.Brand),
                    modifier = Modifier.fillMaxWidth().focusRequester(focusRequester),
                )
            }
            if (query.isNotEmpty()) {
                IconBox(size = 52.dp, background = Color.Transparent, onClick = { vm.search = "" }) {
                    Icon(Icons.Rounded.Close, "清除", tint = FnColor.Fg3, modifier = Modifier.size(22.dp))
                }
            }
        }

        Spacer(Modifier.height(18.dp))

        if (query.isEmpty()) {
            Text("按歌手浏览", fontSize = 20.sp, lineHeight = 28.sp, fontWeight = FontWeight.W700, color = FnColor.Fg)
            Spacer(Modifier.height(12.dp))
            LazyRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                items(artists, key = { it.first }) { (name, list) ->
                    Column(
                        Modifier
                            .width(124.dp)
                            .clip(FnShape.Lg)
                            .clickable(interactionSource = null, indication = null) { vm.search = name },
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        AlbumArt(
                            list.first().palette,
                            Modifier.size(104.dp),
                            FnShape.Full,
                            coverUrl = list.first().let { OnlineAssets.coverUrl(it) },
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            name,
                            fontSize = 15.sp,
                            lineHeight = 22.sp,
                            fontWeight = FontWeight.W600,
                            color = FnColor.Fg,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            "${list.size} 首",
                            fontSize = 12.sp,
                            color = FnColor.Fg3,
                        )
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
            if (vm.tracks.isEmpty()) {
                Text("正在读取曲库…", fontSize = 15.sp, color = FnColor.Fg3)
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("找到 ${results.size} 首", fontSize = 15.sp, color = FnColor.Fg2)
            }
            Spacer(Modifier.height(10.dp))
            if (results.isEmpty()) {
                Text("曲库里没有匹配「$query」的歌曲", fontSize = 15.sp, color = FnColor.Fg3)
            } else {
                LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
                    items(results, key = { it.id }) { track ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .height(68.dp)
                                .clip(FnShape.Md)
                                .clickable(interactionSource = null, indication = null) {
                                    vm.playTrack(track, results)
                                }
                                .padding(horizontal = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            AlbumArt(track.palette, Modifier.size(52.dp), RoundedCornerShape(14.dp), coverUrl = OnlineAssets.coverUrl(track))
                            Spacer(Modifier.width(14.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    track.title,
                                    fontSize = 17.sp,
                                    lineHeight = 24.sp,
                                    fontWeight = FontWeight.W500,
                                    color = if (track.id == vm.current.id) FnColor.Brand else FnColor.Fg,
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
                            Box(
                                Modifier
                                    .size(48.dp)
                                    .clip(FnShape.Full)
                                    .clickable(interactionSource = null, indication = null) {
                                        vm.openPlaylistPicker(track)
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    Icons.Rounded.Add,
                                    contentDescription = "把 ${track.title} 添加到歌单",
                                    tint = FnColor.Fg3,
                                    modifier = Modifier.size(22.dp),
                                )
                            }
                            Spacer(Modifier.width(2.dp))
                            Box(
                                Modifier
                                    .size(48.dp)
                                    .clip(FnShape.Full)
                                    .clickable(interactionSource = null, indication = null) {
                                        vm.toggleFavorite(track)
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                val fav = vm.isFavorite(track.id)
                                FavoriteIcon(fav, if (fav) FnColor.Brand else FnColor.Fg3)
                            }
                            Icon(Icons.Rounded.PlayArrow, "播放", tint = FnColor.Mint, modifier = Modifier.size(26.dp))
                        }
                    }
                }
            }
        }
    }
}
