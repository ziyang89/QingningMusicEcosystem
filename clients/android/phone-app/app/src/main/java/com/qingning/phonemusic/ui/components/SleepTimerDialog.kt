package com.qingning.phonemusic.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Timer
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.qingning.phonemusic.ui.theme.FnColor
import com.qingning.phonemusic.ui.theme.FnShape
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 快捷时长（分钟） */
private val SleepQuickMinutes = listOf(15, 30, 45, 60, 90, 120)

/** 自定义时长：每次步进 5 分钟，可输入范围 1–720 */
private const val SleepStepMinutes = 5
private const val SleepMinMinutes = 1
private const val SleepMaxMinutes = 720

/** 设计稿色值（居中玻璃弹窗） */
private val SleepCardBg = Color(0xFF1B161D)
private val SleepOnBrand = Color(0xFF2B060E)
private val SleepText = Color(0xFFE6DCE0)
private val SleepDanger = Color(0xFFFFB4AB)
private val SleepDangerSoft = Color(0xFFFF8A9B)
private val SleepGradTop = Color(0xFFFF6079)
private val SleepBarEnd = Color(0xFFFF8A9B)

/**
 * 定时关闭弹窗（手机 + 平板共用同一套版式与规则；平板把 [width] 传 452dp 居中）：
 * 居中玻璃卡片（28dp 圆角）→ 头部（Timer 图标 + 标题 + 副标题 + ×）→ 状态卡（未开启 / 倒计时剩余时间 + 结束时刻 + 进度条 /
 * 播完当前歌曲模式 + 歌曲进度）→ 快捷时长 3×2 →「播完当前歌曲后退出」整行单选 → 自定义时长（−/+ 5 分钟，可直接输入）+「开始」→
 * 底部「取消定时」（仅开启时）+「完成」。
 * 点快捷时长 / 播完当前歌曲 / 自定义「开始」立即生效，弹窗不关闭；「完成」/ × / 点遮罩只关弹窗，不影响计时。
 * 独立 Dialog 窗口承载：不受播放页整屏 pointerInput 拦截，冷启动打开就能点。
 */
@Composable
fun SleepTimerDialog(
    timerOn: Boolean,
    afterTrack: Boolean,
    customUsing: Boolean,
    presetMin: Int,
    untilMs: Long,
    totalMs: Long,
    leftMs: Long,
    customMin: Int,
    trackTitle: String,
    trackProgress: Float,
    trackDurationText: String,
    onQuickMin: (Int) -> Unit,
    onAfterTrack: () -> Unit,
    onStepCustom: (Int) -> Unit,
    onCustomMinChange: (Int) -> Unit,
    onStartCustom: (Int) -> Unit,
    onCancel: () -> Unit,
    onDismiss: () -> Unit,
    width: Dp? = null,
) {
    // 「使用中」只在当前计时确实由自定义时长启动、且步进值没被改动时成立；
    // 改动步进 / 输入新数字后「开始」恢复可点，可随时用新值重新计时（旧计时继续走到被替换）
    val customInUse = timerOn && !afterTrack && customUsing && presetMin == customMin

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            Modifier.fillMaxSize().imePadding(),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                Modifier
                    .then(
                        if (width != null) Modifier.width(width)
                        else Modifier.padding(horizontal = 24.dp).fillMaxWidth()
                    )
                    .clip(FnShape.Xl)
                    .background(SleepCardBg.copy(alpha = 0.97f))
                    .background(Glass.Fill)
                    .background(Glass.TopSheen)
                    .border(1.dp, Glass.Stroke, FnShape.Xl)
                    .verticalScroll(rememberScrollState())
                    .padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 18.dp),
            ) {
                SleepHeader(onDismiss)
                Spacer(Modifier.height(14.dp))
                when {
                    afterTrack -> SleepAfterTrackCard(trackProgress, trackDurationText)
                    timerOn && untilMs > 0L -> SleepCountdownCard(untilMs, totalMs, leftMs)
                    else -> SleepOffCard()
                }
                Spacer(Modifier.height(14.dp))
                SleepSectionLabel("快捷时长", "点一下立即生效")
                SleepQuickGrid(
                    selectedMin = if (timerOn && !afterTrack && !customUsing) presetMin else 0,
                    onPick = onQuickMin,
                )
                Spacer(Modifier.height(10.dp))
                SleepAfterTrackRow(
                    selected = afterTrack,
                    trackTitle = trackTitle,
                    onClick = onAfterTrack,
                )
                Spacer(Modifier.height(12.dp))
                SleepSectionLabel("自定义时长", "1–720 分钟，可点数字直接输入")
                SleepCustomRow(
                    customMin = customMin,
                    using = customInUse,
                    onStep = onStepCustom,
                    onMinChange = onCustomMinChange,
                    onStart = onStartCustom,
                )
                Spacer(Modifier.height(14.dp))
                SleepFoot(
                    timerOn = timerOn,
                    onCancel = onCancel,
                    onDismiss = onDismiss,
                )
            }
        }
    }
}

