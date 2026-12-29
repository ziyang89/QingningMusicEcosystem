package com.qingning.phonemusic.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.qingning.phonemusic.R
import com.qingning.phonemusic.data.AudioCache
import com.qingning.phonemusic.data.LibraryRepository
import com.qingning.phonemusic.data.OnlineAssets
import com.qingning.phonemusic.data.model.LinkState
import com.qingning.phonemusic.ui.PhoneViewModel
import com.qingning.phonemusic.ui.components.ChipTone
import com.qingning.phonemusic.ui.components.FnChip
import com.qingning.phonemusic.ui.components.GlassIcon
import com.qingning.phonemusic.ui.components.GlassPanel
import com.qingning.phonemusic.ui.components.PhoneChangePasswordDialog
import com.qingning.phonemusic.ui.components.PhoneConfirmDialog
import com.qingning.phonemusic.ui.components.formatBytes
import com.qingning.phonemusic.ui.theme.FnColor
import com.qingning.phonemusic.ui.theme.FnShape
import com.qingning.phonemusic.update.AppUpdater

/**
 * 「我的」页（原设置页）：顶部「我的」+ 右上角扫一扫（授权大屏登录）、账号与服务端、媒体库扫描、播放与缓存、关于。
 */
@Composable
fun MineScreen(vm: PhoneViewModel, onScan: () -> Unit = {}) {
    val ctx = LocalContext.current
    var showClearConfirm by remember { mutableStateOf(false) }
    var showPw by remember { mutableStateOf(false) }
    val cacheRev = AudioCache.revision
    val cleared = vm.cacheClearedTick
    val cache = remember(cacheRev, cleared) { AudioCache.stats() }
    val assets = remember(cleared) { OnlineAssets.cacheStats() }
    val link = vm.link
    val curVer = remember { AppUpdater.currentVersionName(ctx) }
    val upd = AppUpdater.state
    val updInfo: Triple<String, String, ChipTone> = when (upd.phase) {
        AppUpdater.Phase.IDLE -> Triple("当前版本 $curVer · 点击检查更新", "检查", ChipTone.Neutral)
        AppUpdater.Phase.CHECKING -> Triple("正在检查更新…", "…", ChipTone.Neutral)
        AppUpdater.Phase.UP_TO_DATE -> Triple("当前版本 $curVer · 已是最新版本", "已是最新", ChipTone.Neutral)
        AppUpdater.Phase.AVAILABLE -> Triple("发现新版本 ${upd.latestVersion}", "下载", ChipTone.White)
        AppUpdater.Phase.DOWNLOADING -> Triple("正在下载 ${upd.latestVersion} · ${upd.progress}%", "${upd.progress}%", ChipTone.White)
        AppUpdater.Phase.READY -> Triple(
            if (upd.message.isNotEmpty()) upd.message else "新版本 ${upd.latestVersion} 已下载，点击安装",
            "安装", ChipTone.White,
        )
        AppUpdater.Phase.ERROR -> Triple("更新失败：${upd.message}", "重试", ChipTone.Brand)
    }
    val online = link is LinkState.Online

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .padding(top = 10.dp, bottom = 28.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "我的",
                fontSize = 24.sp,
                lineHeight = 32.sp,
                fontWeight = FontWeight.W700,
                color = FnColor.Fg,
                modifier = Modifier.weight(1f),
            )
            // 扫一扫（授权大屏登录）：只放一个扫码图标在右上角；未连接服务端时不显示（扫码授权需要已登录）
            if (online) {
                GlassIcon(onClick = onScan, size = 48.dp) {
                    Icon(
                        painter = painterResource(R.drawable.ic_scan),
                        contentDescription = "扫一扫",
                        tint = FnColor.Fg,
                        modifier = Modifier.size(24.dp),
                    )
                }
            }
        }
        Spacer(Modifier.height(14.dp))

        // 账号 + 服务端
        GlassPanel(Modifier.fillMaxWidth(), shape = FnShape.Xl) {
            Column(Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier
                            .size(46.dp)
                            .clip(FnShape.Full)
                            .background(Brush.linearGradient(listOf(FnColor.Brand, FnColor.BrandDeep))),
                        contentAlignment = Alignment.Center,
                    ) {
                        val initial = ((link as? LinkState.Online)?.user ?: "").ifBlank { "Q" }.take(1).uppercase()
                        Text(initial, fontSize = 18.sp, fontWeight = FontWeight.W700, color = Color.White)
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            (link as? LinkState.Online)?.user ?: "未登录",
                            fontSize = 16.sp,
                            fontWeight = FontWeight.W600,
                            color = FnColor.Fg,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val route = LibraryRepository.routeLabel
                        Text(
                            if (online) "已连接" + (if (route.isNotBlank()) " · $route" else "") else "未连接",
                            fontSize = 11.5.sp,
                            color = if (online) FnColor.Mint else FnColor.Fg3,
                        )
                    }
                    if (online) {
                        FnChip(
                            "断开",
                            tone = ChipTone.White,
                            height = 32.dp,
                            fontSize = 12.sp,
                            onClick = { vm.disconnect() },
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                MineHairline()
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Wifi, null, tint = FnColor.Fg2, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(9.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            LibraryRepository.serverLabel,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.W600,
                            color = FnColor.Fg,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            (link as? LinkState.Online)?.host ?: "—",
                            fontSize = 11.5.sp,
                            color = FnColor.Fg3,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (online) {
                    Spacer(Modifier.height(10.dp))
                    MineHairline()
                    Spacer(Modifier.height(10.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Lock, null, tint = FnColor.Fg2, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(9.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                "修改密码",
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.W600,
                                color = FnColor.Fg,
                                maxLines = 1,
                            )
                            Text(
                                "修改后其他设备的登录会立即失效",
                                fontSize = 11.5.sp,
                                color = FnColor.Fg3,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        FnChip(
                            "修改",
                            tone = ChipTone.White,
                            height = 32.dp,
                            fontSize = 12.sp,
                            onClick = { showPw = true },
                        )
                    }
                }
            }
        }

        MineSection("媒体库")
        GlassPanel(Modifier.fillMaxWidth(), soft = true) {
            Column(Modifier.padding(horizontal = 16.dp)) {
                MineRow(
                    icon = Icons.Rounded.LibraryMusic,
                    title = "曲库",
                    subtitle = "${vm.tracks.size} 首歌曲 · ${vm.favorites.size} 首收藏 · 不动当前播放队列",
                ) {
                    FnChip(
                        if (vm.scanning) "扫描中…" else "重新扫描",
                        tone = if (vm.scanning) ChipTone.Neutral else ChipTone.White,
                        height = 32.dp,
                        fontSize = 12.sp,
                        onClick = { vm.rescanLibrary() },
                    )
                }
            }
        }

        MineSection("播放与缓存")
        GlassPanel(Modifier.fillMaxWidth(), soft = true) {
            Column(Modifier.padding(horizontal = 16.dp)) {
                MineRow(
                    icon = Icons.Rounded.Storage,
                    title = "自动缓存",
                    subtitle = "最近 ${AudioCache.MAX_TRACKS} 首存到本机 · 已缓存 ${cache.first} 首 · 已用 ${formatBytes(cache.second)}",
                ) {
                    MineSwitch(AudioCache.enabled) { on ->
                        AudioCache.setEnabled(ctx, on)
                        if (on) AudioCache.onPlayed(vm.current)
                    }
                }
                MineHairline()
                MineRow(
                    icon = Icons.Rounded.DeleteSweep,
                    title = "清除缓存",
                    subtitle = "音频 ${formatBytes(cache.second)} · 封面/歌词 ${formatBytes(assets.second)} · 不动登录与播放记录",
                ) {
                    FnChip(
                        if (vm.clearingCache) "清除中…" else "清除",
                        tone = ChipTone.Neutral,
                        height = 32.dp,
                        fontSize = 12.sp,
                        onClick = { if (!vm.clearingCache) showClearConfirm = true },
                    )
                }
                MineHairline()
                MineRow(
                    icon = Icons.Rounded.Wifi,
                    title = "息屏流转保护",
                    subtitle = if (vm.castQueueManaged) "服务端托管连播中 · 息屏自动切歌由服务端负责，无需开启本项"
                    else if (vm.batteryExempt) "已允许后台运行 · 服务端托管连播时无需开启本项"
                    else "服务端托管连播无需开启本项 · 仅旧版服务端流转建议开启",
                ) {
                    FnChip(
                        if (vm.batteryExempt) "已允许" else "去设置",
                        tone = if (vm.batteryExempt) ChipTone.Neutral else ChipTone.White,
                        height = 32.dp,
                        fontSize = 12.sp,
                        onClick = { if (!vm.batteryExempt) vm.openBatteryGuardSettings() },
                    )
                }
            }
        }

        MineSection("关于")
        GlassPanel(Modifier.fillMaxWidth(), soft = true) {
            Column(Modifier.padding(horizontal = 16.dp)) {
                MineRow(
                    icon = Icons.Rounded.Info,
                    title = "青柠音乐",
                    subtitle = "版本 $curVer · 青柠音乐生态版手机客户端",
                ) {
                    Spacer(Modifier.width(1.dp))
                }
                MineHairline()
                MineRow(
                    icon = Icons.Rounded.SystemUpdate,
                    title = "应用更新",
                    subtitle = updInfo.first,
                ) {
                    FnChip(
                        updInfo.second,
                        tone = updInfo.third,
                        height = 32.dp,
                        fontSize = 12.sp,
                        onClick = {
                            when (upd.phase) {
                                AppUpdater.Phase.AVAILABLE -> AppUpdater.download(ctx)
                                AppUpdater.Phase.READY -> AppUpdater.install(ctx)
                                AppUpdater.Phase.CHECKING, AppUpdater.Phase.DOWNLOADING -> {}
                                else -> AppUpdater.check(ctx)
                            }
                        },
                    )
                }
            }
        }
    }

    if (showPw) {
        PhoneChangePasswordDialog(
            onSubmit = { old, new, done ->
                vm.changePassword(old, new) { ok, msg -> done(ok, msg) }
            },
            onDismiss = { showPw = false },
        )
    }

    if (showClearConfirm) {
        PhoneConfirmDialog(
            title = "清除缓存",
            text = "将删除本机缓存的音频、封面和歌词（约 ${formatBytes(cache.second + assets.second)}）。登录状态和播放记录不受影响，确定继续？",
            confirmText = "清除",
            onConfirm = {
                showClearConfirm = false
                vm.clearCache()
            },
            onDismiss = { showClearConfirm = false },
        )
    }
}

@Composable
private fun MineSection(title: String) {
    Text(
        title,
        fontSize = 11.5.sp,
        lineHeight = 16.sp,
        fontWeight = FontWeight.W600,
        color = FnColor.Fg3,
        modifier = Modifier.padding(start = 6.dp, top = 18.dp, bottom = 8.dp),
    )
}

@Composable
private fun MineRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    trailing: @Composable () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().height(62.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = FnColor.Fg2, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f).padding(end = 8.dp)) {
            Text(title, fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.W600, color = FnColor.Fg)
            Text(
                subtitle,
                fontSize = 11.sp,
                lineHeight = 15.sp,
                color = FnColor.Fg3,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        trailing()
    }
}

@Composable
private fun MineHairline() {
    Box(Modifier.fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = 0.06f)))
}

@Composable
private fun MineSwitch(checked: Boolean, onChange: (Boolean) -> Unit) {
    Switch(
        checked = checked,
        onCheckedChange = onChange,
        colors = SwitchDefaults.colors(
            checkedThumbColor = FnColor.OnBrand,
            checkedTrackColor = FnColor.Brand,
            uncheckedThumbColor = FnColor.Fg3,
            uncheckedTrackColor = FnColor.ContainerHighest,
        ),
    )
}
