package com.qingning.phonemusic.ui.components

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.statusBars
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.FlashOff
import androidx.compose.material.icons.rounded.FlashOn
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.qingning.eco.client.QrDecoder
import com.qingning.eco.client.QrLoginCode
import com.qingning.phonemusic.ui.theme.FnColor
import com.qingning.phonemusic.ui.theme.FnShape
import kotlinx.coroutines.delay
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 扫一扫（扫码授权登录，全屏覆盖）：
 * - CameraX 后置相机预览 + ImageAnalysis 取 Y 平面亮度 → [QrDecoder]（ZXing）解二维码
 * - 内容交给 [QrLoginCode.parse]：`qingning://login?code=<32 位登录码>`（网页 / 电视登录页「手机扫码」生成）；
 *   不是青柠音乐登录二维码的内容不回调，只提示一下继续扫
 * - 识别成功 → [onCode]（登录码）；返回键 / 关闭按钮 → [onDismiss]；没有相机权限时给出去授权 / 去设置的引导
 */
@Composable
fun QrScanOverlay(
    onCode: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val ctx = LocalContext.current
    val owner = LocalLifecycleOwner.current
    var granted by remember { mutableStateOf(hasCamera(ctx)) }
    var asked by remember { mutableStateOf(false) }
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        granted = ok
        asked = true
    }
    LaunchedEffect(Unit) {
        if (!granted) {
            asked = true
            permLauncher.launch(Manifest.permission.CAMERA)
        }
    }
    BackHandler { onDismiss() }

    val currentOnCode by rememberUpdatedState(onCode)
    val done = remember { AtomicBoolean(false) }
    var badMsg by remember { mutableStateOf("") }
    var torch by remember { mutableStateOf(false) }
    var camera by remember { mutableStateOf<Camera?>(null) }
    var camErr by remember { mutableStateOf("") }
    var camRetry by remember { mutableStateOf(0) }
    val lumaCache = remember { LumaCache() }

    val previewView = remember {
        PreviewView(ctx).apply {
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            scaleType = PreviewView.ScaleType.FILL_CENTER
        }
    }
    val analysisExecutor = remember { Executors.newSingleThreadExecutor() }
    val mainExecutor = remember(ctx) { ContextCompat.getMainExecutor(ctx) }
    val providerRef = remember { arrayOfNulls<ProcessCameraProvider>(1) }
    val lastAt = remember { longArrayOf(0L) }
    val lastBad = remember { longArrayOf(0L) }

    DisposableEffect(Unit) {
        onDispose {
            runCatching { providerRef[0]?.unbindAll() }
            providerRef[0] = null
            runCatching { analysisExecutor.shutdown() }
        }
    }

    LaunchedEffect(granted, camRetry) {
        if (!granted) return@LaunchedEffect
        camErr = ""
        val future = ProcessCameraProvider.getInstance(ctx)
        future.addListener({
            runCatching {
                val provider = future.get()
                providerRef[0] = provider
                val preview = Preview.Builder().build().also { it.setSurfaceProvider(previewView.surfaceProvider) }
                val analysis = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()
                analysis.setAnalyzer(analysisExecutor) { image ->
                    try {
                        if (done.get()) return@setAnalyzer
                        val now = SystemClock.elapsedRealtime()
                        if (now - lastAt[0] < 110L) return@setAnalyzer
                        lastAt[0] = now
                        val raw = decodeFrame(image, lumaCache) ?: return@setAnalyzer
                        val code = QrLoginCode.parse(raw)
                        if (code != null) {
                            if (done.compareAndSet(false, true)) {
                                mainExecutor.execute { currentOnCode(code) }
                            }
                        } else if (now - lastBad[0] > 1800L) {
                            lastBad[0] = now
                            mainExecutor.execute { badMsg = "这不是青柠音乐的登录二维码" }
                        }
                    } catch (_: Throwable) {
                        // 单帧解码失败忽略，等下一帧
                    } finally {
                        image.close()
                    }
                }
                provider.unbindAll()
                val cam = provider.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
                camera = cam
                runCatching { cam.cameraControl.enableTorch(torch) }
            }.onFailure { e ->
                // 打不开相机（无后置相机 / 被其他应用占用 / 系统限制）：别留黑屏，给出提示与重试
                camErr = e.message?.takeIf { it.isNotBlank() } ?: "请检查相机权限，或稍后重试"
            }
        }, mainExecutor)
    }

    LaunchedEffect(badMsg) {
        if (badMsg.isNotEmpty()) {
            delay(2400L)
            badMsg = ""
        }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        if (granted) {
            // 后置相机预览铺满整个取景层，取景框 / 遮罩 / 提示浮在上面
            AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize())
            ScannerFrame(badMsg)

            // 相机打开失败：提示 + 重试 / 返回（不显示取景框）
            if (camErr.isNotEmpty()) {
                Column(
                    Modifier
                        .align(Alignment.Center)
                        .padding(horizontal = 28.dp)
                        .clip(FnShape.Xl)
                        .background(Color(0xFF1B161D).copy(alpha = 0.94f))
                        .border(1.dp, Glass.Stroke, FnShape.Xl)
                        .padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text("无法打开相机", fontSize = 17.sp, fontWeight = FontWeight.W700, color = FnColor.Fg)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        camErr,
                        fontSize = 13.sp,
                        lineHeight = 20.sp,
                        color = FnColor.Fg2,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(16.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Box(
                            Modifier
                                .height(42.dp)
                                .clip(FnShape.Full)
                                .background(FnColor.Brand)
                                .clickable { camErr = ""; camRetry += 1 }
                                .padding(horizontal = 20.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("重试", fontSize = 14.sp, fontWeight = FontWeight.W700, color = FnColor.OnBrand)
                        }
                        Box(
                            Modifier
                                .height(42.dp)
                                .clip(FnShape.Full)
                                .background(Glass.Fill)
                                .border(1.dp, Glass.StrokePill, FnShape.Full)
                                .clickable(onClick = onDismiss)
                                .padding(horizontal = 20.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("返回", fontSize = 14.sp, fontWeight = FontWeight.W600, color = FnColor.Fg)
                        }
                    }
                }
            }

            // 顶部：关闭 + 标题
            Row(
                Modifier
                    .align(Alignment.TopStart)
                    .fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.statusBars)
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .size(38.dp)
                        .clip(FnShape.Full)
                        .background(Color.Black.copy(alpha = 0.42f))
                        .border(1.dp, Color.White.copy(alpha = 0.22f), FnShape.Full)
                        .clickable(onClick = onDismiss),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Rounded.Close, contentDescription = "关闭扫码", tint = Color.White, modifier = Modifier.size(20.dp))
                }
                Spacer(Modifier.width(12.dp))
                Column {
                    Text("扫一扫", fontSize = 17.sp, fontWeight = FontWeight.W700, color = Color.White)
                    Text(
                        "对准网页或电视登录页上的登录二维码",
                        fontSize = 12.sp,
                        color = Color.White.copy(alpha = 0.72f),
                    )
                }
            }

            // 底部：手电筒开关
            Row(
                Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 44.dp)
                    .clip(FnShape.Full)
                    .background(Color.Black.copy(alpha = 0.46f))
                    .border(1.dp, Color.White.copy(alpha = if (torch) 0.5f else 0.2f), FnShape.Full)
                    .clickable {
                        val next = !torch
                        torch = next
                        val cam = camera
                        if (cam != null) runCatching { cam.cameraControl.enableTorch(next) }
                    }
                    .padding(horizontal = 18.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    if (torch) Icons.Rounded.FlashOn else Icons.Rounded.FlashOff,
                    contentDescription = null,
                    tint = if (torch) FnColor.Mint else Color.White,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    if (torch) "手电筒已开" else "手电筒",
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.W600,
                    color = if (torch) FnColor.Mint else Color.White,
                )
            }
        } else {
            // 相机权限未授予：引导去授权 / 去系统设置
            Column(
                Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = 32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text("需要相机权限才能扫码登录", fontSize = 17.sp, fontWeight = FontWeight.W700, color = FnColor.Fg)
                Spacer(Modifier.height(8.dp))
                Text(
                    if (asked) "请在系统弹窗里点「允许」；如果已拒绝过，可到系统设置 → 应用 → 青柠音乐 → 权限里打开相机"
                    else "扫码登录会用相机读取登录页上的二维码，只在本机识别、不上传任何画面",
                    fontSize = 13.sp,
                    lineHeight = 20.sp,
                    color = FnColor.Fg2,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(22.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(
                        Modifier
                            .height(44.dp)
                            .clip(FnShape.Full)
                            .background(FnColor.Brand)
                            .clickable {
                                if (asked && !shouldShowRationale(ctx)) {
                                    // 已被永久拒绝时系统不再弹窗，改成跳应用详情页
                                    runCatching { ctx.startActivity(appDetailsIntent(ctx)) }
                                } else {
                                    permLauncher.launch(Manifest.permission.CAMERA)
                                }
                            }
                            .padding(horizontal = 22.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("允许使用相机", fontSize = 14.sp, fontWeight = FontWeight.W700, color = FnColor.OnBrand)
                    }
                    Box(
                        Modifier
                            .height(44.dp)
                            .clip(FnShape.Full)
                            .background(Glass.Fill)
                            .border(1.dp, Glass.StrokePill, FnShape.Full)
                            .clickable(onClick = onDismiss)
                            .padding(horizontal = 22.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("返回", fontSize = 14.sp, fontWeight = FontWeight.W600, color = FnColor.Fg)
                    }
                }
            }
            // 权限页也要能关
            Box(
                Modifier
                    .align(Alignment.TopStart)
                    .padding(16.dp)
                    .size(38.dp)
                    .clip(FnShape.Full)
                    .background(Glass.Fill)
                    .border(1.dp, Glass.StrokePill, FnShape.Full)
                    .clickable(onClick = onDismiss),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Rounded.Close, contentDescription = "关闭扫码", tint = FnColor.Fg, modifier = Modifier.size(20.dp))
            }
        }
    }
}