/** 头部：品牌红 Timer 图标 + 「定时关闭 / 到点后自动退出青柠音乐」+ 圆形关闭键（命中区 48dp） */
@Composable
private fun SleepHeader(onDismiss: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        val icoShape = RoundedCornerShape(13.dp)
        Box(
            Modifier
                .size(42.dp)
                .clip(icoShape)
                .background(FnColor.Brand.copy(alpha = 0.14f))
                .border(1.dp, FnColor.Brand.copy(alpha = 0.35f), icoShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Rounded.Timer, null, tint = FnColor.Brand, modifier = Modifier.size(21.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text("定时关闭", fontSize = 18.sp, fontWeight = FontWeight.W700, color = FnColor.Fg)
            Text(
                "到点后自动退出青柠音乐",
                fontSize = 11.5.sp,
                color = FnColor.Fg3,
                modifier = Modifier.padding(top = 3.dp),
            )
        }
        Box(
            Modifier
                .size(48.dp)
                .clip(FnShape.Full)
                .clickable(interactionSource = null, indication = null, onClick = onDismiss),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier
                    .size(32.dp)
                    .clip(FnShape.Full)
                    .background(Color.White.copy(alpha = 0.06f))
                    .border(1.dp, Color.White.copy(alpha = 0.12f), FnShape.Full),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Rounded.Close, "关闭", tint = FnColor.Fg2, modifier = Modifier.size(14.dp))
            }
        }
    }
}

