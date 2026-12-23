package com.qingning.carmusic.ui.components

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * 右上角时间胶囊的预留宽度。
 *
 * 现在固定非全屏：系统状态栏常驻并自带时间，App 不再画右上角时间胶囊，
 * 顶栏 / 播放页 / 信息面板右侧的预留留白固定为 0。
 */
val ClockReserve: Dp = 0.dp
