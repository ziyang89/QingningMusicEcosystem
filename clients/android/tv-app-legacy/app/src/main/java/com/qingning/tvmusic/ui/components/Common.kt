package com.qingning.tvmusic.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material3.Icon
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.qingning.tvmusic.playback.PlayMode
import com.qingning.tvmusic.ui.theme.FnColor
import com.qingning.tvmusic.ui.theme.FnMotion
import com.qingning.tvmusic.ui.theme.FnShape

/** 8 组封面配色，对应设计稿 a1–a8 */
private val Palettes = listOf(
    Triple(Color(0xFF3B2230), Color(0xFF7C2233), Color(0xFFFF9AAA)),
    Triple(Color(0xFF1E2A22), Color(0xFF2F5E4A), Color(0xFFA9D8C7)),
    Triple(Color(0xFF23202E), Color(0xFF3C3556), Color(0xFFB9A7FF)),
    Triple(Color(0xFF2B2118), Color(0xFF5E3F22), Color(0xFFF0C6A8)),
    Triple(Color(0xFF1B2430), Color(0xFF2C4658), Color(0xFF8FD3E8)),
    Triple(Color(0xFF2A1F1C), Color(0xFF5E332B), Color(0xFFFFB08A)),
    Triple(Color(0xFF20222B), Color(0xFF3A3F52), Color(0xFFA8B6D8)),
    Triple(Color(0xFF1E2118), Color(0xFF3F4A2A), Color(0xFFD7E39A)),
)

/** 8 组占位渐变，启动时各建一次；列表滚动时不重复 new Brush */
private val PaletteBrushes = Palettes.map { p ->
    Brush.linearGradient(listOf(p.second, p.first, p.first))
}

/** chip 的渐变也预先建好（品牌/薄荷两套） */
private val MintChipBg = Brush.verticalGradient(
    listOf(FnColor.Mint.copy(alpha = 0.20f), FnColor.Mint.copy(alpha = 0.12f)),
)
private val BrandChipBg = Brush.verticalGradient(listOf(FnColor.Brand, FnColor.BrandDeep))

/** 封面：程序化渐变 + 半透明圆占位，接入真实封面后替换 Canvas 分支即可 */
@Composable
fun AlbumArt(
    palette: Int,
    modifier: Modifier = Modifier,
    shape: Shape = FnShape.Lg,
    coverUrl: String? = null,
    /** 让不同尺寸的同一封面共用内存缓存（首页推荐大卡 150dp 与海报 148dp 共用，切预览时秒出图不闪占位） */
    memCacheKey: String? = null,
) {
    val index = ((palette % Palettes.size) + Palettes.size) % Palettes.size
    val p = Palettes[index]
    // 换封面时（首页大卡随焦点切换预览、切歌换封面）把上一张已加载的图当 placeholder，
    // 直到新图就绪才替换，避免异步加载期间整块封面闪回占位色块
    var lastLoaded by remember { mutableStateOf<Painter?>(null) }
    Box(modifier.clip(shape)) {
        // 封面出图后就不再绘制底下的渐变 + 圆环占位（列表滚动时每帧少画一次渐变和 3 个圆）
        if (coverUrl.isNullOrBlank() || lastLoaded == null) {
            Box(
                Modifier
                    .matchParentSize()
                    .background(PaletteBrushes[index]),
            )
            Canvas(Modifier.matchParentSize()) {
                val r = size.minDimension
                drawCircle(
                    color = p.third.copy(alpha = 0.34f),
                    radius = r * 0.30f,
                    center = Offset(r * 0.66f, r * 0.68f),
                )
                drawCircle(
                    color = p.third.copy(alpha = 0.20f),
                    radius = r * 0.20f,
                    center = Offset(r * 0.26f, r * 0.28f),
                )
                drawCircle(
                    color = Color.White.copy(alpha = 0.10f),
                    radius = r * 0.46f,
                    center = Offset(r * 0.5f, r * 0.5f),
                    style = Stroke(width = r * 0.006f),
                )
            }
        }
        if (!coverUrl.isNullOrBlank()) {
            val ctx = LocalContext.current
            val model = remember(coverUrl, memCacheKey) {
                ImageRequest.Builder(ctx)
                    .data(coverUrl)
                    .apply { if (memCacheKey != null) memoryCacheKey(memCacheKey) }
                    .build()
            }
            AsyncImage(
                model = model,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                placeholder = lastLoaded,
                onSuccess = { lastLoaded = it.painter },
                modifier = Modifier.matchParentSize(),
            )
        }
        Box(
            Modifier
                .matchParentSize()
                .border(1.dp, Color.White.copy(alpha = 0.045f), shape),
        )
    }
}

enum class ChipTone { Neutral, Mint, Brand }

