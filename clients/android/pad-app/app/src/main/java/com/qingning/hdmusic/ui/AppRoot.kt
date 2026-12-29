package com.qingning.hdmusic.ui

import androidx.activity.compose.BackHandler
import android.widget.Toast
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ContentTransform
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.qingning.hdmusic.data.OnlineAssets
import com.qingning.hdmusic.data.model.LinkState
import com.qingning.hdmusic.keys.HdKeyRouter
import com.qingning.hdmusic.keys.MediaKeyHandler
import com.qingning.hdmusic.playback.PlaybackBridge
import com.qingning.hdmusic.ui.components.AmbientBackground
import com.qingning.hdmusic.ui.components.CastSheet
import com.qingning.hdmusic.ui.components.HdTopNav
import com.qingning.hdmusic.ui.components.CoverSeed
import com.qingning.hdmusic.ui.components.NowPlayingRail
import com.qingning.hdmusic.ui.components.PlaylistPickerDialog
import com.qingning.hdmusic.ui.screens.ConnectScreen
import com.qingning.hdmusic.ui.screens.LyricsScreen
import com.qingning.hdmusic.ui.screens.HomeScreen
import com.qingning.hdmusic.ui.screens.LibraryScreen
import com.qingning.hdmusic.ui.screens.PlayerScreen
import com.qingning.hdmusic.ui.screens.QueueScreen
import com.qingning.hdmusic.ui.screens.SearchScreen
import com.qingning.hdmusic.ui.screens.SettingsScreen
import com.qingning.hdmusic.ui.theme.Dim
import com.qingning.hdmusic.ui.theme.FnMotion

/**
 * 平板壳层，照 QQ 音乐摆：
 * 顶栏（logo + 搜索胶囊 + tab）/ 左侧常驻正在播放 + 玻璃播放胶囊 / 右侧内容。
 *
 * 播放页与队列是覆盖层，左栏从头到尾不重建 —— 播放状态零中断。
 */
