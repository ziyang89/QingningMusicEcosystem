package com.qingning.eco.qr

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.qingning.eco.client.QnBackend
import com.qingning.eco.client.QrLoginFlow

// ---- 本地样式常量：与平板 / 车机两端的 FnColor / FnShape / Glass 取值一致（共享模块不依赖各端主题包）----
private val Fg = Color(0xFFF1E9EC)
private val Fg2 = Color(0xFFB9AEB3)
private val Fg3 = Color(0xFF847A80)
private val Mint = Color(0xFFA9D8C7)
private val Alarm = Color(0xFFFFB4AB)
private val ShapeXl = RoundedCornerShape(28.dp)
private val ShapeFull = RoundedCornerShape(percent = 50)
private val GlassFill = Brush.verticalGradient(
    0.0f to Color.White.copy(alpha = 0.105f),
    0.55f to Color.White.copy(alpha = 0.062f),
    1.0f to Color.White.copy(alpha = 0.040f),
)
private val GlassFillSoft = Brush.verticalGradient(
    0.0f to Color.White.copy(alpha = 0.072f),
    1.0f to Color.White.copy(alpha = 0.030f),
)
private val GlassStroke = Brush.linearGradient(
    0.00f to Color.White.copy(alpha = 0.30f),
    0.28f to Color.White.copy(alpha = 0.085f),
    0.62f to Color.White.copy(alpha = 0.045f),
    1.00f to Color.White.copy(alpha = 0.075f),
)
private val GlassTopSheen = Brush.verticalGradient(
    0.0f to Color.White.copy(alpha = 0.085f),
    0.30f to Color.White.copy(alpha = 0.018f),
    1.0f to Color.Transparent,
)

/**
 * 手机扫码登录弹层（平板 / 车机共用，服务端统一扫码登录 0.3.12 / 0.3.13）：
 * 按连接页「服务器地址」里的 [serverHost] 向服务端申请一次性登录码并展示二维码 → 轮询等待手机端
 * 「我的 → 扫一扫」确认授权 → 服务端签发会话 token 后经 [onToken] 交给调用方登录（密码不经过本机）。
 *
 * - 出码 / 轮询 / 本地到期自动换新码 / 取消或离开时撤销旧码 全部由 qn-client 的 [QrLoginFlow] 负责
 * - 状态：pending（等待扫码）→ scanned（已扫码，请在手机上确认）→ approved；denied / expired / error 有独立提示
 */
