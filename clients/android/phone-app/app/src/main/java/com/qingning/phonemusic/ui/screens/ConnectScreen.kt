package com.qingning.phonemusic.ui.screens

import androidx.compose.foundation.Image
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
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.WifiTethering
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.qingning.eco.client.Endpoint
import com.qingning.eco.client.UdpDiscovery
import com.qingning.phonemusic.R
import com.qingning.phonemusic.data.LibraryRepository
import com.qingning.phonemusic.data.model.LinkState
import com.qingning.phonemusic.ui.PhoneViewModel
import com.qingning.phonemusic.ui.components.Glass
import com.qingning.phonemusic.ui.components.QrScanOverlay
import com.qingning.phonemusic.ui.theme.FnColor
import com.qingning.phonemusic.ui.theme.FnShape
import kotlinx.coroutines.launch

/**
 * 连接页：未连上青柠音乐服务端时的唯一入口，不显示任何播放 UI。
 * 手输地址 + 「扫码连接」（扫网页端「设置 → 连接手机」的二维码，自动填入服务器地址）+「扫描局域网服务器」（UDP 58309 自动发现同 Wi-Fi 下的青柠服务端）。
 */
@Composable
fun ConnectScreen(vm: PhoneViewModel) {
    val savedHost = remember { LibraryRepository.savedHost() }
    val savedUser = remember { LibraryRepository.savedUser() }
    var host by remember { mutableStateOf(savedHost) }
    var user by remember { mutableStateOf(savedUser) }
    var password by remember { mutableStateOf("") }
    val link = vm.link
    val ctx = LocalContext.current
    val busy = link is LinkState.Connecting

    val scope = rememberCoroutineScope()
    var discovering by remember { mutableStateOf(false) }
    var found by remember { mutableStateOf<List<Endpoint>>(emptyList()) }
    var findMsg by remember { mutableStateOf("") }
    // 家宽/局域网里 IPv6 ULA 地址一串很长又难用：有 IPv4 地址时只列 IPv4（按局域网/公网排序）
    val shownFound = remember(found) { pickEndpoints(found) }
    // 扫码连接：全屏相机取景层 + 识别后填回的结果提示
    var scanning by remember { mutableStateOf(false) }
    var scanMsg by remember { mutableStateOf("") }

    Box(Modifier.fillMaxSize()) {
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .imePadding()
            .padding(horizontal = 24.dp)
            .padding(top = 36.dp, bottom = 28.dp),
    ) {
        // 品牌标记：青柠音乐官方 logo（与 TV / 平板 / 车机同一枚）
        Image(
            painter = painterResource(R.drawable.fn_logo),
            contentDescription = "青柠音乐",
            modifier = Modifier.size(56.dp),
        )
        Spacer(Modifier.height(14.dp))
        Text("青柠音乐", fontSize = 26.sp, lineHeight = 34.sp, fontWeight = FontWeight.W800, color = FnColor.Fg)
        Spacer(Modifier.height(2.dp))
        Text(
            if (savedHost.isNotBlank()) "已填上次的连接，输入密码就能重新连上" else "连接你的青柠音乐服务端 · 连接一次后无需重复登录",
            fontSize = 13.sp,
            lineHeight = 20.sp,
            color = FnColor.Fg2,
        )

        Spacer(Modifier.height(22.dp))

        PhoneField("服务器地址", host, { host = it }, "例如 192.168.5.6:58300")
        Spacer(Modifier.height(10.dp))
        PhoneField("账号", user, { user = it }, "青柠音乐服务端账号")
        Spacer(Modifier.height(10.dp))
        PhoneField("密码", password, { password = it }, "登录密码", secret = true)

        Spacer(Modifier.height(18.dp))

        // 连接
        Box(
            Modifier
                .fillMaxWidth()
                .height(50.dp)
                .clip(FnShape.Full)
                .background(Brush.verticalGradient(listOf(FnColor.Brand, FnColor.BrandDeep)))
                .clickable(enabled = !busy) { vm.connect(ctx, host, user, password) },
            contentAlignment = Alignment.Center,
        ) {
            Text(
                if (busy) "连接中…" else "连接",
                fontSize = 16.sp,
                fontWeight = FontWeight.W700,
                color = FnColor.OnBrand,
            )
        }

        Spacer(Modifier.height(10.dp))

        // 二级入口：扫码连接（扫网页端二维码自动填地址）+ 局域网自动发现（UDP 58309）
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                Modifier
                    .weight(1f)
                    .height(46.dp)
                    .clip(FnShape.Full)
                    .background(Glass.Fill)
                    .background(Glass.TopSheen)
                    .border(1.dp, Glass.StrokePill, FnShape.Full)
                    .clickable(enabled = !busy) {
                        findMsg = ""
                        scanning = true
                    },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                Icon(
                    Icons.Rounded.QrCodeScanner,
                    contentDescription = null,
                    tint = FnColor.BrandSoft,
                    modifier = Modifier.size(17.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    "扫码连接",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.W600,
                    color = FnColor.Fg,
                    maxLines = 1,
                )
            }
            Row(
                Modifier
                    .weight(1f)
                    .height(46.dp)
                    .clip(FnShape.Full)
                    .background(Glass.Fill)
                    .background(Glass.TopSheen)
                    .border(1.dp, Glass.StrokePill, FnShape.Full)
                    .clickable(enabled = !discovering && !busy) {
                        discovering = true
                        scanMsg = ""
                        findMsg = "正在搜索局域网内的青柠音乐服务端…"
                        found = emptyList()
                        scope.launch {
                            val r = runCatching { UdpDiscovery.discover() }.getOrDefault(emptyList())
                            found = r
                            discovering = false
                            findMsg = if (r.isEmpty()) {
                                "没有发现局域网内的服务端 · 请确认手机和服务器在同一 Wi-Fi，或手动填地址"
                            } else {
                                "发现 ${pickEndpoints(r).size} 个服务器地址，点一下填入"
                            }
                        }
                    },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                Icon(
                    Icons.Rounded.WifiTethering,
                    contentDescription = null,
                    tint = FnColor.Mint,
                    modifier = Modifier.size(17.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    if (discovering) "搜索中…" else "扫描局域网服务器",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.W600,
                    color = FnColor.Mint,
                    maxLines = 1,
                )
            }
        }

        if (scanMsg.isNotBlank()) {
            Spacer(Modifier.height(8.dp))
            Text(scanMsg, fontSize = 12.sp, lineHeight = 18.sp, color = FnColor.Mint)
        }
        if (findMsg.isNotBlank()) {
            Spacer(Modifier.height(8.dp))
            Text(findMsg, fontSize = 12.sp, lineHeight = 18.sp, color = FnColor.Fg3)
        }
        shownFound.forEach { ep ->
            Spacer(Modifier.height(6.dp))
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(FnShape.Md)
                    .background(Glass.FillSoft)
                    .border(1.dp, Glass.Stroke, FnShape.Md)
                    .clickable(interactionSource = null, indication = null) {
                        host = ep.url
                        findMsg = "已填入 ${ep.url}"
                    }
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    ep.url,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.W500,
                    color = FnColor.Fg,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    if (ep.kind == "lan") "局域网" else "公网",
                    fontSize = 11.sp,
                    color = if (ep.kind == "lan") FnColor.Mint else FnColor.Fg3,
                )
            }
        }

        Spacer(Modifier.height(14.dp))
        Text(
            when (link) {
                is LinkState.Failed -> "连接失败：${link.reason}"
                LinkState.Connecting -> "正在连接…"
                else -> "默认端口 58300，支持 http 与 https（同端口自动识别）；连接后自动选择最快的局域网 / 公网线路。"
            },
            fontSize = 12.sp,
            lineHeight = 18.sp,
            color = if (link is LinkState.Failed) FnColor.Alarm else FnColor.Fg3,
        )
    }

        // 扫码连接：全屏取景层盖在连接页之上；识别成功就把地址填进输入框并关闭取景
        if (scanning) {
            QrScanOverlay(
                onResult = { info ->
                    host = info.url
                    scanning = false
                    findMsg = ""
                    found = emptyList()
                    scanMsg = "已扫码填入 ${info.url}" + (if (info.name.isNotBlank()) "（${info.name}）" else "") + "，填写账号和密码后点「连接」"
                },
                onDismiss = { scanning = false },
            )
        }
    }
}

