package com.qingning.phonemusic.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.qingning.phonemusic.ui.theme.FnMotion
import com.qingning.phonemusic.ui.theme.FnShape

/**
 * 手机端底部弹层外壳（队列 / 流转 / 歌曲信息 / 音效 共用）：
 * 遮罩淡入 + 圆角玻璃卡片从底部滑入，四角圆角做成悬浮卡片（根布局已让出系统栏）。
 */
@Composable
fun PhoneSheet(
    visible: Boolean,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(200)),
        exit = fadeOut(tween(160)),
        modifier = Modifier.fillMaxSize(),
    ) {
        Box(Modifier.fillMaxSize()) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.5f))
                    .clickable(interactionSource = null, indication = null, onClick = onDismiss)
            )
            Column(
                modifier
                    .align(Alignment.BottomCenter)
                    .animateEnterExit(
                        enter = slideInVertically(spring(dampingRatio = 0.86f, stiffness = 380f)) { it },
                        exit = slideOutVertically(tween(210, easing = FnMotion.EaseEmphasizedIn)) { it },
                    )
                    .padding(horizontal = 8.dp, vertical = 6.dp)
                    .fillMaxWidth()
                    .clip(FnShape.Xl)
                    // 浮在内容上，先垫一层深色底再叠玻璃，保证底下封面透不上来
                    .background(Color(0xFF151117).copy(alpha = 0.965f))
                    .background(Glass.Fill)
                    .background(Glass.TopSheen)
                    .border(1.dp, Glass.Stroke, FnShape.Xl)
                    .padding(horizontal = 18.dp, vertical = 12.dp),
                content = content,
            )
        }
    }
}

/** 弹层顶部的小横条（下拉把手） */
@Composable
fun SheetHandle() {
    Box(
        Modifier
            .padding(top = 2.dp, bottom = 10.dp)
            .width(36.dp)
            .height(4.dp)
            .clip(RoundedCornerShape(percent = 50))
            .background(Color.White.copy(alpha = 0.22f))
    )
}