/** 状态卡：未开启 */
@Composable
private fun SleepOffCard() {
    val shape = RoundedCornerShape(20.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(Color.White.copy(alpha = 0.045f))
            .border(1.dp, Color.White.copy(alpha = 0.075f), shape)
            .padding(horizontal = 14.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(36.dp)
                .clip(FnShape.Full)
                .background(Color.White.copy(alpha = 0.06f))
                .border(1.dp, Color.White.copy(alpha = 0.08f), FnShape.Full),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Rounded.Bedtime, null, tint = FnColor.Fg2, modifier = Modifier.size(18.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column {
            Text("未开启", fontSize = 14.sp, fontWeight = FontWeight.W600, color = FnColor.Fg)
            Text(
                "选一个时长，到点自动退出应用",
                fontSize = 11.5.sp,
                color = FnColor.Fg3,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
    }
}

/** 状态卡：倒计时中（剩余时间大字 + 结束时刻 + 进度条） */
@Composable
private fun SleepCountdownCard(untilMs: Long, totalMs: Long, leftMs: Long) {
    val shape = RoundedCornerShape(20.dp)
    val left = leftMs.coerceAtLeast(0L)
    val fraction = if (totalMs > 0L) left.toFloat() / totalMs else 0f
    val totalMin = ((totalMs + 30_000L) / 60_000L).toInt().coerceAtLeast(1)
    val endText = remember(untilMs) { SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(untilMs)) }
    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(
                Brush.verticalGradient(
                    0f to FnColor.Brand.copy(alpha = 0.13f),
                    0.55f to FnColor.Brand.copy(alpha = 0.045f),
                    1f to Color.White.copy(alpha = 0.035f),
                )
            )
            .border(1.dp, FnColor.Brand.copy(alpha = 0.30f), shape)
            .padding(start = 14.dp, end = 14.dp, top = 14.dp, bottom = 13.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("剩余时间", fontSize = 11.sp, fontWeight = FontWeight.W600, letterSpacing = 0.6.sp, color = FnColor.Fg2)
            Text("$endText 自动退出 · $totalMin 分钟", fontSize = 11.5.sp, color = FnColor.Fg2)
        }
        Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.Bottom) {
            Text(
                formatSleepClock(left),
                fontSize = 38.sp,
                lineHeight = 38.sp,
                fontWeight = FontWeight.W700,
                color = FnColor.Fg,
                modifier = Modifier.alignByBaseline(),
            )
            Spacer(Modifier.width(8.dp))
            Text("后自动退出", fontSize = 12.sp, color = FnColor.Fg2, modifier = Modifier.alignByBaseline())
        }
        SleepProgressBar(fraction, Modifier.padding(top = 11.dp))
    }
}

/** 状态卡：播完当前歌曲模式（模式名 + 当前歌曲时长 + 歌曲进度） */
@Composable
private fun SleepAfterTrackCard(progress: Float, durationText: String) {
    val shape = RoundedCornerShape(20.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(
                Brush.verticalGradient(
                    0f to FnColor.Brand.copy(alpha = 0.13f),
                    0.55f to FnColor.Brand.copy(alpha = 0.045f),
                    1f to Color.White.copy(alpha = 0.035f),
                )
            )
            .border(1.dp, FnColor.Brand.copy(alpha = 0.30f), shape)
            .padding(start = 14.dp, end = 14.dp, top = 14.dp, bottom = 13.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("当前模式", fontSize = 11.sp, fontWeight = FontWeight.W600, letterSpacing = 0.6.sp, color = FnColor.Fg2)
            Text("当前歌曲 $durationText", fontSize = 11.5.sp, color = FnColor.Fg2)
        }
        Text(
            "播完当前歌曲后退出",
            fontSize = 24.sp,
            lineHeight = 30.sp,
            fontWeight = FontWeight.W700,
            color = FnColor.Fg,
            modifier = Modifier.padding(top = 6.dp),
        )
        SleepProgressBar(progress, Modifier.padding(top = 11.dp))
    }
}

@Composable
private fun SleepProgressBar(fraction: Float, modifier: Modifier = Modifier) {
    Box(
        modifier
            .fillMaxWidth()
            .height(4.dp)
            .clip(FnShape.Full)
            .background(Color.White.copy(alpha = 0.10f)),
    ) {
        Box(
            Modifier
                .fillMaxWidth(fraction.coerceIn(0f, 1f))
                .height(4.dp)
                .clip(FnShape.Full)
                .background(Brush.horizontalGradient(listOf(FnColor.Brand, SleepBarEnd))),
        )
    }
}

@Composable
private fun SleepSectionLabel(title: String, hint: String) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 2.dp)
            .padding(bottom = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, fontSize = 11.5.sp, fontWeight = FontWeight.W600, letterSpacing = 0.4.sp, color = FnColor.Fg3)
        Text(hint, fontSize = 11.sp, color = FnColor.Fg3)
    }
}

/** 快捷时长 3×2：点一下立即生效 */
@Composable
private fun SleepQuickGrid(selectedMin: Int, onPick: (Int) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SleepQuickMinutes.chunked(3).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { m ->
                    SleepQuickButton(m, m == selectedMin, Modifier.weight(1f)) { onPick(m) }
                }
            }
        }
    }
}

@Composable
private fun SleepQuickButton(minutes: Int, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    val bg = if (selected) {
        Brush.verticalGradient(listOf(SleepGradTop, FnColor.Brand))
    } else {
        Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.085f), Color.White.copy(alpha = 0.035f)))
    }
    val borderColor = if (selected) Color.White.copy(alpha = 0.28f) else Color.White.copy(alpha = 0.10f)
    val fg = if (selected) SleepOnBrand else SleepText
    val sub = if (selected) SleepOnBrand.copy(alpha = 0.65f) else FnColor.Fg3
    Row(
        modifier
            .height(44.dp)
            .clip(shape)
            .background(bg)
            .border(1.dp, borderColor, shape)
            .clickable(interactionSource = null, indication = null, onClick = onClick),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("$minutes", fontSize = 13.5.sp, fontWeight = FontWeight.W600, color = fg)
        Spacer(Modifier.width(5.dp))
        Text("分钟", fontSize = 11.sp, color = sub)
    }
}