@Composable
private fun PhoneField(
    label: String,
    value: String,
    onChange: (String) -> Unit,
    placeholder: String,
    secret: Boolean = false,
) {
    Column(Modifier.fillMaxWidth()) {
        Text(label, fontSize = 11.5.sp, lineHeight = 16.sp, fontWeight = FontWeight.W500, color = FnColor.Fg3)
        Spacer(Modifier.height(5.dp))
        Box(
            Modifier
                .fillMaxWidth()
                .height(50.dp)
                .clip(FnShape.Md)
                .background(Glass.Fill)
                .background(Glass.TopSheen)
                .border(1.dp, Glass.Stroke, FnShape.Md)
                .padding(horizontal = 16.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            if (value.isEmpty()) {
                Text(placeholder, fontSize = 14.sp, color = FnColor.Fg3, maxLines = 1)
            }
            BasicTextField(
                value = value,
                onValueChange = onChange,
                singleLine = true,
                textStyle = TextStyle(
                    color = FnColor.Fg,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.W500,
                ),
                keyboardOptions = KeyboardOptions(
                    keyboardType = if (secret) KeyboardType.Password else KeyboardType.Text,
                ),
                cursorBrush = SolidColor(FnColor.Brand),
                visualTransformation = if (secret) {
                    PasswordVisualTransformation()
                } else {
                    VisualTransformation.None
                },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/** 局域网发现的地址整理：有 IPv4 时只列 IPv4（IPv6 ULA 一串很长又难用），局域网优先 */
private fun pickEndpoints(found: List<Endpoint>): List<Endpoint> {
    val v4 = found.filter { ep -> ep.url.contains("://") && !ep.url.substringAfter("://").startsWith("[") }
    return (if (v4.isNotEmpty()) v4 else found).sortedBy { it.kind != "lan" }
}
