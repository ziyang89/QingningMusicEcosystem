package com.qingning.tvmusic.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cached
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.Wifi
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.qingning.tvmusic.data.AudioCache
import com.qingning.tvmusic.data.LibraryRepository
import com.qingning.tvmusic.data.OnlineAssets
import com.qingning.tvmusic.data.model.LinkState
import com.qingning.tvmusic.ui.TvPillButton
import com.qingning.tvmusic.ui.TvViewModel
import com.qingning.tvmusic.ui.components.Glass
import com.qingning.tvmusic.ui.components.formatBytes
import com.qingning.tvmusic.ui.theme.FnColor
import com.qingning.tvmusic.ui.theme.FnShape
import com.qingning.tvmusic.ui.tvInteractive
import com.qingning.tvmusic.update.AppUpdater
import kotlinx.coroutines.delay

/** 电视设置：播放与缓存 / 连接；整行可聚焦，确认键触发 */
@Composable
fun SettingsScreen(vm: TvViewModel, refocusTick: Int = 0) {
    val ctx = LocalContext.current
    var showClearConfirm by remember { mutableStateOf(false) }
    val cacheRev = AudioCache.revision
    val cleared = vm.cacheClearedTick
    val cache = remember(cacheRev, cleared) { AudioCache.stats() }
    val assets = remember(cleared) { OnlineAssets.cacheStats() }

    val firstFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        delay(160)
        runCatching { firstFocus.requestFocus() }
    }
    LaunchedEffect(refocusTick) {
        if (refocusTick > 0) {
            delay(120)
            runCatching { firstFocus.requestFocus() }
        }
    }

    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            contentPadding = PaddingValues(bottom = 20.dp),
        ) {
            item(key = "title") {
                Text(
                    "设置",
                    fontSize = 31.sp,
                    lineHeight = 38.sp,
                    fontWeight = FontWeight.W800,
                    color = FnColor.Fg,
                    modifier = Modifier.padding(bottom = 2.dp),
                )
            }
            item(key = "s1") {
                SectionTitle("播放与缓存")
            }
            item(key = "cache") {
                SettingRow(
                    icon = Icons.Rounded.Cached,
                    title = "自动缓存",
                    subtitle = "最近 ${AudioCache.MAX_TRACKS} 首存到本机 · 已缓存 ${cache.first} 首 · 已用 ${formatBytes(cache.second)}",
                    value = if (AudioCache.enabled) "已开启" else "已关闭",
                    valueTint = if (AudioCache.enabled) FnColor.Mint else FnColor.Fg3,
                    modifier = Modifier.focusRequester(firstFocus),
                    onClick = {
                        val on = !AudioCache.enabled
                        AudioCache.setEnabled(ctx, on)
                        if (on) AudioCache.onPlayed(vm.current)
                    },
                )
            }
            item(key = "clear") {
                SettingRow(
                    icon = Icons.Rounded.DeleteSweep,
                    title = if (vm.clearingCache) "清除中…" else "清除缓存",
                    subtitle = "封面/歌词 ${formatBytes(assets.second)} · 音频 ${formatBytes(cache.second)}",
                    value = "清除",
                    valueTint = FnColor.Fg,
                    onClick = { if (!vm.clearingCache) showClearConfirm = true },
                )
            }
            item(key = "s3") {
                SectionTitle("连接")
            }
            item(key = "nas") {
                val link = vm.link
                SettingRow(
                    icon = Icons.Rounded.Wifi,
                    title = LibraryRepository.serverLabel,
                    subtitle = if (link is LinkState.Online) {
                        val route = LibraryRepository.routeLabel
                        "${link.host} · ${link.user} · 已连接" + if (route.isNotBlank()) " · $route" else ""
                    } else "未连接",
                    value = "断开",
                    valueTint = FnColor.Fg,
                    onClick = { vm.disconnect() },
                )
            }
            item(key = "lib") {
                SettingRow(
                    icon = Icons.Rounded.LibraryMusic,
                    title = "媒体库",
                    subtitle = "${vm.tracks.size} 首歌曲 · ${vm.favorites.size} 首收藏",
                    value = if (vm.scanning) "扫描中…" else "重新扫描",
                    valueTint = if (vm.scanning) FnColor.Fg3 else FnColor.Mint,
                    onClick = { if (!vm.scanning) vm.rescanLibrary() },
                )
            }
            item(key = "s4") {
                SectionTitle("更新")
            }
            item(key = "update") {
                val st = AppUpdater.state
                val curVer = remember { AppUpdater.currentVersionName(ctx) }
                val info: Triple<String, String, Color> = when (st.phase) {
                    AppUpdater.Phase.IDLE -> Triple("当前版本 $curVer · 点击检查更新", "检查", FnColor.Fg2)
                    AppUpdater.Phase.CHECKING -> Triple("正在检查更新…", "…", FnColor.Fg3)
                    AppUpdater.Phase.UP_TO_DATE -> Triple("当前版本 $curVer · 已是最新版本", "已是最新", FnColor.Fg3)
                    AppUpdater.Phase.AVAILABLE -> Triple("发现新版本 ${st.latestVersion}，点击下载", "下载", FnColor.Mint)
                    AppUpdater.Phase.DOWNLOADING -> Triple("正在下载 ${st.latestVersion} · ${st.progress}%", "${st.progress}%", FnColor.Mint)
                    AppUpdater.Phase.READY -> Triple(
                        if (st.message.isNotEmpty()) st.message else "新版本 ${st.latestVersion} 已下载，点击安装",
                        "安装", FnColor.Mint,
                    )
                    AppUpdater.Phase.ERROR -> Triple("更新失败：${st.message}", "重试", FnColor.BrandSoft)
                }
                SettingRow(
                    icon = Icons.Rounded.SystemUpdate,
                    title = "应用更新",
                    subtitle = info.first,
                    value = info.second,
                    valueTint = info.third,
                    onClick = {
                        when (st.phase) {
                            AppUpdater.Phase.AVAILABLE -> AppUpdater.download(ctx)
                            AppUpdater.Phase.READY -> AppUpdater.install(ctx)
                            AppUpdater.Phase.CHECKING, AppUpdater.Phase.DOWNLOADING -> {}
                            else -> AppUpdater.check(ctx)
                        }
                    },
                )
            }
            item(key = "about") {
                SettingRow(
                    icon = Icons.Rounded.Info,
                    title = "关于青柠音乐 TV",
                    subtitle = "版本 ${AppUpdater.currentVersionName(ctx)}",
                    value = "",
                    valueTint = FnColor.Fg3,
                    onClick = {},
                )
            }
        }

        if (showClearConfirm) {
            ClearConfirm(
                total = cache.second + assets.second,
                onDismiss = { showClearConfirm = false },
                onConfirm = {
                    showClearConfirm = false
                    vm.clearCache()
                },
            )
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text,
        fontSize = 19.sp,
        lineHeight = 26.sp,
        fontWeight = FontWeight.W700,
        color = FnColor.Fg,
        modifier = Modifier.padding(top = 2.dp, bottom = 0.dp),
    )
}

