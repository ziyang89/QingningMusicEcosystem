package com.qingning.carmusic.ui.screens

import com.qingning.carmusic.data.OnlineAssets
import android.media.AudioManager
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.qingning.carmusic.data.model.Track
import com.qingning.carmusic.ui.CarViewModel
import com.qingning.carmusic.ui.components.AlbumArt
import com.qingning.carmusic.ui.components.AmbientBackground
import com.qingning.carmusic.ui.components.FnChip
import com.qingning.carmusic.ui.components.GlassIcon
import com.qingning.carmusic.ui.components.ScrollingLyric
import com.qingning.carmusic.ui.theme.FnColor
import com.qingning.carmusic.ui.theme.FnShape
import kotlinx.coroutines.delay

/** 音量行左右两个槽位（喇叭图标 / 百分比）的宽度：必须等宽，音量条才会精确落在中轴上 */
private val VolumeSide = 60.dp

/**
 * 驾驶态：左边音乐信息 + 传输键，右边 CD。
 *
 * 左列分三段，整列在可用高度里垂直居中：
 *   上段 信息（队列行 / 歌名 / 歌手 / 格式）
 *   中段 只留一行歌词（驾驶时扫一眼就够，不做整屏滚动）
 *   下段 音量 + 三个巨大传输键
 * 三段拉开是为了把歌词塞进中间那道空档：信息上移、按键下移，视线不用来回找。
 *
 * 封面做成光盘：圆形裁切封面 + 细密同心纹路，不打中心孔，播放时匀速转。
 */
