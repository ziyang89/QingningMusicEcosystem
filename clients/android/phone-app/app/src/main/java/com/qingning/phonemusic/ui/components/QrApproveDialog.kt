package com.qingning.phonemusic.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.Lan
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.qingning.eco.client.QrLoginScan
import com.qingning.phonemusic.ui.theme.FnColor
import com.qingning.phonemusic.ui.theme.FnShape
import kotlinx.coroutines.delay

/** 扫一扫得到的待确认登录：登录码 + 服务端返回的发起端信息（设备名 / 类型 / IP / 剩余有效期） */
data class QrLoginTicket(val code: String, val scan: QrLoginScan)

/** 发起端类型 → 中文名（服务端 kind：web / tv / windows / tablet / car） */
fun qrKindLabel(kind: String): String = when (kind.trim().lowercase()) {
    "web" -> "网页版"
    "tv" -> "电视端"
    "windows" -> "Windows 桌面端"
    "tablet", "pad", "hd" -> "平板端"
    "car" -> "车机端"
    else -> if (kind.isBlank()) "其他设备" else kind.trim()
}

/**
 * 扫码登录确认框：告诉用户「哪台设备在请求登录、用哪个账号」，由用户决定确认还是拒绝。
 * 确认后服务端给发起端签发与密码登录等价的会话；拒绝则发起端立刻看到「已拒绝」。
 */
@Composable
fun QrApproveDialog(
    ticket: QrLoginTicket,
    account: String,
    busy: Boolean,
    error: String,
    onApprove: () -> Unit,
    onDeny: () -> Unit,
    onDismiss: () -> Unit,
) {
    val s = ticket.scan
    // 有效期倒计时：按扫码时服务端给的剩余秒数本地每秒递减，到 0 后显示「已过期」并禁用确认（避免停留久了点确认才报 404）
    var remain by remember(ticket) { mutableStateOf(s.expiresIn.coerceAtLeast(0)) }
    LaunchedEffect(ticket) {
        val deadline = SystemClock.elapsedRealtime() + s.expiresIn.coerceAtLeast(0) * 1000L
        remain = s.expiresIn.coerceAtLeast(0)
        while (remain > 0) {
            delay(250L)
            remain = ((deadline - SystemClock.elapsedRealtime()) / 1000L).toInt().coerceAtLeast(0)
        }
    }
    val expired = remain <= 0
    Dialog(
        onDismissRequest = { if (!busy) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Column(
            Modifier
                .padding(horizontal = 24.dp)
                .fillMaxWidth()
                .clip(FnShape.Xl)
                .background(Color(0xFF1B161D).copy(alpha = 0.97f))
                .background(Glass.Fill)
                .background(Glass.TopSheen)
                .border(1.dp, Glass.Stroke, FnShape.Xl)
                .padding(20.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(40.dp)
                        .clip(FnShape.Full)
                        .background(FnColor.Brand.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Rounded.QrCodeScanner, contentDescription = null, tint = FnColor.Brand, modifier = Modifier.size(21.dp))
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("确认授权登录", fontSize = 17.sp, fontWeight = FontWeight.W700, color = FnColor.Fg)
                    Text("青柠音乐 · 扫码登录", fontSize = 12.sp, color = FnColor.Fg3)
                }
            }
            Spacer(Modifier.height(14.dp))

            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(FnShape.Lg)
                    .background(Glass.FillSoft)
                    .border(1.dp, Glass.Stroke, FnShape.Lg)
                    .padding(horizontal = 14.dp, vertical = 4.dp),
            ) {
                QrInfoRow(Icons.Rounded.Devices, "请求登录的设备", s.device.ifBlank { qrKindLabel(s.kind) })
                QrInfoRow(Icons.Rounded.QrCodeScanner, "类型", qrKindLabel(s.kind))
                QrInfoRow(Icons.Rounded.Lan, "来源地址", s.ip.ifBlank { "未知" })
                QrInfoRow(
                    Icons.Rounded.Schedule,
                    "有效期",
                    if (expired) "已过期，请重新扫码" else "还剩 $remain 秒",
                )
            }

            Spacer(Modifier.height(12.dp))
            Text(
                "确认后，这台设备将以「${account.ifBlank { "当前账号" }}」的身份登录你的音乐库。" +
                    "如果不是你本人在操作，请点「拒绝」。",
                fontSize = 13.sp,
                lineHeight = 21.sp,
                color = FnColor.Fg2,
            )
            if (error.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                Text(error, fontSize = 12.5.sp, lineHeight = 19.sp, color = FnColor.Alarm)
            }
            Spacer(Modifier.height(16.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(10.dp)) {
                FnChip(
                    "拒绝",
                    modifier = Modifier.weight(1f),
                    tone = ChipTone.White,
                    height = 40.dp,
                    fontSize = 13.sp,
                    onClick = if (busy) null else onDeny,
                )
                FnChip(
                    when {
                        busy -> "授权中…"
                        expired -> "已过期"
                        else -> "确认登录"
                    },
                    modifier = Modifier.weight(1f),
                    tone = ChipTone.Brand,
                    height = 40.dp,
                    fontSize = 13.sp,
                    onClick = if (busy || expired) null else onApprove,
                )
            }
        }
    }
}

@Composable
private fun QrInfoRow(icon: ImageVector, label: String, value: String) {
    Row(
        Modifier
            .fillMaxWidth()
            .height(42.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = FnColor.Fg3, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(9.dp))
        Text(label, fontSize = 12.5.sp, color = FnColor.Fg3, modifier = Modifier.weight(1f))
        Text(value, fontSize = 13.sp, fontWeight = FontWeight.W600, color = FnColor.Fg, maxLines = 1)
    }
}