@Composable
private fun SettingRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    value: String,
    valueTint: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    Row(
        modifier
            .fillMaxWidth()
            .height(60.dp)
            .tvInteractive(interaction, FnShape.Lg, focusScale = 1.02f, onClick = onClick)
            .background(
                if (focused) SolidColor(Color.White.copy(alpha = 0.13f)) else Glass.FillSoft,
                FnShape.Lg,
            )
            .background(Glass.TopSheen, FnShape.Lg)
            .border(1.dp, Glass.Stroke, FnShape.Lg)
            .padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = if (focused) FnColor.Mint else FnColor.Fg2, modifier = Modifier.size(26.dp))
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 16.5.sp, lineHeight = 22.sp, fontWeight = FontWeight.W600, color = FnColor.Fg)
            Text(subtitle, fontSize = 12.5.sp, lineHeight = 17.sp, color = FnColor.Fg3, maxLines = 1)
        }
        Spacer(Modifier.width(12.dp))
        Text(value, fontSize = 14.5.sp, fontWeight = FontWeight.W600, color = valueTint)
    }
}

@Composable
private fun ClearConfirm(total: Long, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    val cancelFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        delay(120)
        runCatching { cancelFocus.requestFocus() }
    }
    BackHandler { onDismiss() }
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.62f)),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier
                .width(600.dp)
                .background(Color(0xFF17141C), FnShape.Xxl)
                .background(Glass.Fill)
                .background(Glass.TopSheen)
                .border(1.dp, Glass.Stroke, FnShape.Xxl)
                .padding(28.dp),
        ) {
            Text("清除缓存", fontSize = 24.sp, fontWeight = FontWeight.W800, color = FnColor.Fg)
            Spacer(Modifier.height(12.dp))
            Text(
                "将删除本机缓存的音频、封面和歌词（约 ${formatBytes(total)}）。登录状态和播放记录不受影响，确定继续？",
                fontSize = 15.sp,
                lineHeight = 23.sp,
                color = FnColor.Fg2,
            )
            Spacer(Modifier.height(22.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TvPillButton(
                    "取消",
                    height = 46.dp,
                    fontSize = 15,
                    modifier = Modifier.focusRequester(cancelFocus),
                    onClick = onDismiss,
                )
                Spacer(Modifier.width(12.dp))
                TvPillButton("清除", primary = true, height = 46.dp, fontSize = 15, onClick = onConfirm)
            }
        }
    }
}
