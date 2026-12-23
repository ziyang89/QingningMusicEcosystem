package com.qingning.carmusic.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.DirectionsCar
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.qingning.carmusic.R
import com.qingning.carmusic.ui.Dest
import com.qingning.carmusic.ui.theme.Dim
import com.qingning.carmusic.ui.theme.FnColor
import com.qingning.carmusic.ui.theme.FnShape

/**
 * 顶栏：QQ 音乐车机版同构 —— 圆标 + 搜索胶囊 + 文字 tab + 右侧圆形图标。
 * 没有左侧导航条，导航全靠这排 tab，把整块左侧让给「正在播放」。
 */
@Composable
fun CarTopNav(
    dest: Dest,
    onSelect: (Dest) -> Unit,
    onDrive: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .height(Dim.TopBar)
            .padding(start = Dim.Gutter, end = Dim.Gutter, top = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 品牌圆标：用正式 App 图标（红底白色音符），不再用占位的渐变圆 + MusicNote
        Image(
            painter = painterResource(R.drawable.fn_logo),
            contentDescription = "青柠音乐",
            modifier = Modifier
                .size(44.dp)
                .clip(CircleShape),
        )

        Spacer(Modifier.width(18.dp))

        // 搜索胶囊：实心一档，和玻璃浮层区分开。
        // 只在非搜索页显示；点它跳到搜索页（SearchScreen 自动聚焦并弹键盘），进搜索页后它就消失。
        if (dest != Dest.Search) {
            Row(
                Modifier
                    .width(304.dp)
                    .height(52.dp)
                    .clip(FnShape.Full)
                    .background(Color.White.copy(alpha = 0.055f))
                    .clickable { onSelect(Dest.Search) },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                Icon(Icons.Rounded.Search, "搜索", tint = FnColor.Fg2, modifier = Modifier.size(22.dp))
                Spacer(Modifier.width(10.dp))
                Text("搜索歌曲、歌手", fontSize = 15.sp, color = FnColor.Fg2)
            }

            Spacer(Modifier.width(28.dp))
        }

        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            // 设置不占 tab：右上角已有齿轮圆键，顶栏两个「设置」重复，去掉这个文字 tab
            NavTab("推荐", dest == Dest.Home) { onSelect(Dest.Home) }
            NavTab("音乐库", dest == Dest.Library) { onSelect(Dest.Library) }
        }

        Spacer(Modifier.weight(1f))

        GlassIcon(onClick = onDrive, size = 52.dp) {
            Icon(Icons.Rounded.DirectionsCar, "驾驶模式", tint = FnColor.Fg, modifier = Modifier.size(25.dp))
        }
        Spacer(Modifier.width(12.dp))
        GlassIcon(onClick = { onSelect(Dest.Settings) }, size = 52.dp) {
            Icon(Icons.Rounded.Settings, "设置", tint = FnColor.Fg, modifier = Modifier.size(25.dp))
        }

        // 右上角留给 AppRoot 那枚固定的时间胶囊（全屏后没有状态栏，时间只能自己画）
        Spacer(Modifier.width(ClockReserve))
    }
}

@Composable
private fun NavTab(label: String, selected: Boolean, onClick: () -> Unit) {
    val interaction = androidx.compose.runtime.remember {
        androidx.compose.foundation.interaction.MutableInteractionSource()
    }
    if (selected) {
        // 选中是实心一档灰 + 品牌色字（车机 QQ 音乐的「我的」就是这个做法），
        // 不做玻璃——顶部这一排是导航，不是浮层
        Box(
            Modifier
                .height(46.dp)
                .clip(FnShape.Full)
                .background(Color.White.copy(alpha = 0.085f))
                .clickable(interactionSource = interaction, indication = null, onClick = onClick)
                .padding(horizontal = 22.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(label, fontSize = 17.sp, fontWeight = FontWeight.W700, color = FnColor.Brand)
        }
    } else {
        Box(
            Modifier
                .height(46.dp)
                .clip(FnShape.Full)
                // 车机不要 ripple：默认 indication 会在深底上糊出一层灰膜
                .clickable(interactionSource = interaction, indication = null, onClick = onClick)
                .padding(horizontal = 22.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(label, fontSize = 17.sp, fontWeight = FontWeight.W500, color = FnColor.Fg2)
        }
    }
}
