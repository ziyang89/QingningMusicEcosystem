package com.qingning.phonemusic.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.qingning.phonemusic.data.OnlineAssets
import com.qingning.phonemusic.ui.PhoneViewModel
import com.qingning.phonemusic.ui.components.AlbumArt
import com.qingning.phonemusic.ui.components.Glass
import com.qingning.phonemusic.ui.components.PhoneTrackRow
import com.qingning.phonemusic.ui.theme.FnColor
import com.qingning.phonemusic.ui.theme.FnShape
import kotlinx.coroutines.delay

/**
 * 手机端搜索：按歌名 / 歌手在真实曲库里过滤。
 * 没有输入时列「按歌手浏览」三列网格；键盘弹着时返回键先收键盘。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SearchScreen(vm: PhoneViewModel) {
    val query = vm.search
    // 只有空白字符（空格 / 换行）按「没输入」处理：继续显示按歌手浏览，不出现「找到 0 首」
    val trimmed = query.trim()
    val focusRequester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val results = remember(trimmed, vm.tracks) {
        if (trimmed.isEmpty()) emptyList()
        else vm.tracks.filter {
            it.title.contains(trimmed, true) || it.artist.contains(trimmed, true)
        }.take(300)
    }
    val artists = remember(vm.tracks) { vm.artistGroups().take(12) }

    // 进入搜索页自动聚焦 + 唤起软键盘（延迟等布局完成，MIUI 上刚组合就 requestFocus 会被吞）
    LaunchedEffect(Unit) {
        delay(180)
        runCatching { focusRequester.requestFocus() }
        delay(120)
        keyboard?.show()
    }

    val imeVisible = WindowInsets.isImeVisible
    BackHandler(enabled = imeVisible) { keyboard?.hide() }

    Column(
        Modifier
            .fillMaxSize()
            .imePadding(),
    ) {
        Column(Modifier.padding(horizontal = 16.dp)) {
            Spacer(Modifier.height(10.dp))
            // 搜索框玻璃胶囊
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(46.dp)
                    .clip(FnShape.Full)
                    .background(Glass.FillStrong)
                    .background(Glass.TopSheen)
                    .border(1.dp, Glass.StrokePill, FnShape.Full)
                    .clickable(interactionSource = null, indication = null) {
                        focusRequester.requestFocus()
                        keyboard?.show()
                    }
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.Search, null, tint = FnColor.Fg3, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(10.dp))
                Box(Modifier.weight(1f)) {
                    if (query.isEmpty()) {
                        Text("搜索歌曲或歌手", fontSize = 15.sp, color = FnColor.Fg3)
                    }
                    BasicTextField(
                        value = query,
                        onValueChange = { vm.search = it },
                        singleLine = true,
                        textStyle = TextStyle(color = FnColor.Fg, fontSize = 15.sp, fontWeight = FontWeight.W500),
                        cursorBrush = SolidColor(FnColor.Brand),
                        modifier = Modifier.fillMaxWidth().focusRequester(focusRequester),
                    )
                }
                if (query.isNotEmpty()) {
                    Box(
                        Modifier
                            .size(30.dp)
                            .clip(FnShape.Full)
                            .clickable(interactionSource = null, indication = null) { vm.search = "" },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Rounded.Close, "清除", tint = FnColor.Fg3, modifier = Modifier.size(18.dp))
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
        }

        if (trimmed.isEmpty()) {
            if (vm.tracks.isEmpty()) {
                Text(
                    "正在读取曲库…",
                    fontSize = 13.sp,
                    color = FnColor.Fg3,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                )
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(3),
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 20.dp),
                    horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp),
                    verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(14.dp),
                ) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Text(
                            "按歌手浏览",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.W600,
                            color = FnColor.Fg,
                        )
                    }
                    gridItems(artists, key = { it.first }) { (name, list) ->
                        Column(
                            Modifier
                                .clickable(interactionSource = null, indication = null) { vm.search = name },
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            AlbumArt(
                                list.first().palette,
                                Modifier.fillMaxWidth().aspectRatio(1f),
                                FnShape.Full,
                                coverUrl = OnlineAssets.coverUrl(list.first()),
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                name,
                                fontSize = 12.5.sp,
                                lineHeight = 17.sp,
                                fontWeight = FontWeight.W600,
                                color = FnColor.Fg,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.Center,
                            )
                            Text(
                                "${list.size} 首",
                                fontSize = 10.5.sp,
                                color = FnColor.Fg3,
                            )
                        }
                    }
                }
            }
        } else {
            Text(
                "找到 ${results.size} 首",
                fontSize = 12.5.sp,
                color = FnColor.Fg2,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
            Spacer(Modifier.height(6.dp))
            if (results.isEmpty()) {
                Text(
                    "曲库里没有匹配「$trimmed」的歌曲",
                    fontSize = 13.sp,
                    color = FnColor.Fg3,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                )
            } else {
                LazyColumn(
                    Modifier.fillMaxWidth().weight(1f),
                    contentPadding = PaddingValues(bottom = 20.dp),
                ) {
                    items(results, key = { it.id }) { track ->
                        PhoneTrackRow(
                            track = track,
                            playing = track.id == vm.current.id,
                            favorite = vm.isFavorite(track.id),
                            onClick = { vm.playTrack(track, results) },
                            onFavorite = { vm.toggleFavorite(track) },
                            onAdd = { vm.openPlaylistPicker(track) },
                            modifier = Modifier.padding(horizontal = 10.dp),
                        )
                    }
                }
            }
        }
    }
}
