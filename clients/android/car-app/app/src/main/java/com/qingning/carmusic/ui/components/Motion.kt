package com.qingning.carmusic.ui.components

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalView
import com.qingning.carmusic.ui.theme.FnMotion

/**
 * 按压回弹（M3 Expressive 的 touch feedback）：按下缩到 [pressedScale]，松手用带一点弹性的
 * spring 弹回。必须把同一个 interaction 传给 clickable(interactionSource = ...) 才收得到按压态。
 * 放在 Modifier 链最外层（size 之后、clip 之前），整块（背景 + 描边 + 图标）一起缩放。
 */
@Composable
fun Modifier.pressScale(
    interaction: MutableInteractionSource,
    pressedScale: Float = 0.90f,
    haptic: Boolean = true,
): Modifier {
    val pressed by interaction.collectIsPressedAsState()
    // 规范要求：按钮点击要有震动反馈（车机戴手套/盲操时触觉确认）
    val view = LocalView.current
    var wasPressed by remember { mutableStateOf(false) }
    LaunchedEffect(pressed) {
        if (pressed && !wasPressed && haptic) {
            view.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
        }
        wasPressed = pressed
    }
    val s by animateFloatAsState(
        targetValue = if (pressed) pressedScale else 1f,
        animationSpec = spring(dampingRatio = 0.55f, stiffness = 900f),
        label = "pressScale",
    )
    return this.graphicsLayer {
        scaleX = s
        scaleY = s
    }
}

/*
 * 三种 AnimatedContent 过渡手感，播放页与左栏播放胶囊共用（同一种切换两处必须一致，
 * 否则一屏里会出现两种节奏）。用法：transitionSpec = trackSwap()
 */

/** 换歌：旧歌名淡出，新歌名从下浮入 */
fun <S> trackSwap(): AnimatedContentTransitionScope<S>.() -> ContentTransform = {
    (fadeIn(tween(240, delayMillis = 30, easing = FnMotion.EaseStandard)) +
        slideInVertically(tween(300, delayMillis = 20, easing = FnMotion.EaseEmphasized)) { it / 5 })
        .togetherWith(fadeOut(tween(120, easing = FnMotion.EaseEmphasizedIn)))
}

/** 播放模式三态切换：旧图标缩小淡出，新图标弹性放大淡入 */
fun <S> modeSwap(): AnimatedContentTransitionScope<S>.() -> ContentTransform = {
    (fadeIn(tween(160)) + scaleIn(tween(260, easing = FnMotion.EaseEmphasized), initialScale = 0.5f))
        .togetherWith(fadeOut(tween(100)) + scaleOut(tween(120), targetScale = 0.6f))
}

/** 播放 / 暂停键：比模式切换更快一点，放大起点也更小 */
fun <S> playSwap(): AnimatedContentTransitionScope<S>.() -> ContentTransform = {
    (fadeIn(tween(140)) + scaleIn(tween(240, easing = FnMotion.EaseEmphasized), initialScale = 0.4f))
        .togetherWith(fadeOut(tween(90)) + scaleOut(tween(120), targetScale = 0.6f))
}