/** 「播完当前歌曲后退出」整行单选 */
@Composable
private fun SleepAfterTrackRow(selected: Boolean, trackTitle: String, onClick: () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    val bg = if (selected) {
        Brush.verticalGradient(listOf(FnColor.Brand.copy(alpha = 0.16f), FnColor.Brand.copy(alpha = 0.06f)))
    } else {
        Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.075f), Color.White.copy(alpha = 0.03f)))
    }
    val borderColor = if (selected) FnColor.Brand.copy(alpha = 0.45f) else Color.White.copy(alpha = 0.10f)
    Row(
        Modifier
            .fillMaxWidth()
            .height(50.dp)
            .clip(shape)
            .background(bg)
            .border(1.dp, borderColor, shape)
            .clickable(interactionSource = null, indication = null, onClick = onClick)
            .padding(start = 13.dp, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val ticShape = RoundedCornerShape(10.dp)
        Box(
            Modifier
                .size(32.dp)
                .clip(ticShape)
                .background(if (selected) FnColor.Brand.copy(alpha = 0.16f) else Color.White.copy(alpha = 0.07f))
                .border(
                    1.dp,
                    if (selected) FnColor.Brand.copy(alpha = 0.35f) else Color.White.copy(alpha = 0.08f),
                    ticShape,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Rounded.MusicNote,
                null,
                tint = if (selected) FnColor.Brand else FnColor.Fg2,
                modifier = Modifier.size(17.dp),
            )
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text("播完当前歌曲后退出", fontSize = 13.5.sp, fontWeight = FontWeight.W600, color = SleepText)
            Text(
                if (trackTitle.isNotBlank()) "当前：$trackTitle" else "当前歌曲播完即退出",
                fontSize = 11.sp,
                color = FnColor.Fg3,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 1.dp),
            )
        }
        Box(
            Modifier
                .size(20.dp)
                .clip(FnShape.Full)
                .background(if (selected) FnColor.Brand else Color.Transparent)
                .border(1.6.dp, if (selected) FnColor.Brand else Color.White.copy(alpha = 0.25f), FnShape.Full),
            contentAlignment = Alignment.Center,
        ) {
            if (selected) Icon(Icons.Rounded.Check, null, tint = SleepOnBrand, modifier = Modifier.size(12.dp))
        }
    }
}

/** 自定义时长：−/+ 每次 5 分钟，点数字可直接输入（1–720，失焦/开始时钳制）+「开始 / 使用中」 */
@Composable
private fun SleepCustomRow(
    customMin: Int,
    using: Boolean,
    onStep: (Int) -> Unit,
    onMinChange: (Int) -> Unit,
    onStart: (Int) -> Unit,
) {
    var text by remember { mutableStateOf(customMin.toString()) }
    val focusManager = LocalFocusManager.current

    // 步进（−/+）或输入合法值改了 VM 里的分钟数 → 输入框跟着同步
    LaunchedEffect(customMin) {
        if (text.toIntOrNull() != customMin) text = customMin.toString()
    }

    fun clampText(): Int {
        val v = (text.toIntOrNull() ?: SleepMinMinutes).coerceIn(SleepMinMinutes, SleepMaxMinutes)
        text = v.toString()
        return v
    }

    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            Modifier
                .weight(1f)
                .height(46.dp)
                .clip(FnShape.Full)
                .background(
                    Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.10f), Color.White.copy(alpha = 0.045f)))
                )
                .border(
                    1.dp,
                    if (using) FnColor.Brand.copy(alpha = 0.5f) else Color.White.copy(alpha = 0.13f),
                    FnShape.Full,
                )
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SleepStepButton(Icons.Rounded.Remove, "减少 5 分钟", enabled = customMin > SleepMinMinutes) {
                onStep(-SleepStepMinutes)
            }
            Row(
                Modifier.weight(1f),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BasicTextField(
                    value = text,
                    onValueChange = { raw ->
                        val digits = raw.filter { it.isDigit() }.take(3)
                        text = digits
                        val v = digits.toIntOrNull()
                        if (v != null && v in SleepMinMinutes..SleepMaxMinutes) onMinChange(v)
                    },
                    singleLine = true,
                    textStyle = TextStyle(
                        color = FnColor.Fg,
                        fontSize = 19.sp,
                        fontWeight = FontWeight.W700,
                        textAlign = TextAlign.Center,
                    ),
                    cursorBrush = SolidColor(FnColor.Brand),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
                    modifier = Modifier
                        .width(62.dp)
                        .onFocusChanged { state ->
                            // 失焦时把输入规整并钳制回 1–720（清空 → 1，超上限 → 720，去掉前导 0）
                            if (!state.isFocused) {
                                val v = clampText()
                                if (v != customMin) onMinChange(v)
                            }
                        },
                )
                Text("分钟", fontSize = 12.sp, color = FnColor.Fg2, modifier = Modifier.padding(start = 4.dp))
            }
            SleepStepButton(Icons.Rounded.Add, "增加 5 分钟", enabled = customMin < SleepMaxMinutes) {
                onStep(SleepStepMinutes)
            }
        }
        SleepGoButton(using = using) {
            if (!using) {
                val v = clampText()
                focusManager.clearFocus()
                onStart(v)
            }
        }
    }
}