@Composable
fun AppRoot(vm: HdViewModel = viewModel()) {
    val ctx = LocalContext.current

    // 冷启动：挂上播放器并静默恢复曲库（队列就绪后由 VM 自己装队列、随机开播）
    LaunchedEffect(Unit) {
        PlaybackBridge.connect(ctx)
        vm.attachPlayer()
        vm.restoreSession(ctx)
    }

    // 媒体键：Activity 拦到后经 HdKeyRouter 转成播放动作（曲库没载入前不响应）
    DisposableEffect(Unit) {
        val handler = MediaKeyHandler(
            onToggle = { if (vm.queue.isNotEmpty()) vm.toggle() },
            onPlay = { if (vm.queue.isNotEmpty() && !vm.playing) vm.toggle() },
            onPause = { if (vm.playing) vm.toggle() },
            onNext = { if (vm.queue.isNotEmpty()) vm.next() },
            onPrevious = { if (vm.queue.isNotEmpty()) vm.previous() },
        )
        HdKeyRouter.handler = handler
        onDispose { if (HdKeyRouter.handler === handler) HdKeyRouter.handler = null }
    }

    // 定时关闭到点：VM 已停掉音箱 / 本机播放并释放播放服务 → 结束任务退出应用
    LaunchedEffect(vm.exitAppTick) {
        if (vm.exitAppTick > 0) {
            (ctx as? android.app.Activity)?.finishAndRemoveTask()
        }
    }

    // 进入流转时若系统未允许「后台运行 / 忽略电池优化」：拉起授权页（息屏后要持续轮询，唱完才能自动切下一首）
    LaunchedEffect(vm.castBgAskTick) {
        if (vm.castBgAskTick > 0) {
            Toast.makeText(ctx, "息屏流转需允许青柠音乐后台运行，请选择「始终允许」或「无限制」", Toast.LENGTH_LONG).show()
            PlaybackBridge.openBatterySettings(ctx)
        }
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
                Lifecycle.Event.ON_RESUME -> vm.refreshBatteryExempt()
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

    // 整屏氛围色跟着当前封面色走；服务端没封面时会后台补全，补到后随状态自动重算
    var seed by remember { mutableStateOf(CoverSeed.Fallback) }
    val currentCover = OnlineAssets.coverUrl(vm.current)
    LaunchedEffect(currentCover) {
        seed = CoverSeed.of(ctx, currentCover)
    }

    // 播放页/队列/沉浸歌词覆盖层开着时，返回键只收起覆盖层
    BackHandler(enabled = vm.overlay != Overlay.None) { vm.closeOverlay() }

    AmbientBackground(seed, Modifier.fillMaxSize()) {

        if (vm.link is LinkState.Online) {
            MainFrame(vm)
        } else {
            ConnectScreen(vm)
        }

        // 播放页 / 沉浸歌词页两层共用一个 AnimatedContent，才能做定向过渡：
        // 播放页 → 沉浸歌词：歌词页放大淡入、播放页微缩淡出；返回时反向。
        // （各自一个 AnimatedVisibility 时两者同时进出，看起来像直接切换）
        val playerLayer = when (vm.overlay) {
            Overlay.Player, Overlay.PlayerQueue -> "player"
            Overlay.Lyrics -> "lyrics"
            else -> "none"
        }
        AnimatedContent(
            targetState = playerLayer,
            transitionSpec = {
                when {
                    // 播放页 → 沉浸歌词：歌词页放大盖上来（旧页保持不透明垫在下面，不做透明度叠化，
                    // 否则两层同时半透明会透出底下的首页）
                    targetState == "lyrics" && initialState == "player" -> ContentTransform(
                        targetContentEnter = scaleIn(
                            tween(360, easing = FnMotion.EaseEmphasized),
                            initialScale = 0.88f,
                        ),
                        initialContentExit = scaleOut(
                            tween(360, easing = FnMotion.EaseEmphasized),
                            targetScale = 1.04f,
                        ),
                        targetContentZIndex = 1f,
                    )
                    // 沉浸歌词 → 播放页：播放页放大盖回来，歌词页保持不透明垫在下面
                    targetState == "player" && initialState == "lyrics" -> ContentTransform(
                        targetContentEnter = scaleIn(
                            tween(340, easing = FnMotion.EaseEmphasized),
                            initialScale = 0.92f,
                        ),
                        initialContentExit = scaleOut(
                            tween(340, easing = FnMotion.EaseEmphasized),
                            targetScale = 0.90f,
                        ),
                        targetContentZIndex = 1f,
                    )
                    // 首页/左栏 → 播放页：从下弹上来 + 淡入
                    targetState == "player" && initialState == "none" -> (
                        slideInVertically(spring(dampingRatio = 0.86f, stiffness = 360f)) { it } +
                            fadeIn(tween(200, easing = FnMotion.EaseStandard))
                        ).togetherWith(
                        fadeOut(tween(160))
                    )
                    // 播放页 → 首页：原路加速滑下
                    targetState == "none" && initialState == "player" -> (
                        fadeIn(tween(160))
                        ).togetherWith(
                        slideOutVertically(tween(280, easing = FnMotion.EaseEmphasizedIn)) { it } +
                            fadeOut(tween(180))
                    )
                    else -> fadeIn(tween(220)) togetherWith fadeOut(tween(200))
                }
            },
            label = "playerLayer",
            modifier = Modifier.fillMaxSize(),
        ) { layer ->
            when (layer) {
                "player" -> PlayerScreen(vm, seed)
                "lyrics" -> LyricsScreen(vm, seed)
                else -> Unit
            }
        }

        // 队列抽屉：遮罩淡入 + 抽屉从左侧滑入（过渡在 QueueScreen 内部做，水平位移比整屏下滑更贴合「左侧抽屉」）
        QueueScreen(vm, visible = vm.overlay == Overlay.Queue || vm.overlay == Overlay.PlayerQueue)

        // 小爱音箱流转弹层（左栏 / 播放页的「流转到小爱」胶囊打开）
        CastSheet(vm)

        // 「添加到歌单」弹窗（歌曲行点「＋」打开）
        PlaylistPickerDialog(vm)

    }
}

@Composable
private fun MainFrame(vm: HdViewModel) {
    // 返回键先收起歌单详情 / 退出覆盖层 / 回到推荐页，而不是直接把整个 App 杀掉
    BackHandler(enabled = vm.overlay == Overlay.None && (vm.dest != Dest.Home || vm.playlistDetail != null)) {
        if (vm.dest == Dest.Library && vm.playlistDetail != null) vm.closePlaylist() else vm.select(Dest.Home)
    }

    Column(Modifier.fillMaxSize()) {
        HdTopNav(
            dest = vm.dest,
            onSelect = vm::select,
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