@Composable
fun QrLoginDialog(
    serverHost: String,
    kind: String,
    deviceName: String,
    onToken: (base: String, token: String, user: String) -> Unit,
    onDismiss: () -> Unit,
    logTag: String = "FnHd",
) {
    var tick by remember { mutableStateOf(0) }
    var stage by remember { mutableStateOf("creating") }
    var qrContent by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("正在生成登录二维码…") }
    var approver by remember { mutableStateOf("") }
    var base by remember { mutableStateOf("") }

    LaunchedEffect(tick) {
        stage = "creating"
        qrContent = ""
        approver = ""
        message = "正在生成登录二维码…"
        val b = QnBackend.candidateBase(serverHost)
        if (b.isBlank()) {
            stage = "error"
            message = "请先填写服务器地址（例如 192.168.5.6:58300），再点「手机扫码登录」"
            return@LaunchedEffect
        }
        if (!QnBackend.probeHealth(b)) {
            stage = "error"
            message = "未找到青柠音乐服务端，请检查地址与端口（默认 58300）"
            return@LaunchedEffect
        }
        base = b
        // 未登录的临时后端：只用来调公开接口（生成登录码 / 轮询 / 撤销），不持有任何账号 token
        val api = QnBackend().apply { configure(b, null) }
        QrLoginFlow(api = api, kind = kind, deviceName = deviceName).run { st ->
            when (st) {
                is QrLoginFlow.State.Pending -> {
                    // 日志只记登录码前 8 位（与服务端日志一致，避免完整登录码留在 logcat 里被抢先使用）
                    android.util.Log.i(logTag, "qr login code=${st.code.take(8)}… base=$b kind=$kind")
                    qrContent = st.qr
                    stage = "pending"
                    message = ""
                    approver = ""
                }
                is QrLoginFlow.State.Scanned -> {
                    stage = "scanned"
                    approver = st.approver
                }
                is QrLoginFlow.State.Expired -> {
                    qrContent = ""
                    stage = "expired"
                    message = "二维码已过期，正在刷新…"
                }
                is QrLoginFlow.State.Approved -> {
                    stage = "approved"
                    onToken(b, st.token, st.username)
                    onDismiss()
                }
                is QrLoginFlow.State.Denied -> {
                    qrContent = ""
                    stage = "denied"
                    message = st.message
                }
                is QrLoginFlow.State.Error -> {
                    qrContent = ""
                    stage = "error"
                    message = st.message
                }
            }
        }
    }

    val statusText = when (stage) {
        "pending" -> "等待手机扫码…"
        "scanned" -> "已扫码，请在手机上确认登录" + if (approver.isNotBlank()) "（$approver）" else ""
        "approved" -> "已确认，正在登录…"
        else -> message.ifBlank { "正在生成登录二维码…" }
    }
    val ok = stage == "scanned" || stage == "approved"
    val bad = stage == "error" || stage == "denied" || stage == "expired"
    val tint = when {
        ok -> Mint
        bad -> Alarm
        else -> Fg2
    }

    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .width(540.dp)
                .clip(ShapeXl)
                .background(Color(0xFF17131A))
                .border(1.dp, GlassStroke, ShapeXl)
                .padding(horizontal = 30.dp, vertical = 26.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("手机扫码登录", fontSize = 24.sp, fontWeight = FontWeight.W700, color = Fg)
            Spacer(Modifier.height(6.dp))
            Text(
                "打开青柠音乐手机端「我的」右上角的扫一扫，扫描下方二维码并在手机上确认登录。",
                fontSize = 13.sp,
                lineHeight = 20.sp,
                color = Fg2,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(16.dp))
            Box(
                Modifier
                    .size(208.dp)
                    .clip(ShapeXl)
                    .background(Color(0xFFF7F3F4))
                    .padding(12.dp),
                contentAlignment = Alignment.Center,
            ) {
                val showQr = qrContent.isNotBlank() && stage != "error" && stage != "denied" && stage != "expired"
                if (showQr) {
                    QrCodeView(qrContent, Modifier.fillMaxSize())
                } else {
                    Text(
                        message.ifBlank { "正在生成二维码…" },
                        color = Color(0xFF141016),
                        fontSize = 12.5.sp,
                        lineHeight = 19.sp,
                        textAlign = TextAlign.Center,
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            Text(
                base.removePrefix("http://").removePrefix("https://").ifBlank { "—" },
                fontSize = 12.sp,
                color = Fg3,
                maxLines = 1,
            )
            Spacer(Modifier.height(14.dp))
            Row(
                Modifier
                    .height(36.dp)
                    .background(if (ok) SolidColor(Color(0x24A9D8C7)) else GlassFillSoft, ShapeFull)
                    .border(1.dp, if (ok) SolidColor(Mint.copy(alpha = 0.4f)) else GlassStroke, ShapeFull)
                    .padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(8.dp).background(tint, ShapeFull))
                Spacer(Modifier.width(8.dp))
                Text(statusText, fontSize = 13.5.sp, fontWeight = FontWeight.W600, color = tint, maxLines = 1)
            }
            Spacer(Modifier.height(18.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                QrDialogButton(
                    text = "刷新二维码",
                    enabled = stage != "creating" && stage != "approved",
                    onClick = { tick++ },
                )
                QrDialogButton(text = "取消", enabled = stage != "approved", onClick = onDismiss)
            }
            Spacer(Modifier.height(10.dp))
            Text(
                "账号密码只在手机上输入，不经过这台设备；登录码 120 秒内有效、扫一次即失效",
                fontSize = 11.5.sp,
                color = Fg3,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun QrDialogButton(text: String, enabled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .height(50.dp)
            .width(164.dp)
            .clip(ShapeFull)
            .background(GlassFill)
            .background(GlassTopSheen)
            .border(1.dp, GlassStroke, ShapeFull)
            .clickable(enabled = enabled) { onClick() },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            fontSize = 15.sp,
            fontWeight = FontWeight.W600,
            color = if (enabled) Fg else Fg3,
        )
    }
}