/** 取景遮罩：四周压暗 + 中间方形取景框（四角括线）+ 取景框下方提示（含「不是青柠音乐二维码」的临时提示） */
@Composable
private fun ScannerFrame(badMsg: String) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val cut = 256.dp
        val top = maxHeight / 2 - 36.dp - cut / 2
        val left = maxWidth / 2 - cut / 2
        Canvas(Modifier.fillMaxSize()) {
            val cutPx = cut.toPx()
            val leftPx = (size.width - cutPx) / 2f
            val topPx = (size.height - cutPx) / 2f - 36.dp.toPx()
            val scrim = Color.Black.copy(alpha = 0.58f)
            drawRect(scrim, Offset(0f, 0f), Size(size.width, topPx))
            drawRect(scrim, Offset(0f, topPx + cutPx), Size(size.width, size.height - topPx - cutPx))
            drawRect(scrim, Offset(0f, topPx), Size(leftPx, cutPx))
            drawRect(scrim, Offset(leftPx + cutPx, topPx), Size(size.width - leftPx - cutPx, cutPx))

            // 四角括线：白色主线 + 外侧一圈柔光（两个圆头线段在角上自然相接）
            val arm = 30.dp.toPx()
            val w = 3.5.dp.toPx()
            fun corners(color: Color, stroke: Float, inset: Float) {
                val l = leftPx - inset
                val t = topPx - inset
                val r = leftPx + cutPx + inset
                val b = topPx + cutPx + inset
                val segs = listOf(
                    Offset(l, t + arm) to Offset(l, t), Offset(l, t) to Offset(l + arm, t),
                    Offset(r - arm, t) to Offset(r, t), Offset(r, t) to Offset(r, t + arm),
                    Offset(l, b - arm) to Offset(l, b), Offset(l, b) to Offset(l + arm, b),
                    Offset(r - arm, b) to Offset(r, b), Offset(r, b) to Offset(r, b - arm),
                )
                segs.forEach { (a, c) -> drawLine(color, a, c, strokeWidth = stroke, cap = StrokeCap.Round) }
            }
            corners(Color(0x55FFFFFF), w * 3.2f, 2.dp.toPx())
            corners(Color.White, w, 0f)
        }

        // 取景框下方提示（跟着取景框底边排，不随屏高乱跑）
        Column(
            Modifier
                .align(Alignment.TopCenter)
                .padding(top = top + cut + 26.dp)
                .padding(horizontal = 34.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (badMsg.isNotEmpty()) {
                Text(
                    badMsg,
                    fontSize = 13.5.sp,
                    lineHeight = 20.sp,
                    fontWeight = FontWeight.W600,
                    color = FnColor.Sand,
                    textAlign = TextAlign.Center,
                )
            } else {
                Text(
                    "把二维码放进框内，扫到后在手机上确认即可登录",
                    fontSize = 13.sp,
                    lineHeight = 20.sp,
                    fontWeight = FontWeight.W500,
                    color = Color.White.copy(alpha = 0.88f),
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    "二维码在电脑或电视上：打开青柠音乐登录页 → 手机扫码",
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                    color = Color.White.copy(alpha = 0.62f),
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

/** 复用亮度缓冲：避免每帧新分配 w×h 字节（1080p 约 2MB × 10fps）造成频繁 GC */
private class LumaCache {
    var w = 0
    var h = 0
    var luma = ByteArray(0)
    var row = ByteArray(0)
}

/** 取出相机帧的 Y 平面（亮度）交给 ZXing；行跨距大于宽度时按行裁成连续数组（缓冲复用） */
private fun decodeFrame(image: ImageProxy, cache: LumaCache): String? {
    val plane = image.planes.firstOrNull() ?: return null
    val w = image.width
    val h = image.height
    if (w <= 0 || h <= 0) return null
    if (cache.w != w || cache.h != h || cache.luma.size != w * h) {
        cache.w = w
        cache.h = h
        cache.luma = ByteArray(w * h)
    }
    val luma = cache.luma
    val buf = plane.buffer
    buf.rewind()
    val rowStride = plane.rowStride
    if (rowStride == w) {
        buf.get(luma, 0, minOf(luma.size, buf.remaining()))
    } else {
        if (cache.row.size < rowStride) cache.row = ByteArray(rowStride)
        val row = cache.row
        for (y in 0 until h) {
            val pos = y * rowStride
            if (pos >= buf.limit()) break
            buf.position(pos)
            val n = minOf(rowStride, buf.remaining())
            buf.get(row, 0, n)
            System.arraycopy(row, 0, luma, y * w, minOf(w, n))
        }
    }
    return QrDecoder.decodeLuma(luma, w, h)
}

private fun hasCamera(ctx: android.content.Context): Boolean =
    ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

private fun shouldShowRationale(ctx: android.content.Context): Boolean {
    val act = ctx as? androidx.activity.ComponentActivity ?: return false
    return runCatching { act.shouldShowRequestPermissionRationale(Manifest.permission.CAMERA) }.getOrDefault(false)
}

private fun appDetailsIntent(ctx: android.content.Context): Intent =
    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", ctx.packageName, null))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
