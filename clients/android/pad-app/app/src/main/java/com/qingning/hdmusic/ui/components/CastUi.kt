package com.qingning.hdmusic.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeDown
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Speaker
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.qingning.hdmusic.data.OnlineAssets
import com.qingning.hdmusic.ui.HdViewModel
import com.qingning.hdmusic.ui.theme.FnColor
import com.qingning.hdmusic.ui.theme.FnShape
import kotlin.math.roundToInt

/** 选中设备项的白色柔光玻璃蒙皮（白色渐变 + FillStrong + 白描边） */
private val CastSelectedBg = Brush.verticalGradient(
    listOf(Color.White.copy(alpha = 0.24f), Color.White.copy(alpha = 0.09f)),
)

/** 音量条填充：白 → 略沉，叠顶部高光做出玻璃厚度 */
private val CastVolumeFill = Brush.verticalGradient(
    listOf(FnColor.Fg, FnColor.Fg.copy(alpha = 0.86f)),
)

/**
 * 流转按钮胶囊：左栏标签行（歌手 / 格式之后）与播放页选项胶囊行共用，**只放图标不写文字**。
 *  - 未流转：灰色 Cast 图标
 *  - 流转中：亮白 Cast 图标（一眼看出声音从音箱出）
 * 点击打开 [CastSheet]。
 */
@Composable
fun CastChip(
    vm: HdViewModel,
    height: Dp = 30.dp,
    fontSize: TextUnit = 12.sp,
    pad: Dp = 11.dp,
) {
    // 当前账号未开启小爱流转（管理员在网页端账号管理关闭）：不显示流转入口
    if (!vm.castAllowed) return
    val on = vm.castOn
    val tint = if (on) FnColor.Fg else FnColor.Fg2
    GlassPill(Modifier.height(height), strong = false) {
        Box(
            Modifier
                .clickable(interactionSource = null, indication = null) { vm.openCastSheet() }
                .padding(horizontal = pad),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Rounded.Cast,
                contentDescription = if (on) "小爱音箱流转中" else "流转到小爱音箱",
                tint = tint,
                modifier = Modifier.size(height * 0.62f),
            )
        }
    }
}

/**
 * 流转弹层（参考小米「音频输出」切换弹窗的样式）：
 *  顶部当前曲目（封面 + 歌名 / 歌手 + 上一首 / 播放暂停 / 下一首）
 *  → 进度条 + 时间
 *  → 胶囊音量条（本机模式控本机媒体音量，流转模式控小爱音箱音量）
 *  → 输出设备列表：「本机」/ 小爱音箱（选中项浅色底 + 对勾；点小爱即推送当前曲目，点本机即取消推送）
 * 小米账号绑定与音箱选择仍在网页端「设置 → 小爱音箱」完成，这里只做切换与控制。
 */
@Composable
fun CastSheet(vm: HdViewModel) {
    if (!vm.castSheetOpen) return
    Dialog(
        onDismissRequest = { vm.closeCastSheet() },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        val shape = FnShape.Xl
        Column(
            Modifier
                .width(430.dp)
                .clip(shape)
                .background(FnColor.Container.copy(alpha = 0.88f))
                .background(Glass.Fill)
                .background(Glass.TopSheen)
                .border(1.dp, Glass.Stroke, shape)
                .padding(horizontal = 20.dp, vertical = 20.dp),
        ) {
            CastHeader(vm)

            Spacer(Modifier.height(10.dp))
            CastProgress(vm)

            Spacer(Modifier.height(10.dp))
            CastVolumeBar(vm)

            Spacer(Modifier.height(14.dp))
            CastOutputList(vm)

            if (vm.castMessage.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                Text(vm.castMessage, fontSize = 12.sp, lineHeight = 18.sp, color = FnColor.Alarm)
            }
        }
    }
}

