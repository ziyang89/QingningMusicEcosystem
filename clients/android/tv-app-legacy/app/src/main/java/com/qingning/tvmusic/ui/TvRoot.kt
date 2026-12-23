package com.qingning.tvmusic.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.qingning.tvmusic.R
import com.qingning.tvmusic.data.OnlineAssets
import com.qingning.tvmusic.data.model.LinkState
import com.qingning.tvmusic.keys.CarKeyRouter
import com.qingning.tvmusic.keys.MediaKeyHandler
import com.qingning.tvmusic.playback.PlaybackBridge
import com.qingning.tvmusic.ui.components.AmbientBackground
import com.qingning.tvmusic.ui.components.CoverSeed
import com.qingning.tvmusic.ui.components.Glass
import com.qingning.tvmusic.ui.screens.ConnectScreen
import com.qingning.tvmusic.ui.screens.HomeScreen
import com.qingning.tvmusic.ui.screens.LibraryScreen
import com.qingning.tvmusic.ui.screens.LyricsScreen
import com.qingning.tvmusic.ui.screens.PlayerScreen
import com.qingning.tvmusic.ui.screens.QueueScreen
import com.qingning.tvmusic.ui.screens.SearchScreen
import com.qingning.tvmusic.ui.screens.SettingsScreen
import com.qingning.tvmusic.ui.screens.SplashScreen
import com.qingning.tvmusic.ui.theme.FnColor
import com.qingning.tvmusic.ui.theme.FnMotion
import com.qingning.tvmusic.ui.theme.FnShape
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** 焦点滚动动画：默认行为在盒子上几乎是瞬间硬跳，改成 200ms 缓动，整页跟随焦点平移更稳 */
@OptIn(ExperimentalFoundationApi::class)
private object TvBringIntoViewSpec : BringIntoViewSpec {
    override val scrollAnimationSpec: AnimationSpec<Float> =
        tween(durationMillis = 200, easing = FastOutSlowInEasing)
}

/** 电视端壳层：左侧导航 + 内容区 + 底部常驻播放条；播放页/歌词页/队列为全屏覆盖层 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TvRoot(vm: TvViewModel = viewModel()) {
    val ctx = LocalContext.current

    LaunchedEffect(Unit) {
        PlaybackBridge.connect(ctx)
        vm.attachPlayer()
        vm.restoreSession(ctx)
    }

    DisposableEffect(Unit) {
        val handler = MediaKeyHandler(
            onToggle = { if (vm.queue.isNotEmpty()) vm.toggle() },
            onPlay = { if (vm.queue.isNotEmpty() && !vm.playing) vm.toggle() },
            onPause = { if (vm.playing) vm.toggle() },
            onNext = { if (vm.queue.isNotEmpty()) vm.next() },
            onPrevious = { if (vm.queue.isNotEmpty()) vm.previous() },
        )
        CarKeyRouter.handler = handler
        onDispose { if (CarKeyRouter.handler === handler) CarKeyRouter.handler = null }
    }

    LaunchedEffect(vm.current.id) { vm.loadLyric() }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> vm.setAppForeground(true)
                Lifecycle.Event.ON_STOP -> {
                    vm.setAppForeground(false)
                    // 退到后台（Home / 切到别的应用 / 息屏）停止播放
                    vm.pauseIfPlaying()
                    vm.persistSession()
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    var seed by remember { mutableStateOf(CoverSeed.Fallback) }
    val mainState = rememberSaveableStateHolder()
    // 覆盖层关闭后通知当前页面把焦点收回到首个可聚焦元素（否则遥控器焦点会丢）
    var overlayTick by remember { mutableStateOf(0) }
    LaunchedEffect(vm.overlay) {
        if (vm.overlay == Overlay.None) overlayTick++
    }
    val currentCover = OnlineAssets.coverUrl(vm.current)
    LaunchedEffect(currentCover) {
        seed = CoverSeed.of(ctx, currentCover)
    }

    BackHandler(enabled = vm.overlay != Overlay.None) { vm.closeOverlay() }

    AmbientBackground(seed, Modifier.fillMaxSize()) {
        // 覆盖层打开时底层所有 tvInteractive 的 clickable/focusable（保留裁剪与视觉）；
        // 焦点带动的列表滚动改成 240ms 缓动，避免遥控器每按一下就整页硬跳（看起来像在晃）
        //
        // 覆盖层（播放页/队列/歌词页）打开时，底层主界面直接移出组合而不是仅禁用 focusable：
        // 被禁用 focusable 的 LazyColumn（音乐库/队列 3974 首）仍留在焦点搜索树里，
        // 一旦焦点搜索进入这种“全列表不可聚焦”的 Lazy 列表，Compose 会沿 beyond-bounds
        // 把 3974 个 item 逐个 measure/组合出来找焦点 → 主线程卡死 20s+ 后 ANR 闪退。
        // 用 SaveableStateHolder 保留各页 rememberSaveable 状态（列表滚动位置等）。
        CompositionLocalProvider(
            LocalTvInteractiveEnabled provides (vm.overlay == Overlay.None),
            LocalBringIntoViewSpec provides TvBringIntoViewSpec,
        ) {
            if (vm.link is LinkState.Online) {
                if (vm.overlay == Overlay.None) {
                    mainState.SaveableStateProvider("main") { TvMainFrame(vm, overlayTick) }
                }
            } else {
                ConnectScreen(vm)
            }
        }

        AnimatedVisibility(
            visible = vm.overlay == Overlay.Player || vm.overlay == Overlay.PlayerQueue,
            enter = slideInVertically(tween(320, easing = FnMotion.EaseEmphasized)) { it / 3 } +
                fadeIn(tween(220)),
            exit = slideOutVertically(tween(260, easing = FnMotion.EaseEmphasizedIn)) { it / 3 } +
                fadeOut(tween(180)),
        ) {
            PlayerScreen(vm, seed)
        }

        // 播放页已合并歌词页（歌词直接显示在播放页内），不再有独立的歌词页覆盖层

        QueueScreen(vm, visible = vm.overlay == Overlay.Queue || vm.overlay == Overlay.PlayerQueue)

        // 启动页：冷启动到首屏就绪期间盖在最上层（避免几秒黑屏/空壳）；最短展示 1.3s，数据就绪后淡出
        var splashVisible by remember { mutableStateOf(true) }
        LaunchedEffect(Unit) {
            val t0 = android.os.SystemClock.elapsedRealtime()
            while (!vm.bootReady && android.os.SystemClock.elapsedRealtime() - t0 < 6000L) {
                delay(60)
            }
            val remain = 1300L - (android.os.SystemClock.elapsedRealtime() - t0)
            if (remain > 0L) delay(remain)
            splashVisible = false
        }
        AnimatedVisibility(
            visible = splashVisible,
            enter = androidx.compose.animation.EnterTransition.None,
            exit = fadeOut(tween(380)),
        ) {
            SplashScreen()
        }
    }
}

/** 从 Compose LocalContext 找到宿主 Activity（用于返回键退出到桌面） */
private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/**
 * 主界面框架（对齐车机版）：顶部导航栏 + 左侧常驻播放侧 + 右侧内容区。
 * 原左侧导航栏 / 底部播放条已移除——底部播放条遥控器不好操作，现在播放控制全部收进左栏变成可聚焦按钮。
 */
