package com.qingning.tvmusic.ui.screens

import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.qingning.eco.client.QnBackend
import com.qingning.eco.client.QrLoginCreate
import com.qingning.eco.client.QrLoginFlow
import com.qingning.eco.client.UdpDiscovery
import com.qingning.tvmusic.R
import com.qingning.tvmusic.data.LibraryRepository
import com.qingning.tvmusic.data.model.LinkState
import com.qingning.tvmusic.ui.TvPillButton
import com.qingning.tvmusic.ui.TvViewModel
import com.qingning.tvmusic.ui.components.Glass
import com.qingning.eco.qr.QrCodeView
import com.qingning.tvmusic.ui.theme.FnColor
import com.qingning.tvmusic.ui.theme.FnShape
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/** TV 端扫码登录（服务端统一扫码登录，0.3.12）的状态机 */
private data class TvQrState(
    val stage: String = "resolving", // resolving / pending / scanned / approved / expired / denied / error / noserver
    val base: String = "",
    val content: String = "",
    val message: String = "",
    val approver: String = "",
)

/** 扫码登录的候选服务端：先试上次保存的地址，再试局域网 UDP 发现（同 Wi-Fi，局域网线路优先） */
private suspend fun qrServerCandidates(savedHost: String): List<String> {
    val candidates = LinkedHashSet<String>()
    if (savedHost.isNotBlank()) {
        QnBackend.candidateBase(savedHost).takeIf { it.isNotBlank() }?.let { candidates += it }
    }
    val lanFirst = runCatching { UdpDiscovery.discover() }.getOrDefault(emptyList())
        .sortedBy { if (it.kind == "lan") 0 else 1 }
    for (ep in lanFirst) {
        val b = QnBackend.candidateBase(ep.url)
        if (b.isNotBlank()) candidates += b
    }
    return candidates.toList()
}

/**
 * 电视连接页：
 * - 默认「手机扫码登录」：电视用服务端统一扫码登录接口（`POST /api/v1/auth/qr`，kind=tv）出一次性登录二维码，
 *   手机端已登录后「我的 → 扫一扫」确认授权，服务端给电视签发会话 token，电视自动登录进首页；
 *   **账号密码只在手机上输入，不经过电视，二维码里也不含任何账号信息**（120 秒有效、扫一次即失效）。
 * - 服务器地址来源：上次保存的地址 → 局域网 UDP 发现（同 Wi-Fi），也可切「手动输入」兜底。
 * - 只连青柠音乐服务端（默认端口 58300，支持 http 与 https 同端口自动识别）。
 */