/** 顶部：封面 + 歌名 / 歌手 + 上一首 / 播放暂停 / 下一首 */
@Composable
private fun CastHeader(vm: HdViewModel) {
    val track = vm.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        AlbumArt(
            track.palette,
            Modifier.size(78.dp),
            FnShape.Lg,
            coverUrl = OnlineAssets.coverUrl(track),
        )
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                track.title,
                fontSize = 17.sp,
                fontWeight = FontWeight.W700,
                color = FnColor.Fg,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(1.dp))
            Text(
                track.artist,
                fontSize = 12.sp,
                color = FnColor.Fg2,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(5.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                CastControl(Icons.Rounded.SkipPrevious, "上一首", 24.dp, onClick = { vm.previous() })
                Spacer(Modifier.width(10.dp))
                // 主播放键：玻璃圆钮，和 app 播放页 / 首页的圆形玻璃键同一套
                GlassIcon(onClick = { vm.toggle() }, size = 46.dp) {
                    Icon(
                        if (vm.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = if (vm.playing) "暂停" else "播放",
                        tint = FnColor.Fg,
                        modifier = Modifier.size(24.dp),
                    )
                }
                Spacer(Modifier.width(10.dp))
                CastControl(Icons.Rounded.SkipNext, "下一首", 24.dp, onClick = { vm.next() })
            }
        }
    }
}

@Composable
private fun CastControl(icon: ImageVector, desc: String, iconSize: Dp, onClick: () -> Unit) {
    Box(
        Modifier
            .size(40.dp)
            .clip(FnShape.Full)
            .clickable(interactionSource = null, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = desc, tint = FnColor.Fg, modifier = Modifier.size(iconSize))
    }
}

/** 进度条 + 当前时间 / 总时长：细轨道 + 小圆点；本机模式可点按 / 拖动跳转，流转模式只读（音箱端不支持远程 seek） */
@Composable
private fun CastProgress(vm: HdViewModel) {
    val dur = (vm.playerDurationMs.takeIf { it > 0L } ?: vm.current.durationMs).coerceAtLeast(0L)
    val pos = vm.positionMs.coerceIn(0L, dur.coerceAtLeast(1L))
    val frac = if (dur > 0L) (pos.toFloat() / dur).coerceIn(0f, 1f) else 0f
    val canSeek = !vm.castOn && dur > 0L
    var trackW by remember { mutableStateOf(0) }
    val seekAt: (Float) -> Unit = { x ->
        if (canSeek && trackW > 0) vm.seekTo((x / trackW).coerceIn(0f, 1f))
    }
    Column(Modifier.fillMaxWidth()) {
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(18.dp)
                .onSizeChanged { trackW = it.width }
                .pointerInput(canSeek) {
                    if (canSeek) detectTapGestures { off -> seekAt(off.x) }
                }
                .pointerInput(canSeek) {
                    if (canSeek) {
                        detectDragGestures(
                            onDragStart = { off -> seekAt(off.x) },
                            onDrag = { change, _ -> seekAt(change.position.x) },
                        )
                    }
                },
        ) {
            val cy = size.height / 2f
            val r = 3.5.dp.toPx()
            val left = r
            val right = size.width - r
            val w = (right - left).coerceAtLeast(0f)
            val trackH = 2.5.dp.toPx()
            drawRoundRect(
                color = FnColor.Fg.copy(alpha = 0.18f),
                topLeft = Offset(left, cy - trackH / 2f),
                size = Size(w, trackH),
                cornerRadius = CornerRadius(trackH / 2f),
            )
            if (w * frac > 0f) {
                drawRoundRect(
                    color = FnColor.Fg,
                    topLeft = Offset(left, cy - trackH / 2f),
                    size = Size(w * frac, trackH),
                    cornerRadius = CornerRadius(trackH / 2f),
                )
            }
            drawCircle(color = FnColor.Fg, radius = r, center = Offset(left + w * frac, cy))
        }
        Spacer(Modifier.height(1.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(formatTime(pos), fontSize = 11.sp, color = FnColor.Fg3)
            Text(formatTime(dur), fontSize = 11.sp, color = FnColor.Fg3)
        }
    }
}

/**
 * 胶囊音量条：浅色填充到当前音量，左侧喇叭图标。
 *  - 流转中：控制小爱音箱音量（拖动本地先行，松手提交 `POST /api/v1/cast/volume`，轮询回报校准）
 *  - 本机：控制平板媒体音量（映射系统 STREAM_MUSIC 档位）
 */