/** 胶囊 chip：中性 / 薄荷（已连接）/ 品牌（选中） */
@Composable
fun FnChip(
    text: String,
    modifier: Modifier = Modifier,
    tone: ChipTone = ChipTone.Neutral,
    height: Dp = 38.dp,
    fontSize: TextUnit = 14.sp,
    selected: Boolean = false,
    onClick: (() -> Unit)? = null,
) {
    // 中性 chip 走柔光玻璃，不再铺实心深灰块
    val bg = when (tone) {
        ChipTone.Neutral -> Glass.FillSoft
        ChipTone.Mint -> MintChipBg
        ChipTone.Brand -> BrandChipBg
    }
    val fg = when (tone) {
        ChipTone.Neutral -> FnColor.Fg2
        ChipTone.Mint -> FnColor.Mint
        ChipTone.Brand -> FnColor.OnBrand
    }
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val ring by animateColorAsState(
        targetValue = if (focused || selected) FnColor.Mint else Color.Transparent,
        animationSpec = FnMotion.EffectsColor,
        label = "chipRing",
    )
    val shape = RoundedCornerShape(percent = 50)

    Box(
        modifier
            .height(height)
            .pressScale(interaction, pressedScale = 0.94f)
            .clip(shape)
            .background(bg)
            .background(Glass.TopSheen)
            .then(
                if (tone == ChipTone.Neutral) Modifier.border(1.dp, Glass.Stroke, shape)
                else Modifier.border(1.dp, FnColor.Mint.copy(alpha = 0.22f), shape)
            )
            .border(1.5.dp, ring, shape)
            .then(
                if (onClick != null) {
                    Modifier
                        .clickable(interactionSource = interaction, indication = null, onClick = onClick)
                        .focusable(interactionSource = interaction)
                } else Modifier
            )
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text = text, color = fg, style = MaterialTheme.typography.labelMedium, fontSize = fontSize)
    }
}

/** 区块标题 */
@Composable
fun SectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, style = MaterialTheme.typography.titleLarge, color = FnColor.Fg)
        trailing?.invoke()
    }
}

/** 方形/圆形图标按钮：统一焦点环与 76dp 下限 */
@Composable
fun IconBox(
    modifier: Modifier = Modifier,
    size: Dp = 76.dp,
    shape: Shape = FnShape.Full,
    background: Color = FnColor.ContainerHigh,
    onClick: () -> Unit,
    content: @Composable () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    Box(
        modifier
            .size(size)
            .pressScale(interaction)
            .clip(shape)
            .background(background)
            .border(2.dp, if (focused) FnColor.Mint else Color.Transparent, shape)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .focusable(interactionSource = interaction),
        contentAlignment = Alignment.Center,
    ) { content() }
}

/** 毫秒 → m:ss（超过 1 小时显示 h:mm:ss）；播放页 / 进度条 / 队列共用（原先在已删的旧组件文件里） */
fun formatTime(ms: Long): String {
    val total = (ms / 1000).coerceAtLeast(0)
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    // 手写补零：进度条每 300ms 调一次，String.format 每次都要建 Formatter，太浪费
    val ss = if (s < 10) "0$s" else "$s"
    return if (h > 0) "$h:${if (m < 10) "0$m" else "$m"}:$ss" else "$m:$ss"
}

/** 字节 → 可读容量。设置页缓存占用、播放页文件大小、清缓存 Toast 共用同一份口径 */
fun formatBytes(bytes: Long): String = when {
    bytes >= 1L shl 30 -> "%.2f GB".format(bytes / 1073741824.0)
    bytes >= 1L shl 20 -> "%.1f MB".format(bytes / 1048576.0)
    bytes <= 0L -> "0 KB"
    else -> "${bytes / 1024} KB"
}

/** 收藏图标：实心 = 已收藏，空心 = 未收藏，无障碍文案一起给（列表 / 播放页 / 左栏共用） */
@Composable
fun FavoriteIcon(fav: Boolean, tint: Color, size: Dp = 22.dp) {
    Icon(
        if (fav) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
        if (fav) "取消收藏" else "收藏",
        tint = tint,
        modifier = Modifier.size(size),
    )
}

/** 播放模式图标：列表循环 / 单曲循环 / 随机（播放页与左栏播放胶囊共用） */
@Composable
fun PlayModeIcon(mode: PlayMode, tint: Color, size: Dp = 26.dp) {
    Icon(
        when (mode) {
            PlayMode.ListLoop -> Icons.Rounded.Repeat
            PlayMode.RepeatOne -> Icons.Rounded.RepeatOne
            PlayMode.Shuffle -> Icons.Rounded.Shuffle
        },
        mode.label,
        tint = tint,
        modifier = Modifier.size(size),
    )
}