@Composable
fun ConnectScreen(vm: TvViewModel) {
    val savedHost = remember { LibraryRepository.savedHost() }
    val savedUser = remember { LibraryRepository.savedUser() }
    var host by remember { mutableStateOf(savedHost) }
    var user by remember { mutableStateOf(savedUser) }
    var password by remember { mutableStateOf("") }
    val link = vm.link
    val ctx = LocalContext.current
    val appCtx = ctx.applicationContext
    val busy = link is LinkState.Connecting

    var manualMode by remember { mutableStateOf(false) }

    // ---------- 手机扫码登录（服务端统一扫码登录 0.3.13，轮询流程在 qn-client 的 QrLoginFlow） ----------
    var qrTick by remember { mutableStateOf(0) }
    var qr by remember { mutableStateOf(TvQrState()) }

    LaunchedEffect(qrTick) {
        qr = TvQrState(stage = "resolving", message = "正在查找局域网内的青柠音乐服务器…")
        val candidates = qrServerCandidates(savedHost)
        // 逐个候选尝试生成登录码：旧版服务端没有扫码登录接口会直接换下一个候选（例如 NAS 尚未升级时）
        var api: QnBackend? = null
        var base = ""
        var created: QrLoginCreate? = null
        var lastErr = ""
        for (c in candidates) {
            val b = QnBackend.candidateBase(c)
            if (b.isBlank() || !QnBackend.probeHealth(b)) continue
            // 未登录的临时后端：只用来调公开接口（生成登录码 / 轮询 / 撤销），不持有任何账号 token
            val scratch = QnBackend().apply { configure(b, null) }
            val res = try {
                scratch.qrLoginCreate(kind = "tv", device = "青柠 TV")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lastErr = e.message.orEmpty()
                null
            }
            if (res != null && res.code.isNotBlank()) {
                api = scratch
                base = b
                created = res
                break
            }
        }
        val okApi = api
        val okCreated = created
        if (okApi == null || okCreated == null) {
            qr = TvQrState(
                stage = "noserver",
                message = if (candidates.isEmpty()) "未找到局域网内的青柠音乐服务端" else "没有可用的扫码登录服务" + if (lastErr.isNotBlank()) "（$lastErr）" else "",
            )
            return@LaunchedEffect
        }
        // 共用轮询流程：本地到期兜底（网络异常也不无限等待）、过期自动换新码、取消 / 刷新时自动撤销旧码
        QrLoginFlow(api = okApi, kind = "tv", deviceName = "青柠 TV").runFrom(okCreated) { st ->
            when (st) {
                is QrLoginFlow.State.Pending -> {
                    // 日志只记登录码前 8 位（与服务端日志一致，避免完整登录码留在 logcat 里被抢先使用）
                    android.util.Log.i("FnTv", "qr login code=${st.code.take(8)}… base=$base kind=tv")
                    qr = qr.copy(stage = "pending", base = base, content = st.qr, message = "", approver = "")
                }
                is QrLoginFlow.State.Scanned -> qr = qr.copy(stage = "scanned", approver = st.approver)
                is QrLoginFlow.State.Expired -> qr = qr.copy(stage = "expired", content = "", message = "二维码已过期，正在刷新…")
                is QrLoginFlow.State.Approved -> {
                    qr = qr.copy(stage = "approved", content = "", message = "")
                    vm.connectWithToken(appCtx, base, st.token, st.username)
                }
                is QrLoginFlow.State.Denied -> qr = qr.copy(stage = "denied", content = "", message = st.message)
                is QrLoginFlow.State.Error -> qr = qr.copy(stage = "error", content = "", message = st.message)
            }
        }
    }

    val failedReason = (link as? LinkState.Failed)?.reason
    val statusText: String
    val statusTint: Color
    val statusOk: Boolean
    when {
        failedReason != null -> {
            statusText = "登录失败：$failedReason（可点「刷新二维码」重试）"
            statusTint = FnColor.Alarm
            statusOk = false
        }
        busy || qr.stage == "approved" -> {
            statusText = "已确认，正在登录…"
            statusTint = FnColor.Mint
            statusOk = true
        }
        qr.stage == "scanned" -> {
            statusText = "已扫码，请在手机上确认登录" + if (qr.approver.isNotBlank()) "（${qr.approver}）" else ""
            statusTint = FnColor.Mint
            statusOk = true
        }
        qr.stage == "resolving" || qr.stage == "pending" -> {
            statusText = if (qr.stage == "resolving") "正在查找局域网内的青柠音乐服务器…" else "等待手机扫码…"
            statusTint = FnColor.Fg2
            statusOk = false
        }
        else -> {
            statusText = qr.message.ifBlank { "等待手机扫码…" }
            statusTint = FnColor.Alarm
            statusOk = false
        }
    }

    // ---------- 焦点：扫码模式落在「刷新二维码」，手动模式落在服务器地址 ----------
    val qrRefreshFocus = remember { FocusRequester() }
    val hostFocus = remember { FocusRequester() }
    LaunchedEffect(manualMode) {
        delay(200)
        runCatching { (if (manualMode) hostFocus else qrRefreshFocus).requestFocus() }
    }

    Row(
        Modifier.fillMaxSize().padding(horizontal = 64.dp, vertical = 36.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.width(700.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Image(
                    painter = painterResource(R.drawable.fn_logo),
                    contentDescription = "青柠音乐",
                    modifier = Modifier.size(46.dp),
                )
                Spacer(Modifier.width(12.dp))
                Text(
                    "青柠音乐 TV",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.W800,
                    color = FnColor.Mint,
                    letterSpacing = 1.sp,
                )
            }
            Spacer(Modifier.height(6.dp))
            Text(
                if (manualMode) "连接音乐服务" else "扫码登录音乐服务",
                fontSize = 46.sp,
                lineHeight = 54.sp,
                fontWeight = FontWeight.W800,
                color = FnColor.Fg,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                if (manualMode) "用遥控器填写服务器地址、账号与密码，连接一次后无需重复登录。"
                else "用青柠音乐手机端「我的」右上角的扫一扫，扫描左侧二维码并在手机上确认登录。",
                fontSize = 16.sp,
                lineHeight = 24.sp,
                color = FnColor.Fg2,
            )
            Spacer(Modifier.height(18.dp))

            if (!manualMode) {
                // ================= 扫码模式（服务端统一扫码登录） =================
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(
                            Modifier
                                .size(216.dp)
                                .clip(RoundedCornerShape(24.dp))
                                .background(Color(0xFFF7F3F4))
                                .padding(12.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            val showQr = qr.content.isNotBlank() && qr.stage != "noserver" && qr.stage != "error"
                            if (showQr) {
                                QrCodeView(qr.content, Modifier.fillMaxSize())
                            } else {
                                Text(
                                    qr.message.ifBlank { if (qr.stage == "resolving") "正在查找服务端…" else "正在生成二维码…" },
                                    color = Color(0xFF141016),
                                    fontSize = 13.sp,
                                    lineHeight = 19.sp,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.padding(8.dp),
                                )
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                        Text(
                            qr.base.removePrefix("http://").removePrefix("https://").ifBlank { "—" },
                            fontSize = 12.5.sp,
                            color = FnColor.Fg3,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    Column(Modifier.weight(1f)) {
                        StepRow("1", "打开手机上的青柠音乐「我的 → 扫一扫」", "扫描左侧二维码（手机端需已登录同一个音乐库）")
                        Spacer(Modifier.height(12.dp))
                        StepRow("2", "在手机上确认登录", "核对请求登录的设备「青柠 TV」后点「确认登录」")
                        Spacer(Modifier.height(12.dp))
                        StepRow("3", "电视自动进入首页", "账号密码只在手机上输入，不经过电视")
                        Spacer(Modifier.height(16.dp))

                        Row(
                            Modifier
                                .height(38.dp)
                                .background(if (statusOk) SolidColor(FnColor.Mint.copy(alpha = 0.14f)) else Glass.FillSoft, FnShape.Full)
                                .border(1.dp, if (statusOk) SolidColor(FnColor.Mint.copy(alpha = 0.4f)) else Glass.Stroke, FnShape.Full)
                                .padding(horizontal = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                Modifier
                                    .size(8.dp)
                                    .background(statusTint, FnShape.Full),
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                statusText,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.W600,
                                color = if (failedReason != null || (!statusOk && statusTint == FnColor.Alarm)) FnColor.Alarm else if (statusOk) FnColor.Mint else FnColor.Fg2,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (qr.stage == "noserver") {
                            Spacer(Modifier.height(10.dp))
                            Text(
                                "请确认电视与青柠音乐服务端连在同一个 Wi-Fi / 局域网；也可以用「手动输入」填写服务器地址、账号和密码。",
                                fontSize = 12.5.sp,
                                lineHeight = 18.sp,
                                color = FnColor.Fg3,
                            )
                        }
                        Spacer(Modifier.height(16.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            TvPillButton(
                                text = if (qr.stage == "noserver") "重新查找" else "刷新二维码",
                                icon = Icons.Rounded.Refresh,
                                height = 44.dp,
                                fontSize = 15,
                                padH = 18.dp,
                                modifier = Modifier.focusRequester(qrRefreshFocus),
                                onClick = { qrTick++ },
                            )
                            TvPillButton(
                                text = "手动输入",
                                icon = Icons.Rounded.Keyboard,
                                height = 44.dp,
                                fontSize = 15,
                                padH = 18.dp,
                                onClick = { manualMode = true },
                            )
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
                Text(
                    "手机与电视需在同一局域网 · 登录码 120 秒内有效、扫一次即失效，刷新或离开本页后旧码作废",
                    fontSize = 12.5.sp,
                    color = FnColor.Fg3,
                )
            } else {
                // ================= 手动输入（兜底） =================
                TvField("服务器地址", host, { host = it }, "例如 192.168.5.6:58300 或 https://nas.example.com:58300", Modifier.focusRequester(hostFocus))
                Spacer(Modifier.height(10.dp))
                TvField("账号", user, { user = it }, "青柠音乐服务端账号")
                Spacer(Modifier.height(10.dp))
                TvField("密码", password, { password = it }, "留空则使用临时令牌", secret = true, imeAction = ImeAction.Done, onDone = {
                    if (!busy) vm.connect(ctx, host, user, password)
                })

                Spacer(Modifier.height(18.dp))

                Row(verticalAlignment = Alignment.CenterVertically) {
                    TvPillButton(
                        text = if (busy) "连接中…" else "连接服务器",
                        icon = Icons.Rounded.Check,
                        primary = true,
                        enabled = !busy,
                        height = 54.dp,
                        fontSize = 17,
                        padH = 24.dp,
                        onClick = { if (!busy) vm.connect(ctx, host, user, password) },
                    )
                    Spacer(Modifier.width(12.dp))
                    TvPillButton(
                        text = "返回扫码",
                        icon = Icons.Rounded.QrCode2,
                        enabled = !busy,
                        height = 54.dp,
                        fontSize = 15,
                        padH = 20.dp,
                        onClick = { manualMode = false },
                    )
                }
                Spacer(Modifier.height(12.dp))
                Text(
                    when (link) {
                        is LinkState.Failed -> "连接失败：${link.reason}"
                        LinkState.Connecting -> "正在连接…"
                        else -> "青柠音乐服务默认 58300 端口，支持 http 与 https（同端口自动识别）；连接后自动选择最快的局域网 / 公网线路。"
                    },
                    fontSize = 13.sp,
                    color = if (link is LinkState.Failed) FnColor.Alarm else FnColor.Fg3,
                    lineHeight = 18.sp,
                )
            }
        }

        Spacer(Modifier.width(40.dp))

        // 右侧品牌光盘：径向深红盘体 + 虚线纹路 + 内圈专辑标签
        Box(
            Modifier.weight(1f).fillMaxHeight(),
            contentAlignment = Alignment.Center,
        ) {
            // 品牌红光：径向渐变光晕（不用阴影 API，部分 GPU 上会有渲染残影）
            Box(
                Modifier
                    .size(480.dp)
                    .background(
                        Brush.radialGradient(
                            listOf(
                                Color(0xFFE8263F).copy(alpha = 0.32f),
                                Color(0xFFE8263F).copy(alpha = 0.10f),
                                Color.Transparent,
                            ),
                        ),
                        FnShape.Full,
                    ),
            )
            Box(
                Modifier
                    .size(340.dp)
                    .clip(FnShape.Full)
                    .background(
                        Brush.radialGradient(
                            listOf(Color(0xFF4A2A36), Color(0xFF7C2233), Color(0xFF1A1016)),
                        ),
                    )
                    .border(1.dp, Color.White.copy(alpha = 0.08f), FnShape.Full),
                contentAlignment = Alignment.Center,
            ) {
                Canvas(Modifier.fillMaxSize()) {
                    val r = size.minDimension / 2f
                    drawCircle(
                        color = Color.White.copy(alpha = 0.16f),
                        radius = r * 0.80f,
                        style = Stroke(
                            width = 1.2.dp.toPx(),
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f)),
                        ),
                    )
                    drawCircle(
                        color = Color.White.copy(alpha = 0.07f),
                        radius = r * 0.94f,
                        style = Stroke(width = 1.dp.toPx()),
                    )
                }
                // 盘心专辑标签
                Box(
                    Modifier
                        .size(184.dp)
                        .clip(FnShape.Full)
                        .background(Brush.linearGradient(listOf(Color(0xFF2E2233), Color(0xFFC24456))))
                        .border(10.dp, Color(0xFF0A080C).copy(alpha = 0.78f), FnShape.Full),
                    contentAlignment = Alignment.Center,
                ) {
                    Image(
                        painter = painterResource(R.drawable.fn_logo),
                        contentDescription = null,
                        modifier = Modifier.size(86.dp).clip(RoundedCornerShape(22.dp)),
                    )
                }
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(Glass.TopSheen, FnShape.Full),
                )
            }
        }
    }
}

@Composable
private fun StepRow(no: String, title: String, subtitle: String) {
    Row(verticalAlignment = Alignment.Top) {
        Box(
            Modifier
                .size(26.dp)
                .background(FnColor.Mint.copy(alpha = 0.18f), FnShape.Full)
                .border(1.dp, FnColor.Mint.copy(alpha = 0.45f), FnShape.Full),
            contentAlignment = Alignment.Center,
        ) {
            Text(no, fontSize = 13.sp, fontWeight = FontWeight.W800, color = FnColor.Mint)
        }
        Spacer(Modifier.width(12.dp))
        Column {
            Text(
                title,
                fontSize = 16.sp,
                lineHeight = 22.sp,
                fontWeight = FontWeight.W700,
                color = FnColor.Fg,
            )
            Text(
                subtitle,
                fontSize = 12.5.sp,
                lineHeight = 18.sp,
                color = FnColor.Fg3,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun TvField(
    label: String,
    value: String,
    onChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    secret: Boolean = false,
    imeAction: ImeAction = ImeAction.Next,
    onDone: (() -> Unit)? = null,
) {
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    var focused by remember { mutableStateOf(false) }
    val interaction = remember { MutableInteractionSource() }
    val isFocused by interaction.collectIsFocusedAsState()
    val active = focused || isFocused
    Column(Modifier.width(640.dp)) {
        Text(
            label,
            fontSize = 12.5.sp,
            color = if (active) FnColor.Mint else FnColor.Fg3,
        )
        Spacer(Modifier.height(8.dp))
        Box(
            Modifier
                .fillMaxWidth()
                .height(56.dp)
                // 聚焦柔光：沿圆角轮廓画一圈半透明薄荷描边（替代阴影 API）
                .drawBehind {
                    if (active) {
                        val w = 8.dp.toPx()
                        drawRoundRect(
                            color = FnColor.Mint.copy(alpha = 0.18f),
                            topLeft = Offset(-w / 2f, -w / 2f),
                            size = Size(size.width + w, size.height + w),
                            cornerRadius = CornerRadius(20.dp.toPx() + w / 2f),
                            style = Stroke(width = w),
                        )
                    }
                }
                .background(Glass.Fill, FnShape.Lg)
                .background(Glass.TopSheen, FnShape.Lg)
                .then(
                    if (active) Modifier.border(2.5.dp, FnColor.Mint, FnShape.Lg)
                    else Modifier.border(1.dp, Glass.Stroke, FnShape.Lg),
                )
                .padding(horizontal = 18.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            if (value.isEmpty()) {
                Text(placeholder, fontSize = 18.sp, color = FnColor.Fg3)
            }
            BasicTextField(
                value = value,
                onValueChange = onChange,
                singleLine = true,
                interactionSource = interaction,
                textStyle = TextStyle(color = FnColor.Fg, fontSize = 18.sp, fontWeight = FontWeight.W500),
                cursorBrush = SolidColor(FnColor.Brand),
                visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
                keyboardOptions = KeyboardOptions(imeAction = imeAction),
                keyboardActions = KeyboardActions(onDone = { onDone?.invoke() }),
                modifier = modifier
                    .fillMaxWidth()
                    .onFocusChanged { focused = it.isFocused }
                    .onPreviewKeyEvent { e ->
                        if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                        when (e.key) {
                            Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> {
                                keyboard?.show()
                                true
                            }
                            // 输入框会吞掉方向键，这里手动把焦点交给下一个输入框 / 连接按钮
                            Key.DirectionDown -> focusManager.moveFocus(FocusDirection.Down)
                            Key.DirectionUp -> focusManager.moveFocus(FocusDirection.Up)
                            else -> false
                        }
                    },
            )
        }
    }
}