@Composable
private fun CastVolumeBar(vm: HdViewModel) {
    val castOn = vm.castOn
    val vol: Int? = if (castOn) vm.castVolume else vm.localVolume
    val enabled = !castOn || vol != null
    val frac = ((vol ?: 0).coerceIn(0, 100)) / 100f
    var trackW by remember { mutableStateOf(0) }
    val onChange: (Float) -> Unit = { x ->
        if (enabled && trackW > 0) {
            val v = ((x / trackW) * 100f).roundToInt().coerceIn(0, 100)
            if (vm.castOn) vm.onCastVolumeDrag(v) else vm.onLocalVolumeChange(v)
        }
    }
    Box(
        Modifier
            .fillMaxWidth()
            .height(38.dp)
            .clip(FnShape.Full)
            .background(FnColor.Fg.copy(alpha = 0.07f))
            .background(Glass.FillSoft)
            .border(1.dp, Glass.StrokePill, FnShape.Full)
            .onSizeChanged { trackW = it.width }
            .pointerInput(enabled, castOn) {
                detectTapGestures { off ->
                    onChange(off.x)
                    if (vm.castOn) vm.onCastVolumeDragEnd()
                }
            }
            .pointerInput(enabled, castOn) {
                detectDragGestures(
                    onDragStart = { off -> onChange(off.x) },
                    onDrag = { change, _ -> onChange(change.position.x) },
                    onDragEnd = { if (vm.castOn) vm.onCastVolumeDragEnd() },
                    onDragCancel = { if (vm.castOn) vm.onCastVolumeDragEnd() },
                )
            },
    ) {
        if (frac > 0f) {
            Box(
                Modifier
                    .fillMaxHeight()
                    .fillMaxWidth(frac)
                    .clip(FnShape.Full)
                    .background(CastVolumeFill)
                    .background(Glass.TopSheen)
                    .border(1.dp, Color.White.copy(alpha = 0.20f), FnShape.Full),
            )
        }
        val icon = when {
            vol == null -> Icons.AutoMirrored.Rounded.VolumeUp
            vol == 0 -> Icons.AutoMirrored.Rounded.VolumeOff
            vol < 50 -> Icons.AutoMirrored.Rounded.VolumeDown
            else -> Icons.AutoMirrored.Rounded.VolumeUp
        }
        Icon(
            icon,
            contentDescription = "音量",
            tint = if (frac >= 0.12f) FnColor.Container else FnColor.Fg2,
            modifier = Modifier
                .align(Alignment.CenterStart)
                .padding(start = 13.dp)
                .size(18.dp),
        )
    }
}

