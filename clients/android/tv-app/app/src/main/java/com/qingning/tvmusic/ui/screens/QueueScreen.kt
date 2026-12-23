@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.qingning.tvmusic.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.qingning.tvmusic.data.OnlineAssets
import com.qingning.tvmusic.ui.TvPillButton
import com.qingning.tvmusic.ui.Overlay
import com.qingning.tvmusic.ui.TvViewModel
import com.qingning.tvmusic.ui.components.AlbumArt
import com.qingning.tvmusic.ui.components.Glass
import com.qingning.tvmusic.ui.components.formatTime
import com.qingning.tvmusic.ui.theme.FnColor
import com.qingning.tvmusic.ui.theme.FnMotion
import com.qingning.tvmusic.ui.theme.FnShape
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay

/** 电视播放队列：右侧滑出面板，可遥控浏览并点选播放 */
@Composable
fun QueueScreen(vm: TvViewModel, visible: Boolean = true) {
    // 关闭时立即从组合移除（不做 exit 动画）：退场动画里的 3974 首队列 LazyColumn
    // 仍留在焦点搜索树里，焦点搜索进入这种长列表会触发 beyond-bounds 全量测量导致 ANR
    if (!visible) return
    val appear = remember { MutableTransitionState(false).apply { targetState = true } }
    AnimatedVisibility(
        visibleState = appear,
        enter = fadeIn(tween(220)),
        modifier = Modifier.fillMaxSize(),
    ) {
        val currentIndex = vm.queue.indexOfFirst { it.id == vm.current.id }.coerceAtLeast(0)
        // 打开时直接让当前曲落在列表垂直中间附近（第 4 行），焦点请求时不再触发列表补滚，
        // 否则面板滑入后列表还会自己跳一行，看起来在晃
        val listState = rememberLazyListState(initialFirstVisibleItemIndex = (currentIndex - 3).coerceAtLeast(0))
        val focusCurrent = remember { FocusRequester() }
        LaunchedEffect(Unit) {
            delay(180)
            runCatching { focusCurrent.requestFocus() }
        }

        Box(Modifier.fillMaxSize()) {
            // 遮罩：从播放页打开时调高不透明度，底层播放页的进度/歌词更新不再透出来
            val overlayAlpha = if (vm.overlay == Overlay.PlayerQueue) 0.90f else 0.60f
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = overlayAlpha))
                    .clickable(interactionSource = null, indication = null, onClick = vm::closeOverlay),
            )
            // 左侧上下角圆角：所有背景/描边都先按同一个圆角形状裁切，否则底层直角背景会盖出方角
            val panelShape = RoundedCornerShape(topStart = 30.dp, bottomStart = 30.dp)
            Column(
                Modifier
                    .align(Alignment.CenterEnd)
                    .animateEnterExit(
                        // 临界阻尼：滑入到位不欠阻尼回弹（回弹会让面板在停稳后左右晃一下）
                        enter = slideInHorizontally(spring(dampingRatio = 1f, stiffness = 380f)) { it },
                        exit = slideOutHorizontally(tween(220, easing = FnMotion.EaseEmphasizedIn)) { it },
                    )
                    .width(560.dp)
                    .fillMaxHeight()
                    .clip(panelShape)
                    .background(Color(0xFF0C0A0E).copy(alpha = 0.97f))
                    .background(Glass.Fill)
                    .background(Glass.TopSheen)
                    .border(1.dp, Glass.Stroke, panelShape)
                    .padding(horizontal = 24.dp, vertical = 28.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("播放队列", fontSize = 27.sp, fontWeight = FontWeight.W800, color = FnColor.Fg)
                        Text(
                            "共 ${vm.queue.size} 首 · ${vm.playMode.label}",
                            fontSize = 13.sp,
                            color = FnColor.Fg3,
                        )
                    }
                    TvPillButton("关闭", height = 40.dp, fontSize = 14, padH = 16.dp, onClick = vm::closeOverlay)
                }
                Spacer(Modifier.height(12.dp))

                LazyColumn(
                    state = listState,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                    contentPadding = PaddingValues(bottom = 34.dp),
                ) {
                    itemsIndexed(vm.queue, key = { _, t -> t.id }) { i, track ->
                        val isCurrent = track.id == vm.current.id
                        val interaction = remember(track.id) { MutableInteractionSource() }
                        val focused by interaction.collectIsFocusedAsState()
                        // 队列行不用 tvInteractive（内含 animateFloatAsState 缩放）：
                        // 缩放动画每帧更新 recompose，导致 bringIntoView 周期性触发 → 列表持续抖动。
                        // 改为手写轻量版：只做焦点背景切换 + bringIntoView + clickable，无缩放动画。
                        val scope = rememberCoroutineScope()
                        val biv = remember { BringIntoViewRequester() }
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .height(62.dp)
                                .then(
                                    if (isCurrent) Modifier.focusRequester(focusCurrent) else Modifier,
                                )
                                .bringIntoViewRequester(biv)
                                .onFocusChanged { st ->
                                    if (st.isFocused) scope.launch {
                                        runCatching { biv.bringIntoView() }
                                    }
                                }
                                .clip(FnShape.Md)
                                .background(
                                    when {
                                        focused -> Color.White.copy(alpha = 0.15f)
                                        isCurrent -> Color.White.copy(alpha = 0.09f)
                                        else -> Color.Transparent
                                    },
                                )
                                .clickable(
                                    interactionSource = interaction,
                                    indication = null,
                                ) {
                                    vm.playTrack(track)
                                    vm.closeOverlay()
                                }
                                .focusable(interactionSource = interaction)
                                .padding(horizontal = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                if (isCurrent) "▶" else "${i + 1}",
                                fontSize = 12.5.sp,
                                color = if (isCurrent) FnColor.Mint else FnColor.Fg3,
                                modifier = Modifier.width(28.dp),
                            )
                            AlbumArt(
                                track.palette,
                                Modifier.size(44.dp),
                                RoundedCornerShape(11.dp),
                                coverUrl = OnlineAssets.coverUrl(track),
                            )
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    track.title,
                                    fontSize = 16.sp,
                                    fontWeight = if (isCurrent) FontWeight.W700 else FontWeight.W600,
                                    color = if (isCurrent) FnColor.BrandSoft else FnColor.Fg,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    track.artist,
                                    fontSize = 12.sp,
                                    color = FnColor.Fg3,
                                    maxLines = 1,
                                )
                            }
                            Text(formatTime(track.durationMs), fontSize = 12.sp, color = FnColor.Fg3)
                        }
                    }
                }
            }
        }
    }
}