@Composable
fun DrivingScreen(vm: CarViewModel, seed: Color = Color(0xFF3A2430)) {
    val track = vm.current
    val ctx = LocalContext.current
    val audio = remember { ctx.getSystemService(AudioManager::class.java) }
    val maxVol = remember { audio?.getStreamMaxVolume(AudioManager.STREAM_MUSIC)?.coerceAtLeast(1) ?: 1 }
    var volume by remember { mutableStateOf(audio?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: 0) }
    // 界面统一显示 0–100 的百分比，不暴露设备原始档位（不同平板 15 / 100 / 150 都有）
    val volumePercent = ((volume * 100f / maxVol) + 0.5f).toInt().coerceIn(0, 100)

    // 系统媒体音量（方向盘/实体旋钮改的）也同步回音量条
    LaunchedEffect(Unit) {
        while (true) {
            val cur = audio?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: 0
            if (cur != volume) volume = cur
            delay(400)
        }
    }

    // 真实时间：驾驶态顶栏放一枚更大的时间胶囊（与其它页同款，只是字号更大）
    // 驾驶态要低干扰：氛围色保留一点方向感，再压一层暗罩把对比度拉回固定值
    AmbientBackground(seed, Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.36f)))

        Column(Modifier.fillMaxSize().padding(horizontal = 48.dp, vertical = 18.dp)) {

            // 顶栏保持左右两端：左边状态、右边时间与退出
            Row(Modifier.fillMaxWidth().height(64.dp), verticalAlignment = Alignment.CenterVertically) {
                FnChip("驾驶模式", tone = com.qingning.carmusic.ui.components.ChipTone.Mint, height = 44.dp, fontSize = 15.sp)
                Spacer(Modifier.weight(1f))
                GlassIcon(onClick = vm::closeOverlay, size = 52.dp) {
                    Icon(Icons.Rounded.Close, "退出驾驶态", tint = FnColor.Fg2, modifier = Modifier.size(24.dp))
                }
            }

            BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
                // 封面放大：最多占 36% 宽，且不高于可用高度
                val art = minOf(maxHeight * 0.92f, maxWidth * 0.36f)
                // 左列只拿剩下的 54%，中间留出空档 —— 中轴因此比「把剩下的都给左列」时左移；
                // 右侧再留一条和中间空档等宽的边距，把 CD 盘整体往左收，右缘不再贴边
                val gap = maxWidth * 0.08f

                Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {

                    // ---------- 左：信息 / 歌词 / 操作，三段一条中轴 ----------
                    Column(
                        Modifier.weight(1f).fillMaxHeight(),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        // 上段：曲目信息
                        Text(
                            "正在播放 · 队列 ${vm.index + 1} / ${vm.queue.size}",
                            style = MaterialTheme.typography.labelSmall,
                            color = FnColor.Mint,
                        )
                        Spacer(Modifier.height(10.dp))
                        Text(
                            track.title,
                            fontSize = 38.sp,
                            lineHeight = 48.sp,
                            fontWeight = FontWeight.W700,
                            color = FnColor.Fg,
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "${track.artist} · 《${track.album}》",
                            style = MaterialTheme.typography.titleLarge,
                            color = FnColor.Fg2,
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.fillMaxWidth(),
                        )

                        Spacer(Modifier.height(16.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            FnChip(track.format, height = 38.dp)
                        }

                        Spacer(Modifier.height(44.dp))

                        // 中段：单行歌词。复用滚动歌词组件，visibleLines = 1 就是「只露当前一句」，
                        // 换行时旧句往上滑出、新句从下滑入
                        ScrollingLyric(
                            lyrics = vm.lyrics,
                            positionMs = { vm.positionMs },
                            modifier = Modifier.fillMaxWidth(),
                            visibleLines = 1,
                            lineHeight = 56.dp,
                            activeSize = 28.sp,
                            activeLineHeight = 38.sp,
                            emptyHint = "暂无歌词",
                        )

                        Spacer(Modifier.height(44.dp))

                        // 下段：系统媒体音量（真实 AudioManager，可点按/拖动）+ 传输键
                        // 左右各留一个**等宽**槽（喇叭图标 / 百分比），音量条才会正好落在中轴上，
                        // 和上面的歌名、下面的传输键同一条竖线；不然左图标窄、右百分比宽，整条会偏左
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.width(VolumeSide), contentAlignment = Alignment.Center) {
                                Icon(
                                    Icons.Rounded.VolumeUp,
                                    "音量",
                                    tint = FnColor.Fg2,
                                    modifier = Modifier.size(26.dp),
                                )
                            }
                            Spacer(Modifier.width(10.dp))
                            VolumeBar(
                                fraction = volume.toFloat() / maxVol,
                                width = 320.dp,
                                onFraction = { f ->
                                    val target = (f * maxVol + 0.5f).toInt().coerceIn(0, maxVol)
                                    if (target != volume) {
                                        runCatching {
                                            audio?.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0)
                                        }
                                        volume = target
                                    }
                                },
                            )
                            Spacer(Modifier.width(10.dp))
                            // 百分比（0–100）两位数/三位数都能放下，不再显示设备原始档位
                            Box(Modifier.width(VolumeSide), contentAlignment = Alignment.Center) {
                                Text(
                                    "$volumePercent%",
                                    fontSize = 22.sp,
                                    lineHeight = 28.sp,
                                    fontWeight = FontWeight.W700,
                                    color = FnColor.Fg,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        }

                        Spacer(Modifier.height(30.dp))

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(30.dp),
                        ) {
                            GlassIcon(onClick = vm::previous, size = 96.dp) {
                                Icon(Icons.Rounded.SkipPrevious, "上一首", tint = FnColor.Fg, modifier = Modifier.size(42.dp))
                            }
                            Box(
                                Modifier
                                    .size(120.dp)
                                    .clip(FnShape.Full)
                                    .background(FnColor.Brand)
                                    .clickable(onClick = vm::toggle),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    if (vm.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                    "播放暂停",
                                    tint = FnColor.OnBrand,
                                    modifier = Modifier.size(58.dp),
                                )
                            }
                            GlassIcon(onClick = vm::next, size = 96.dp) {
                                Icon(Icons.Rounded.SkipNext, "下一首", tint = FnColor.Fg, modifier = Modifier.size(42.dp))
                            }
                        }
                    }

                    Spacer(Modifier.width(gap))

                    // ---------- 右：光盘（不打孔，整体放大） ----------
                    CdDisc(track, art, vm.playing)
                    // 右侧边距：把盘面从右缘往左推，视觉中心和左列更平衡
                    Spacer(Modifier.width(gap))
                }
            }
        }
    }
}