/** 输出设备列表：「本机」+ 小爱音箱（参考小米音频输出弹窗的卡片项） */
@Composable
private fun CastOutputList(vm: HdViewModel) {
    val st = vm.castState
    val lock = st?.castLock
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // 本机
        val localOn = !vm.castOn
        OutputItem(
            selected = localOn,
            title = "本机",
            subtitle = when {
                localOn -> "正在本机播放"
                vm.castMessage.contains("无法确认") || vm.castMessage.contains("保持静音") -> vm.castMessage
                else -> "切回本机播放"
            },
            icon = {
                Icon(
                    Icons.Rounded.Smartphone,
                    contentDescription = null,
                    tint = if (localOn) FnColor.Fg else FnColor.Fg2,
                    modifier = Modifier.size(22.dp),
                )
            },
            onClick = {
                if (vm.castOn) vm.castCancel() else vm.closeCastSheet()
            },
        )

        // 小爱音箱
        val speakerIcon: @Composable (Boolean) -> Unit = { sel ->
            Icon(
                Icons.Rounded.Speaker,
                contentDescription = null,
                tint = if (sel) FnColor.Fg else FnColor.Fg2,
                modifier = Modifier.size(22.dp),
            )
        }
        when {
            vm.castLoading && st == null -> OutputItem(
                selected = false,
                title = "小爱音箱",
                subtitle = "正在读取…",
                icon = { speakerIcon(false) },
                enabled = false,
                onClick = {},
            )
            st == null -> OutputItem(
                selected = false,
                title = "小爱音箱",
                subtitle = "读取失败，请检查服务端连接",
                icon = { speakerIcon(false) },
                enabled = false,
                onClick = {},
            )
            !st.loggedIn -> OutputItem(
                selected = false,
                title = "小爱音箱",
                subtitle = if (st.configured || st.account.isNotBlank()) {
                    "登录已失效 · 请在网页端「设置 → 小爱音箱」重新登录"
                } else {
                    "未绑定小米账号 · 请在网页端「设置 → 小爱音箱」扫码登录"
                },
                icon = { speakerIcon(false) },
                enabled = false,
                onClick = {},
            )
            st.deviceName.isBlank() -> OutputItem(
                selected = false,
                title = "小爱音箱",
                subtitle = "未选择音箱 · 请在网页端「设置 → 小爱音箱」选择",
                icon = { speakerIcon(false) },
                enabled = false,
                onClick = {},
            )
            else -> {
                val busyOther = lock?.busy == true && !lock.mine
                val on = vm.castOn
                val name = vm.castDeviceName.ifBlank { st.deviceName }
                val sub = when {
                    on && vm.castPlaying -> "正在播放 · ${vm.current.title}"
                    on -> "已暂停 · ${vm.current.title}"
                    vm.castBusy -> "推送中…"
                    busyOther -> "正由「${lock?.name?.ifBlank { "其他用户" }}」推送中"
                    else -> "点击推送当前曲目"
                }
                val subIcon: ImageVector? = when {
                    on && vm.castPlaying -> Icons.Rounded.PlayArrow
                    on -> Icons.Rounded.Pause
                    else -> null
                }
                OutputItem(
                    selected = on,
                    title = name,
                    subtitle = sub,
                    subtitleIcon = subIcon,
                    icon = { speakerIcon(on) },
                    enabled = !on && !vm.castBusy && !busyOther,
                    onClick = { if (!vm.castBusy && !busyOther) vm.castPushCurrent() },
                )
            }
        }
    }
}

/** 单个输出设备项：选中 = 白色柔光玻璃蒙皮 + 白字 + 品牌色对勾；未选中 = 弱玻璃底 + 方向性描边 */
@Composable
private fun OutputItem(
    selected: Boolean,
    title: String,
    subtitle: String,
    icon: @Composable () -> Unit,
    onClick: () -> Unit,
    enabled: Boolean = true,
    subtitleIcon: ImageVector? = null,
) {
    val shape = FnShape.Lg
    val fg = FnColor.Fg
    val subFg = if (selected) FnColor.Fg.copy(alpha = 0.72f) else FnColor.Fg3
    Row(
        Modifier
            .fillMaxWidth()
            .height(64.dp)
            .clip(shape)
            .then(
                if (selected) {
                    Modifier
                        .background(CastSelectedBg)
                        .background(Glass.FillStrong)
                        .background(Glass.TopSheen)
                        .border(1.dp, Color.White.copy(alpha = 0.42f), shape)
                } else {
                    Modifier
                        .background(Glass.FillSoft)
                        .background(Glass.TopSheen)
                        .border(1.dp, Glass.Stroke, shape)
                },
            )
            .clickable(enabled = enabled, interactionSource = null, indication = null, onClick = onClick)
            .padding(horizontal = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        icon()
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                title,
                fontSize = 16.sp,
                fontWeight = FontWeight.W600,
                color = if (enabled) fg else fg.copy(alpha = 0.55f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(1.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (subtitleIcon != null) {
                    Icon(
                        subtitleIcon,
                        contentDescription = null,
                        tint = subFg,
                        modifier = Modifier.size(12.dp),
                    )
                    Spacer(Modifier.width(3.dp))
                }
                Text(
                    subtitle,
                    fontSize = 12.sp,
                    color = subFg,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (selected) {
            Spacer(Modifier.width(8.dp))
            Box(
                Modifier
                    .size(20.dp)
                    .clip(FnShape.Full)
                    .background(FnColor.Brand),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Rounded.Check,
                    contentDescription = "当前输出",
                    tint = Color.White,
                    modifier = Modifier.size(13.dp),
                )
            }
        }
    }
}