@Composable
private fun TvMainFrame(vm: TvViewModel, overlayTick: Int) {
    val ctx = LocalContext.current
    val navRequesters = remember { mutableMapOf<String, FocusRequester>() }
    fun navReq(key: String): FocusRequester = navRequesters.getOrPut(key) { FocusRequester() }

    // 返回键：不在首页 → 先回到首页推荐页；已经在首页推荐页 → 直接退出到桌面
    BackHandler(enabled = vm.overlay == Overlay.None) {
        if (vm.dest != Dest.Home) {
            vm.select(Dest.Home)
        } else {
            ctx.findActivity()?.finish()
        }
    }

    Column(Modifier.fillMaxSize()) {
        TvTopNav(
            vm = vm,
            onFocusKey = { _, _ -> },
            requester = { key -> navReq(key) },
        )
        Row(Modifier.weight(1f).fillMaxWidth()) {
            // 左侧常驻播放侧（车机同款 380dp）：封面 / 歌名 / 标签 / 歌词预览 / 玻璃播放胶囊
            TvPlayerRail(vm)
            // 右侧内容区
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .padding(start = 0.dp, end = 36.dp, top = 10.dp, bottom = 22.dp),
            ) {
                AnimatedContent(
                    targetState = vm.dest,
                    transitionSpec = {
                        (fadeIn(tween(220, delayMillis = 30, easing = FnMotion.EaseEmphasized)) +
                            scaleIn(tween(280, delayMillis = 20, easing = FnMotion.EaseEmphasized), initialScale = 0.985f))
                            .togetherWith(fadeOut(tween(130, easing = FnMotion.EaseEmphasizedIn)))
                    },
                    label = "tvDest",
                    modifier = Modifier.fillMaxSize(),
                ) { d ->
                    when (d) {
                        Dest.Home -> HomeScreen(vm, overlayTick)
                        Dest.Library -> LibraryScreen(
                            vm,
                            // 从顶栏点「音乐库」时不抢焦点：tick 传 0 且不自动聚焦，焦点留在顶栏 tab 上；
                            // 覆盖层返回（navFromRail 已在 closeOverlay 清掉）或首页卡片入口仍聚焦首项
                            refocusTick = if (vm.navFromRail) 0 else overlayTick,
                            autoFocus = !vm.navFromRail,
                        )
                        Dest.Search -> SearchScreen(vm, overlayTick)
                        Dest.Settings -> SettingsScreen(vm, overlayTick)
                    }
                }
            }
        }
    }
}

