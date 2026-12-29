package com.qingning.hdmusic.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.qingning.hdmusic.data.AudioCache
import com.qingning.hdmusic.data.OnlineAssets
import com.qingning.hdmusic.data.model.LinkState
import com.qingning.hdmusic.ui.HdViewModel
import com.qingning.hdmusic.ui.components.ChipTone
import com.qingning.hdmusic.ui.components.FnChip
import com.qingning.hdmusic.ui.components.GlassPanel
import com.qingning.hdmusic.ui.components.SectionHeader
import com.qingning.hdmusic.ui.components.formatBytes
import com.qingning.hdmusic.ui.theme.FnColor
import com.qingning.hdmusic.data.LibraryRepository
import com.qingning.hdmusic.update.AppUpdater

@Composable
fun SettingsScreen(vm: HdViewModel) {
    // 音质不在这里选：播放走「直连原声优先，ALAC/DSD 或直连失败自动服务端转码
    // flac → mp3 320 → mp3 128」的自动降级（见 PlaybackBridge / HdViewModel）。
    // 沉浸歌词也不在这里开关：顶栏圆键直接进（无持久开关，退出即关）。
    val ctx = LocalContext.current
    var showClearConfirm by remember { mutableStateOf(false) }
    var showChangePwd by remember { mutableStateOf(false) }
    val cacheRev = AudioCache.revision
    val cleared = vm.cacheClearedTick
    val cache = remember(cacheRev, cleared) { AudioCache.stats() }
    // 封面 / 歌词缓存占用（清除后 cleared 变化会重新统计）
    val assets = remember(cleared) { OnlineAssets.cacheStats() }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(top = 6.dp)
    ) {
        SectionHeader("账号")
        Spacer(Modifier.height(12.dp))

        SettingsCard {
            SettingsRow(
                icon = Icons.Rounded.Lock,
                title = "修改密码",
                subtitle = "修改后，这台设备保持登录，其他设备的登录会立即失效",
            ) {
                FnChip(
                    "修改",
                    tone = ChipTone.White,
                    height = 42.dp,
                    fontSize = 15.sp,
                    onClick = { showChangePwd = true },
                )
            }
        }

        Spacer(Modifier.height(14.dp))
        SectionHeader("播放与缓存")
        Spacer(Modifier.height(12.dp))

        SettingsCard {
            SettingsRow(
                icon = Icons.Rounded.Storage,
                title = "自动缓存",
                subtitle = "最近 ${AudioCache.MAX_TRACKS} 首存到本机 · 已缓存 ${cache.first} 首 · 已用 ${formatBytes(cache.second)}",
            ) {
                FnSwitch(AudioCache.enabled) { on ->
                    AudioCache.setEnabled(ctx, on)
                    // 打开时立刻把正在听的这首也纳入缓存
                    if (on) AudioCache.onPlayed(vm.current)
                }
            }

            Divider()

            SettingsRow(
                icon = Icons.Rounded.DeleteSweep,
                title = "清除缓存",
                subtitle = "音频 ${formatBytes(cache.second)} · 封面/歌词 ${formatBytes(assets.second)} · 不动登录与播放记录",
            ) {
                // 只清 filesDir 下可再生的音频/封面/歌词缓存：登录态、播放记录、播放模式都不动
                FnChip(
                    if (vm.clearingCache) "清除中…" else "清除",
                    tone = ChipTone.Neutral,
                    height = 42.dp,
                    fontSize = 15.sp,
                    onClick = { if (!vm.clearingCache) showClearConfirm = true },
                )
            }

            Divider()

            SettingsRow(
                icon = Icons.Rounded.Wifi,
                title = "息屏流转保护",
                subtitle = if (vm.castQueueManaged) "服务端托管连播中 · 息屏自动切歌由服务端负责，无需开启本项"
                else if (vm.batteryExempt) "已允许后台运行 · 服务端托管连播时无需开启本项"
                else "服务端托管连播无需开启本项 · 仅旧版服务端流转建议开启",
            ) {
                FnChip(
                    if (vm.batteryExempt) "已允许" else "去设置",
                    tone = if (vm.batteryExempt) ChipTone.Neutral else ChipTone.White,
                    height = 42.dp,
                    fontSize = 15.sp,
                    onClick = { if (!vm.batteryExempt) vm.openBatteryGuardSettings() },
                )
            }
        }

        Spacer(Modifier.height(14.dp))
        SectionHeader("连接")
        Spacer(Modifier.height(12.dp))

        SettingsCard {
            val link = vm.link
            SettingsRow(
                icon = Icons.Rounded.Wifi,
                title = LibraryRepository.serverLabel,
                subtitle = if (link is LinkState.Online) {
                    val route = LibraryRepository.routeLabel
                    "${link.host} · ${link.user} · 已连接" + (if (route.isNotBlank()) " · $route" else "")
                } else "未连接",
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    FnChip(
                        if (link is LinkState.Online) "已连接" else "断开",
                        tone = if (link is LinkState.Online) ChipTone.White else ChipTone.Neutral,
                        height = 42.dp,
                        fontSize = 15.sp,
                        onClick = { vm.disconnect() },
                    )
                }
            }
            Divider()
            SettingsRow(
                icon = Icons.Rounded.Storage,
                title = "媒体库",
                subtitle = "${vm.tracks.size} 首歌曲 · ${vm.favorites.size} 首收藏 · 不动当前播放队列",
            ) {
                FnChip(
                    if (vm.scanning) "扫描中…" else "重新扫描",
                    height = 42.dp,
                    fontSize = 15.sp,
                    tone = if (vm.scanning) ChipTone.Neutral else ChipTone.White,
                    onClick = { vm.rescanLibrary() },
                )
            }
        }

        Spacer(Modifier.height(14.dp))
        SectionHeader("更新")
        Spacer(Modifier.height(12.dp))

        SettingsCard {
            val st = AppUpdater.state
            val curVer = remember { AppUpdater.currentVersionName(ctx) }
            val info: Triple<String, String, ChipTone> = when (st.phase) {
                AppUpdater.Phase.IDLE -> Triple("当前版本 $curVer · 点击检查更新", "检查", ChipTone.Neutral)
                AppUpdater.Phase.CHECKING -> Triple("正在检查更新…", "…", ChipTone.Neutral)
                AppUpdater.Phase.UP_TO_DATE -> Triple("当前版本 $curVer · 已是最新版本", "已是最新", ChipTone.Neutral)
                AppUpdater.Phase.AVAILABLE -> Triple("发现新版本 ${st.latestVersion}", "下载", ChipTone.White)
                AppUpdater.Phase.DOWNLOADING -> Triple("正在下载 ${st.latestVersion} · ${st.progress}%", "${st.progress}%", ChipTone.White)
                AppUpdater.Phase.READY -> Triple(
                    if (st.message.isNotEmpty()) st.message else "新版本 ${st.latestVersion} 已下载，点击安装",
                    "安装", ChipTone.White,
                )
                AppUpdater.Phase.ERROR -> Triple("更新失败：${st.message}", "重试", ChipTone.Brand)
            }
            SettingsRow(
                icon = Icons.Rounded.SystemUpdate,
                title = "应用更新",
                subtitle = info.first,
            ) {
                FnChip(
                    info.second,
                    tone = info.third,
                    height = 42.dp,
                    fontSize = 15.sp,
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
        }

        if (showChangePwd) {
            HdChangePasswordDialog(vm) { showChangePwd = false }
        }

        if (showClearConfirm) {
            AlertDialog(
                onDismissRequest = { showClearConfirm = false },
                title = { Text("清除缓存") },
                text = { Text("将删除本机缓存的音频、封面和歌词（约 ${formatBytes(cache.second + assets.second)}）。登录状态和播放记录不受影响，确定继续？") },
                confirmButton = {
                    FnChip("清除", tone = ChipTone.Brand, height = 40.dp, fontSize = 15.sp) {
                        showClearConfirm = false
                        vm.clearCache()
                    }
                },
                dismissButton = {
                    FnChip("取消", tone = ChipTone.Neutral, height = 40.dp, fontSize = 15.sp) {
                        showClearConfirm = false
                    }
                },
            )
        }
    }
}
@Composable
private fun FnSwitch(checked: Boolean, onChange: (Boolean) -> Unit) {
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

@Composable
private fun SettingsCard(content: @Composable () -> Unit) {
    GlassPanel(Modifier.fillMaxWidth(), soft = true) {
        Column(Modifier.padding(horizontal = 22.dp, vertical = 6.dp)) { content() }
    }
}

@Composable
private fun SettingsRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    trailing: @Composable () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().height(78.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = FnColor.Fg2, modifier = Modifier.size(26.dp))
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 18.sp, lineHeight = 25.sp, fontWeight = FontWeight.W600, color = FnColor.Fg)
            Text(subtitle, fontSize = 13.sp, lineHeight = 20.sp, color = FnColor.Fg3, maxLines = 1)
        }
        trailing()
    }
}

@Composable
private fun Divider() {
    Box(Modifier.fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = 0.06f)))
}
