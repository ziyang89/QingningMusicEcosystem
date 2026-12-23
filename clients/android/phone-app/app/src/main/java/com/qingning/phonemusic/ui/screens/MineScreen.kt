package com.qingning.phonemusic.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Storage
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.qingning.phonemusic.data.AudioCache
import com.qingning.phonemusic.data.LibraryRepository
import com.qingning.phonemusic.data.OnlineAssets
import com.qingning.phonemusic.data.model.LinkState
import com.qingning.phonemusic.ui.PhoneViewModel
import com.qingning.phonemusic.ui.components.ChipTone
import com.qingning.phonemusic.ui.components.FnChip
import com.qingning.phonemusic.ui.components.Glass
import com.qingning.phonemusic.ui.components.GlassPanel
import com.qingning.phonemusic.ui.components.PhoneChangePasswordDialog
import com.qingning.phonemusic.ui.components.PhoneConfirmDialog
import com.qingning.phonemusic.ui.components.formatBytes
import com.qingning.phonemusic.ui.theme.FnColor
import com.qingning.phonemusic.ui.theme.FnShape
import com.qingning.phonemusic.update.AppUpdater

/**
 * 「我的」页（原设置页）：账号与服务端、扫一扫（授权大屏登录）、媒体库扫描、播放与缓存、关于。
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
    val online = link is LinkState.Online

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .padding(top = 10.dp, bottom = 28.dp),
    ) {
        Text("我的", fontSize = 24.sp, lineHeight = 32.sp, fontWeight = FontWeight.W700, color = FnColor.Fg)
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
                    Spacer(Modifier.height(10.dp))
                    MineHairline()
                    Spacer(Modifier.height(10.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.QrCodeScanner, null, tint = FnColor.Fg2, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(9.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                "扫一扫",
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.W600,
                                color = FnColor.Fg,
                                maxLines = 1,
                            )
                            Text(
                                "扫网页 / 电视登录页的二维码，授权它登录",
                                fontSize = 11.5.sp,
                                color = FnColor.Fg3,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        FnChip(
                            "扫一扫",
                            tone = ChipTone.White,
                            height = 32.dp,
                            fontSize = 12.sp,
                            onClick = onScan,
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