/** 驾驶态音量条：点哪跳哪 + 按住横拖，松手目标音量实时写入系统媒体流 */
@Composable
private fun VolumeBar(fraction: Float, width: Dp, onFraction: (Float) -> Unit) {
    val f = fraction.coerceIn(0f, 1f)
    Box(
        Modifier
            .width(width)
            .height(40.dp)
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    val w = size.width.toFloat().coerceAtLeast(1f)
                    onFraction((down.position.x / w).coerceIn(0f, 1f))
                    down.consume()
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) break
                        onFraction((change.position.x / w).coerceIn(0f, 1f))
                        change.consume()
                    }
                }
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(8.dp)
                .clip(FnShape.Full)
                .background(Color.White.copy(alpha = 0.20f))
        )
        if (f > 0f) {
            Box(
                Modifier
                    .fillMaxWidth(f)
                    .height(8.dp)
                    .clip(FnShape.Full)
                    .background(FnColor.Brand)
            )
        }
        // 拇指点：始终显示，车上不用低头找进度
        Box(
            Modifier
                .fillMaxWidth(f.coerceAtLeast(0.001f))
                .height(40.dp),
            contentAlignment = Alignment.CenterEnd,
        ) {
            Box(
                Modifier
                    .size(20.dp)
                    .clip(FnShape.Full)
                    .background(Color.White)
            )
        }
    }
}

/**
 * 光盘封面：圆形裁切 + 一圈细纹，不打中心孔，播放时匀速旋转。
 *
 * 旋转用 `Animatable` 而不是 `rememberInfiniteTransition`：暂停时前者能就地停住，
 * 后者只能一直转或归零重来，会突然跳一下角度。
 */
@Composable
private fun CdDisc(track: Track, size: Dp, playing: Boolean) {
    val angle = remember { Animatable(0f) }

    LaunchedEffect(playing) {
        if (!playing) return@LaunchedEffect
        while (true) {
            val from = angle.value % 360f
            angle.snapTo(from)
            // 10 秒一圈，比真实 CD 慢，车机上不晃眼
            angle.animateTo(from + 360f, tween(durationMillis = 10_000, easing = LinearEasing))
        }
    }

    Box(Modifier.size(size), contentAlignment = Alignment.Center) {
        // 盘底：深色径向渐变，给圆盘一点厚度感
        Box(
            Modifier
                .matchParentSize()
                .clip(CircleShape)
                .background(
                    Brush.radialGradient(
                        colors = listOf(Color(0xFF3A3742), Color(0xFF141318), Color(0xFF07070A)),
                    )
                )
        )

        // 盘面：封面 + 纹路，一起转（不打中心孔，封面整片铺满）
        Box(
            Modifier
                .matchParentSize()
                .graphicsLayer { rotationZ = angle.value }
                .clip(CircleShape)
        ) {
            AlbumArt(track.palette, Modifier.matchParentSize(), CircleShape, coverUrl = OnlineAssets.coverUrl(track))

            Canvas(Modifier.matchParentSize()) {
                val r = this.size.minDimension / 2f
                // 数据区细纹（比原版多铺到更靠中心的位置，去掉孔之后盘心不空）
                for (i in 1..16) {
                    drawCircle(
                        color = Color.White.copy(alpha = 0.05f),
                        radius = r * (0.34f + i * 0.040f),
                        style = Stroke(width = r * 0.007f),
                    )
                }
            }
        }

        // 高光与描边不跟着转：光源固定在屏幕这边，转起来才有金属感
        Canvas(Modifier.matchParentSize()) {
            val r = this.size.minDimension / 2f
            drawArc(
                color = Color.White.copy(alpha = 0.10f),
                startAngle = 200f,
                sweepAngle = 46f,
                useCenter = false,
                topLeft = Offset(r * 0.10f, r * 0.10f),
                size = Size(this.size.width - r * 0.20f, this.size.height - r * 0.20f),
                style = Stroke(width = r * 0.10f, cap = StrokeCap.Round),
            )
            drawArc(
                color = Color.White.copy(alpha = 0.06f),
                startAngle = 20f,
                sweepAngle = 26f,
                useCenter = false,
                topLeft = Offset(r * 0.22f, r * 0.22f),
                size = Size(this.size.width - r * 0.44f, this.size.height - r * 0.44f),
                style = Stroke(width = r * 0.06f, cap = StrokeCap.Round),
            )
        }

        Box(
            Modifier
                .matchParentSize()
                .border(1.dp, Color.White.copy(alpha = 0.12f), CircleShape)
        )
    }
}
