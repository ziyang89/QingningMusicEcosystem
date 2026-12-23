package com.qingning.tvmusic.ui.screens

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.qingning.tvmusic.R
import com.qingning.tvmusic.data.LibraryRepository
import com.qingning.tvmusic.ui.components.AmbientBackground
import com.qingning.tvmusic.ui.components.CoverSeed
import com.qingning.tvmusic.ui.theme.FnColor
import java.util.Calendar

/**
 * 启动页：冷启动到首屏数据就绪期间盖在最上层（避免黑屏 / 空壳尴尬）。
 * 内容：品牌 logo + 青柠音乐 / QingNing Music + 按时段的问候语 + 底部「正在连接音乐库」呼吸点。
 */
@Composable
fun SplashScreen(modifier: Modifier = Modifier) {
    val hour = remember { Calendar.getInstance().get(Calendar.HOUR_OF_DAY) }
    val greeting = when (hour) {
        in 0..4 -> "夜深了"
        in 5..10 -> "早上好"
        in 11..12 -> "中午好"
        in 13..17 -> "下午好"
        else -> "晚上好"
    }
    val sub = when (hour) {
        in 0..4 -> "把音量调小一点，听首喜欢的歌"
        in 5..10 -> "新的一天，从一首歌开始"
        in 11..12 -> "午休时间，放点轻松的音乐"
        in 13..17 -> "来点音乐，给下午加点节奏"
        else -> "今晚想听点什么？"
    }

    // 入场：logo 与文案淡入 + 轻微上浮
    var entered by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { entered = true }
    val alpha by animateFloatAsState(if (entered) 1f else 0f, tween(520), label = "splashAlpha")
    val rise by animateFloatAsState(if (entered) 0f else 16f, tween(560), label = "splashRise")

    AmbientBackground(CoverSeed.Fallback, modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.28f)),
        ) {
            // 中心品牌区
            Column(
                Modifier
                    .align(Alignment.Center)
                    .padding(bottom = 26.dp)
                    .graphicsLayer {
                        this.alpha = alpha
                        translationY = rise.dp.toPx()
                    },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Image(
                    painter = painterResource(R.drawable.fn_logo),
                    contentDescription = "青柠音乐",
                    modifier = Modifier.size(112.dp),
                )
                Spacer(Modifier.height(22.dp))
                Text(
                    "青柠音乐",
                    fontSize = 40.sp,
                    lineHeight = 48.sp,
                    fontWeight = FontWeight.W800,
                    color = FnColor.Fg,
                    letterSpacing = 2.sp,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    "QingNing Music",
                    fontSize = 14.sp,
                    lineHeight = 18.sp,
                    fontWeight = FontWeight.W700,
                    color = FnColor.Mint,
                    letterSpacing = 3.sp,
                )
                Spacer(Modifier.height(34.dp))
                Text(
                    greeting,
                    fontSize = 26.sp,
                    lineHeight = 32.sp,
                    fontWeight = FontWeight.W700,
                    color = FnColor.Fg,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    sub,
                    fontSize = 15.sp,
                    lineHeight = 22.sp,
                    color = FnColor.Fg2,
                )
            }

            // 底部：呼吸点 + 提示文案
            Column(
                Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 48.dp)
                    .graphicsLayer { this.alpha = alpha },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                LoadingDots()
                Spacer(Modifier.height(10.dp))
                Text(
                    "正在连接 ${LibraryRepository.serverLabel} 音乐库",
                    fontSize = 12.5.sp,
                    letterSpacing = 1.sp,
                    color = FnColor.Fg3,
                )
            }
        }
    }
}

/** 三个呼吸点：依次亮起，提示正在加载 */
@Composable
private fun LoadingDots() {
    val transition = rememberInfiniteTransition(label = "splashDots")
    Row(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically) {
        repeat(3) { i ->
            val a by transition.animateFloat(
                initialValue = 0.22f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(
                    animation = tween(620, delayMillis = i * 180),
                    repeatMode = RepeatMode.Reverse,
                ),
                label = "dot$i",
            )
            Box(
                Modifier
                    .size(6.dp)
                    .alpha(a)
                    .background(
                        Brush.verticalGradient(listOf(FnColor.Mint, FnColor.BrandSoft)),
                        CircleShape,
                    ),
            )
        }
    }
}