@Composable
private fun SleepStepButton(icon: ImageVector, desc: String, enabled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .size(38.dp)
            .clip(FnShape.Full)
            .clickable(enabled = enabled, interactionSource = null, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            icon,
            desc,
            tint = if (enabled) FnColor.Fg else FnColor.Fg.copy(alpha = 0.3f),
            modifier = Modifier.size(16.dp),
        )
    }
}

@Composable
private fun SleepGoButton(using: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .height(46.dp)
            .clip(FnShape.Full)
            .then(
                if (using) {
                    Modifier
                        .background(FnColor.Brand.copy(alpha = 0.16f))
                        .border(1.dp, FnColor.Brand.copy(alpha = 0.4f), FnShape.Full)
                } else {
                    Modifier.background(Brush.verticalGradient(listOf(SleepGradTop, FnColor.Brand)))
                }
            )
            .clickable(enabled = !using, interactionSource = null, indication = null, onClick = onClick)
            .padding(horizontal = 18.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            if (using) "使用中" else "开始",
            fontSize = 13.sp,
            fontWeight = FontWeight.W700,
            color = if (using) SleepDangerSoft else SleepOnBrand,
        )
    }
}

/** 底部：「取消定时」（仅已开启时出现）+「完成」 */
@Composable
private fun SleepFoot(timerOn: Boolean, onCancel: () -> Unit, onDismiss: () -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (timerOn) {
            Box(
                Modifier
                    .weight(1f)
                    .height(46.dp)
                    .clip(FnShape.Full)
                    .background(SleepDanger.copy(alpha = 0.07f))
                    .border(1.dp, SleepDanger.copy(alpha = 0.35f), FnShape.Full)
                    .clickable(interactionSource = null, indication = null, onClick = onCancel),
                contentAlignment = Alignment.Center,
            ) {
                Text("取消定时", fontSize = 14.sp, fontWeight = FontWeight.W600, color = SleepDanger)
            }
        }
        Box(
            Modifier
                .weight(1.2f)
                .height(46.dp)
                .clip(FnShape.Full)
                .background(Brush.verticalGradient(listOf(SleepGradTop, FnColor.Brand)))
                .clickable(interactionSource = null, indication = null, onClick = onDismiss),
            contentAlignment = Alignment.Center,
        ) {
            Text("完成", fontSize = 14.sp, fontWeight = FontWeight.W600, color = SleepOnBrand)
        }
    }
}

/** 剩余时间 → mm:ss（向上取整秒；≥ 100 分钟时分钟位自然变成 3 位） */
private fun formatSleepClock(ms: Long): String {
    val total = ((ms + 999L) / 1000L).coerceAtLeast(0L)
    val m = total / 60
    val s = total % 60
    return (if (m < 10) "0$m" else "$m") + ":" + (if (s < 10) "0$s" else "$s")
}
