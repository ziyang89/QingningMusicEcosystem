package com.qingning.carmusic.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.qingning.carmusic.data.OnlineAssets
import com.qingning.carmusic.data.model.LinkState
import com.qingning.carmusic.keys.CarKeyRouter
import com.qingning.carmusic.keys.MediaKeyHandler
import com.qingning.carmusic.playback.PlaybackBridge
import com.qingning.carmusic.ui.components.AmbientBackground
import com.qingning.carmusic.ui.components.CarTopNav
import com.qingning.carmusic.ui.components.CoverSeed
import com.qingning.carmusic.ui.components.NowPlayingRail
import com.qingning.carmusic.ui.screens.ConnectScreen
import com.qingning.carmusic.ui.screens.DrivingScreen
import com.qingning.carmusic.ui.screens.HomeScreen
import com.qingning.carmusic.ui.screens.LibraryScreen
import com.qingning.carmusic.ui.screens.PlayerScreen
import com.qingning.carmusic.ui.screens.QueueScreen
import com.qingning.carmusic.ui.screens.SearchScreen
import com.qingning.carmusic.ui.screens.SettingsScreen
import com.qingning.carmusic.ui.theme.Dim
import com.qingning.carmusic.ui.theme.FnMotion
import kotlinx.coroutines.delay

/**
 * 车机壳层，照车机 QQ 音乐摆：
 * 顶栏（logo + 搜索胶囊 + tab）/ 左侧常驻正在播放 + 玻璃播放胶囊 / 右侧内容。
 *
 * 播放页与队列是覆盖层，左栏从头到尾不重建 —— 播放状态零中断。
 */
@Composable
fun AppRoot(vm: CarViewModel = viewModel()) {
    val ctx = LocalContext.current

    // 冷启动：挂上播放器并静默恢复曲库（队列就绪后由 VM 自己装队列、随机开播）
    LaunchedEffect(Unit) {
        PlaybackBridge.connect(ctx)
        vm.attachPlayer()
        vm.restoreSession(ctx)
    }

    // 方向盘媒体键：Activity 拦到后经 CarKeyRouter 转成播放动作（曲库没载入前不响应）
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

    // 切歌就跟一次歌词（有缓存时同步命中，不会闪）
    LaunchedEffect(vm.current.id) { vm.loadLyric() }

    // 退到后台的瞬间把「在放哪首 / 放到哪」落盘：进程被系统杀掉后回来能接着放；
    // 同时告诉 VM 前后台状态：后台时进度轮询降频（1.5s 一次），省 CPU / 唤醒
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> vm.setAppForeground(true)
                Lifecycle.Event.ON_STOP -> {
                    vm.setAppForeground(false)
                    vm.persistSession()
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // 整屏氛围色跟着当前封面色走；NAS 没封面时会后台补全，补到后随状态自动重算
    var seed by remember { mutableStateOf(CoverSeed.Fallback) }
    val currentCover = OnlineAssets.coverUrl(vm.current)
    LaunchedEffect(currentCover) {
        seed = CoverSeed.of(ctx, currentCover)
    }

    // 播放页/队列/驾驶态覆盖层开着时，返回键只收起覆盖层
    BackHandler(enabled = vm.overlay != Overlay.None) { vm.closeOverlay() }

    AmbientBackground(seed, Modifier.fillMaxSize()) {

        if (vm.link is LinkState.Online) {
            MainFrame(vm)
        } else {
            ConnectScreen(vm)
        }

        AnimatedVisibility(
            // PlayerQueue 时播放页继续垫在下面，队列关闭只收起抽屉，不切回首页。
            // 进：带一点过冲的 spring 从下弹上来 + 淡入；退：emphasized 加速原路滑下（比进更快）
            visible = vm.overlay == Overlay.Player || vm.overlay == Overlay.PlayerQueue,
            enter = slideInVertically(spring(dampingRatio = 0.86f, stiffness = 360f)) { it } +
                fadeIn(tween(200, easing = FnMotion.EaseStandard)),
            exit = slideOutVertically(tween(280, easing = FnMotion.EaseEmphasizedIn)) { it } +
                fadeOut(tween(180)),
        ) {
            PlayerScreen(vm, seed)
        }

        // 队列抽屉：遮罩淡入 + 抽屉从左侧滑入（过渡在 QueueScreen 内部做，水平位移比整屏下滑更贴合「左侧抽屉」）
        QueueScreen(vm, visible = vm.overlay == Overlay.Queue || vm.overlay == Overlay.PlayerQueue)

        AnimatedVisibility(
            // 驾驶态：整屏从略放大缩回 + 淡入（像聚焦到仪表盘）；退出轻微缩小淡出
            visible = vm.overlay == Overlay.Driving,
            enter = fadeIn(tween(220)) +
                scaleIn(tween(340, easing = FnMotion.EaseEmphasized), initialScale = 1.05f),
            exit = fadeOut(tween(200)) +
                scaleOut(tween(260, easing = FnMotion.EaseEmphasizedIn), targetScale = 1.03f),
        ) {
            DrivingScreen(vm, seed)
        }

    }
}

@Composable
private fun MainFrame(vm: CarViewModel) {
    // 返回键先退出覆盖层 / 回到推荐页，而不是直接把整个 App 杀掉
    BackHandler(enabled = vm.dest != Dest.Home && vm.overlay == Overlay.None) { vm.select(Dest.Home) }

    Column(Modifier.fillMaxSize()) {
        CarTopNav(
            dest = vm.dest,
            onSelect = vm::select,
            onDrive = vm::openDriving,
        )

        Row(Modifier.weight(1f).fillMaxWidth()) {
            NowPlayingRail(vm)

            Box(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .padding(end = Dim.Gutter, bottom = 22.dp)
            ) {
                // 页面切换：fade through + 轻微上浮/放大。进 260~320ms 先快后慢，退 140ms 快速让位
                AnimatedContent(
                    targetState = vm.dest,
                    transitionSpec = {
                        (
                            fadeIn(tween(260, delayMillis = 60, easing = FnMotion.EaseEmphasized)) +
                                slideInVertically(tween(320, delayMillis = 40, easing = FnMotion.EaseEmphasized)) { it / 16 } +
                                scaleIn(tween(320, delayMillis = 40, easing = FnMotion.EaseEmphasized), initialScale = 0.985f)
                            ).togetherWith(
                            fadeOut(tween(140, easing = FnMotion.EaseEmphasizedIn)) +
                                scaleOut(tween(160, easing = FnMotion.EaseEmphasizedIn), targetScale = 0.992f)
                        )
                    },
                    label = "dest",
                    modifier = Modifier.fillMaxSize(),
                ) { d ->
                    when (d) {
                        Dest.Home -> HomeScreen(vm)
                        Dest.Library -> LibraryScreen(vm)
                        Dest.Search -> SearchScreen(vm)
                        Dest.Settings -> SettingsScreen(vm)
                    }
                }
            }
        }
    }
}
