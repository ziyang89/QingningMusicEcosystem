package com.qingning.hdmusic.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.qingning.eco.qr.QrLoginDialog
import com.qingning.hdmusic.data.LibraryRepository
import com.qingning.hdmusic.data.model.LinkState
import com.qingning.hdmusic.ui.HdViewModel
import com.qingning.hdmusic.ui.components.Glass
import com.qingning.hdmusic.ui.theme.FnColor
import com.qingning.hdmusic.ui.theme.FnShape

/** 连接页：未连上青柠音乐服务端时的唯一入口，不显示任何播放 UI */
@Composable
fun ConnectScreen(vm: HdViewModel) {
    // 预填上次保存的 NAS 地址与账号（不再硬编码；密码从不落盘所以留空）
    val savedHost = remember { LibraryRepository.savedHost() }
    val savedUser = remember { LibraryRepository.savedUser() }
    var host by remember { mutableStateOf(savedHost) }
    var user by remember { mutableStateOf(savedUser) }
    var password by remember { mutableStateOf("") }
    val link = vm.link
    val ctx = LocalContext.current
    val busy = link is LinkState.Connecting
    var qrOpen by remember { mutableStateOf(false) }

    Row(
        Modifier
            .fillMaxSize()
            .padding(horizontal = 72.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.width(640.dp)) {
            Text("连接青柠音乐", fontSize = 44.sp, fontWeight = FontWeight.W700, color = FnColor.Fg)
            Spacer(Modifier.height(8.dp))
            Text(
                "平板只做播放器，音乐库留在 NAS 的青柠音乐服务端。连接一次后无需重复登录。",
                style = MaterialTheme.typography.bodyLarge,
                color = FnColor.Fg2,
            )
            Spacer(Modifier.height(10.dp))
            Text(
                if (savedHost.isNotBlank()) {
                    "当前地址：$savedHost · 账号 $savedUser（已自动填入，输入密码即可重连）"
                } else {
                    "还没有保存的连接，请填写青柠音乐服务端地址与账号"
                },
                style = MaterialTheme.typography.bodySmall,
                color = FnColor.Fg3,
            )

            Spacer(Modifier.height(24.dp))

            Field("服务器地址", host, { host = it }, "例如 192.168.5.6:58300 或 https://nas.example.com:58300")
            Spacer(Modifier.height(12.dp))
            Field("账号", user, { user = it }, "青柠音乐服务端账号")
            Spacer(Modifier.height(12.dp))
            Field("密码", password, { password = it }, "登录密码", secret = true)

            Spacer(Modifier.height(22.dp))

            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .height(76.dp)
                        .width(240.dp)
                        .clip(FnShape.Full)
                        .background(FnColor.Brand)
                        .clickable(enabled = !busy) { vm.connect(ctx, host, user, password) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        if (busy) "连接中…" else "连接",
                        fontSize = 20.sp,
                        fontWeight = FontWeight.W700,
                        color = FnColor.OnBrand,
                    )
                }
                Spacer(Modifier.width(16.dp))
                // 手机扫码登录（服务端统一扫码登录 0.3.12）：按上面的服务器地址出码，手机「扫一扫」确认后自动登录，不用输密码
                Box(
                    Modifier
                        .height(76.dp)
                        .width(280.dp)
                        .clip(FnShape.Full)
                        .background(Glass.Fill)
                        .background(Glass.TopSheen)
                        .border(1.dp, Glass.Stroke, FnShape.Full)
                        .clickable(enabled = !busy) { qrOpen = true },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        "手机扫码登录",
                        fontSize = 20.sp,
                        fontWeight = FontWeight.W700,
                        color = FnColor.Fg,
                    )
                }
            }

            Spacer(Modifier.height(16.dp))
            Text(
                when (link) {
                    is LinkState.Failed -> "连接失败：${link.reason}"
                    LinkState.Connecting -> "正在连接…"
                    else -> "默认端口 58300，支持 http 与 https（同端口自动识别）；连接后自动选择最快的局域网 / 公网线路。也可点「手机扫码登录」，用已登录的手机端扫一扫授权登录。"
                },
                style = MaterialTheme.typography.bodySmall,
                color = if (link is LinkState.Failed) FnColor.Alarm else FnColor.Fg3,
            )
        }
    }

    if (qrOpen) {
        QrLoginDialog(
            serverHost = host,
            kind = "pad",
            deviceName = "青柠音乐 平板",
            onToken = { base, token, u -> vm.connectWithToken(ctx.applicationContext, base, token, u) },
            onDismiss = { qrOpen = false },
            logTag = "FnHd",
        )
    }
}

@Composable
private fun Field(
    label: String,
    value: String,
    onChange: (String) -> Unit,
    placeholder: String,
    secret: Boolean = false,
) {
    Column(Modifier.width(520.dp)) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = FnColor.Fg3)
        Spacer(Modifier.height(6.dp))
        Box(
            Modifier
                .fillMaxWidth()
                .height(72.dp)
                .clip(FnShape.Lg)
                .background(Glass.Fill)
                .background(Glass.TopSheen)
                .border(1.dp, Glass.Stroke, FnShape.Lg)
                .padding(horizontal = 20.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            if (value.isEmpty()) {
                Text(placeholder, fontSize = 19.sp, color = FnColor.Fg3)
            }
            BasicTextField(
                value = value,
                onValueChange = onChange,
                singleLine = true,
                textStyle = TextStyle(
                    color = FnColor.Fg,
                    fontSize = 19.sp,
                    fontWeight = FontWeight.W500,
                ),
                cursorBrush = SolidColor(FnColor.Brand),
                visualTransformation = if (secret) {
                    androidx.compose.ui.text.input.PasswordVisualTransformation()
                } else {
                    androidx.compose.ui.text.input.VisualTransformation.None
                },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}
