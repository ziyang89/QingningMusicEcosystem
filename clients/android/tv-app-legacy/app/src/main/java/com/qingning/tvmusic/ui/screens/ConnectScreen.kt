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
import androidx.compose.runtime.produceState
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
import com.qingning.tvmusic.R
import com.qingning.tvmusic.data.LibraryRepository
import com.qingning.tvmusic.data.QrLoginServer
import com.qingning.tvmusic.data.QrLoginStatus
import com.qingning.tvmusic.data.localLanIpv4
import com.qingning.tvmusic.data.model.LinkState
import com.qingning.tvmusic.data.randomQrToken
import com.qingning.tvmusic.ui.TvPillButton
import com.qingning.tvmusic.ui.TvViewModel
import com.qingning.tvmusic.ui.components.Glass
import com.qingning.tvmusic.ui.components.QrCodeView
import com.qingning.tvmusic.ui.theme.FnColor
import com.qingning.tvmusic.ui.theme.FnShape
import kotlinx.coroutines.delay

/**
 * 电视连接页：
 * - 默认「手机扫码登录」：电视在局域网起一个一次性小服务并显示二维码，手机扫码打开登录页填写 NAS 信息并提交，
 *   电视收到后自动登录（fnOS 官方不支持飞牛 App 扫码登录 fnOS 账号，音乐 API 只认账号密码，故走手机网页方案）
 * - 也保留遥控器手动输入（扫码不方便时的兜底）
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
    val busy = link is LinkState.Connecting
    val mainHandler = remember { Handler(Looper.getMainLooper()) }

    var manualMode by remember { mutableStateOf(false) }

    // ---------- 手机扫码登录会话 ----------
    var qrTick by remember { mutableStateOf(0) }
    var qrUrl by remember { mutableStateOf<String?>(null) }
    var qrError by remember { mutableStateOf<String?>(null) }
    var server by remember { mutableStateOf<QrLoginServer?>(null) }

    DisposableEffect(qrTick) {
        val ip = localLanIpv4()
        if (ip == null) {
            qrUrl = null
            qrError = "未检测到局域网 IP，请检查电视的 Wi-Fi / 网线连接"
            onDispose { }
        } else {
            val srv = QrLoginServer(
                token = randomQrToken(),
                prefillHost = savedHost,
                prefillUser = savedUser,
            ) { h, u, p ->
                mainHandler.post { vm.connect(ctx.applicationContext, h, u, p) }
            }
            if (srv.start()) {
                server = srv
                qrError = null
                qrUrl = "http://$ip:${srv.port}/${srv.token}"
                android.util.Log.i("FnTv", "qr login url=$qrUrl")
                onDispose {
                    // 登录成功时 ConnectScreen 会立刻离开组合，LaunchedEffect 来不及回传 success：
                    // 这里直接按当前 link 状态收尾，再交给 stop() 的 4 秒宽限让手机页面轮询到结果
                    when (val l = vm.link) {
                        is LinkState.Online -> srv.markSuccess()
                        is LinkState.Failed -> srv.markFailed(l.reason)
                        else -> Unit
                    }
                    srv.stop()
                    if (server === srv) server = null
                }
            } else {
                qrUrl = null
                qrError = "二维码服务启动失败，请改用手动输入"
                onDispose { }
            }
        }
    }

    // 把电视端的登录进度回传给手机页面
    LaunchedEffect(link, server) {
        val srv = server ?: return@LaunchedEffect
        when (link) {
            is LinkState.Connecting -> srv.markConnecting()
            is LinkState.Online -> srv.markSuccess()
            is LinkState.Failed -> srv.markFailed(link.reason)
            else -> Unit
        }
    }

    // 轮询二维码服务状态用于刷新 UI 文案
    val qrStatus by produceState(initialValue = QrLoginStatus.WAITING, key1 = server) {
        while (true) {
            value = server?.status ?: QrLoginStatus.WAITING
            delay(250L)
        }
    }

    val failedReason = (link as? LinkState.Failed)?.reason
    val statusText: String
    val statusTint: Color
    val statusOk: Boolean
    when {
        failedReason != null -> {
            statusText = "连接失败：$failedReason（可在手机上重新提交）"
            statusTint = FnColor.Alarm
            statusOk = false
        }
        busy || qrStatus == QrLoginStatus.CONNECTING -> {
            statusText = "已收到手机信息，正在连接 NAS…"
            statusTint = FnColor.Mint
            statusOk = true
        }
        qrStatus == QrLoginStatus.SUCCESS -> {
            statusText = "登录成功，正在进入首页…"
            statusTint = FnColor.Mint
            statusOk = true
        }
        else -> {
            statusText = "等待手机扫码…"
            statusTint = FnColor.Fg2
            statusOk = false
        }
    }

    // ---------- 焦点：扫码模式落在「刷新二维码」，手动模式落在 NAS 地址 ----------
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
                if (manualMode) "连接飞牛 NAS" else "扫码连接飞牛 NAS",
                fontSize = 46.sp,
                lineHeight = 54.sp,
                fontWeight = FontWeight.W800,
                color = FnColor.Fg,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                if (manualMode) "用遥控器填写 NAS 地址、账号与密码，连接一次后无需重复登录。"
                else "电视打字太麻烦：用手机相机或微信扫一扫，在手机上填写并登录。",
                fontSize = 16.sp,
                lineHeight = 24.sp,
                color = FnColor.Fg2,
            )
            Spacer(Modifier.height(18.dp))

            if (!manualMode) {
                // ================= 扫码模式 =================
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
                            val url = qrUrl
                            if (url != null) {
                                QrCodeView(url, Modifier.fillMaxSize())
                            } else {
                                Text(
                                    qrError ?: "正在生成二维码…",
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
                            qrUrl?.removePrefix("http://")?.substringBefore("/") ?: "—",
                            fontSize = 12.5.sp,
                            color = FnColor.Fg3,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    Column(Modifier.weight(1f)) {
                        StepRow("1", "打开手机相机 / 微信「扫一扫」", "扫描左侧二维码，打开手机登录页")
                        Spacer(Modifier.height(12.dp))
                        StepRow(
                            "2",
                            "在手机上填写 NAS 地址、账号、密码",
                            if (savedHost.isNotBlank()) "已自动带入电视上保存的 $savedHost" else "例如 https://192.168.5.6:5667",
                        )
                        Spacer(Modifier.height(12.dp))
                        StepRow("3", "点「发送到电视并登录」", "电视收到后自动登录并进入首页")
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
                                color = if (failedReason != null) FnColor.Alarm else if (statusOk) FnColor.Mint else FnColor.Fg2,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Spacer(Modifier.height(16.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            TvPillButton(
                                text = "刷新二维码",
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
                    "手机与电视需在同一局域网 · 二维码仅当前页面有效，刷新或离开后旧码立即失效",
                    fontSize = 12.5.sp,
                    color = FnColor.Fg3,
                )
            } else {
                // ================= 手动输入（兜底） =================
                TvField("NAS 地址", host, { host = it }, "例如 192.168.1.10:5667", Modifier.focusRequester(hostFocus))
                Spacer(Modifier.height(10.dp))
                TvField("账号", user, { user = it }, "fnOS 用户名")
                Spacer(Modifier.height(10.dp))
                TvField("密码", password, { password = it }, "留空则使用临时令牌", secret = true, imeAction = ImeAction.Done, onDone = {
                    if (!busy) vm.connect(ctx, host, user, password)
                })

                Spacer(Modifier.height(18.dp))

                Row(verticalAlignment = Alignment.CenterVertically) {
                    TvPillButton(
                        text = if (busy) "连接中…" else "连接飞牛 NAS",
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
                        else -> "NAS 与电视需在同一局域网；支持 http 与 https。"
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
