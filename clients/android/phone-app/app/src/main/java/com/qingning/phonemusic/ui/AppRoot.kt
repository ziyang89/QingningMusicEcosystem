package com.qingning.phonemusic.ui

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.qingning.phonemusic.data.OnlineAssets
import com.qingning.phonemusic.data.model.LinkState
import com.qingning.phonemusic.playback.PlaybackBridge
import com.qingning.phonemusic.ui.components.AmbientBackground
import com.qingning.phonemusic.ui.components.CastSheet
import com.qingning.phonemusic.ui.components.CoverSeed
import com.qingning.phonemusic.ui.components.PhoneBottomNav
import com.qingning.phonemusic.ui.components.PhoneMiniBar
import com.qingning.phonemusic.ui.components.PlaylistPickerSheet
import com.qingning.phonemusic.ui.components.QrApproveDialog
import com.qingning.phonemusic.ui.components.QrLoginTicket
import com.qingning.phonemusic.ui.components.QrScanOverlay
import com.qingning.phonemusic.ui.components.QueueSheet
import com.qingning.phonemusic.ui.screens.ConnectScreen
import com.qingning.phonemusic.ui.screens.HomeScreen
import com.qingning.phonemusic.ui.screens.LibraryScreen
import com.qingning.phonemusic.ui.screens.LyricsScreen
import com.qingning.phonemusic.ui.screens.MineScreen
import com.qingning.phonemusic.ui.screens.PlayerScreen
import com.qingning.phonemusic.ui.screens.SearchScreen
import com.qingning.phonemusic.ui.theme.FnMotion

/**
 * 手机端壳层：底部导航（首页 / 音乐库 / 我的）+ 迷你播放条 + 全屏播放页 / 歌词 / 队列 / 流转弹层 / 添加到歌单弹层。
 * 主界面常驻不重建（播放零中断）；播放页/歌词页各自用 AnimatedVisibility 做纵向层叠滑动过渡。
 */
@Composable
fun AppRoot(vm: PhoneViewModel = viewModel()) {
    val ctx = LocalContext.current

    // 冷启动：挂上播放器并静默恢复曲库（队列就绪后由 VM 自己装队列、随机开播）
    LaunchedEffect(Unit) {
        PlaybackBridge.connect(ctx)
        vm.attachPlayer()
        vm.restoreSession(ctx)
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
    // 同时告诉 VM 前后台状态：后台时进度轮询降频，省电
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

    // 返回键先收起覆盖层（播放页/歌词/队列），再回到首页 tab
    BackHandler(enabled = vm.overlay != Overlay.None) { vm.closeOverlay() }

    // 扫一扫（授权大屏登录）：「我的 → 扫一扫」→ 相机扫登录码 → 确认弹层（确认 / 拒绝）
    var qrScanning by remember { mutableStateOf(false) }
    var qrTicket by remember { mutableStateOf<QrLoginTicket?>(null) }
    var qrBusy by remember { mutableStateOf(false) }
    var qrError by remember { mutableStateOf("") }

    AmbientBackground(seed, Modifier.fillMaxSize()) {

        if (vm.link is LinkState.Online) {
            MainFrame(vm, onScan = {
                qrError = ""
                qrScanning = true
            })
        } else {
            ConnectScreen(vm)
        }

        // 播放页 / 歌词页：两层都常驻于主界面之上，用滑动做定向过渡，全程不透明、不淡入淡出，
        // 所以切换过程中不会透出主界面。歌词页叠在播放页上面：从底部滑上来盖住播放页，
        // 返回时滑下去露出底下的播放页（播放页不销毁，状态不丢）。
        val playerVisible = vm.overlay == Overlay.Player ||
            vm.overlay == Overlay.PlayerQueue ||
            vm.overlay == Overlay.Lyrics
        val lyricsVisible = vm.overlay == Overlay.Lyrics

        AnimatedVisibility(
            visible = playerVisible,
            enter = slideInVertically(tween(320, easing = FnMotion.EaseEmphasized)) { it },
            exit = slideOutVertically(tween(280, easing = FnMotion.EaseEmphasizedIn)) { it },
            modifier = Modifier.fillMaxSize(),
            label = "phonePlayerLayer",
        ) {
            PlayerScreen(vm, seed)
        }

        AnimatedVisibility(
            visible = lyricsVisible,
            enter = slideInVertically(tween(320, easing = FnMotion.EaseEmphasized)) { it },
            exit = slideOutVertically(tween(300, easing = FnMotion.EaseEmphasizedIn)) { it },
            modifier = Modifier.fillMaxSize(),
            label = "phoneLyricsLayer",
        ) {
            LyricsScreen(vm, seed)
        }

        // 播放队列底部弹层（主页上 / 播放页上都能开）
        QueueSheet(vm, visible = vm.overlay == Overlay.Queue || vm.overlay == Overlay.PlayerQueue)

        // 小爱音箱流转底部弹层（播放页胶囊 / 迷你条点开）
        CastSheet(vm)

        // 「添加到歌单」底部弹层（歌曲行右侧「＋」点开）
        PlaylistPickerSheet(vm)

        // 扫一扫：识别到登录码 → 先向服务端标记「已扫码」，拿到发起端信息后弹确认框
        if (qrScanning) {
            QrScanOverlay(
                onCode = { code ->
                    qrScanning = false
                    vm.qrLoginScan(code) { info, err ->
                        if (info != null) {
                            qrError = ""
                            qrTicket = QrLoginTicket(code, info)
                        } else {
                            vm.toast(err ?: "登录码校验失败")
                        }
                    }
                },
                onDismiss = { qrScanning = false },
            )
        }
        qrTicket?.let { t ->
            QrApproveDialog(
                ticket = t,
                account = (vm.link as? LinkState.Online)?.user.orEmpty(),
                busy = qrBusy,
                error = qrError,
                onApprove = {
                    if (!qrBusy) {
                        qrBusy = true
                        qrError = ""
                        vm.qrLoginApprove(t.code, t.scan.device) { ok, msg ->
                            qrBusy = false
                            if (ok) {
                                qrTicket = null
                                vm.toast(msg)
                            } else {
                                qrError = msg
                            }
                        }
                    }
                },
                onDeny = {
                    if (!qrBusy) {
                        val code = t.code
                        qrTicket = null
                        vm.qrLoginDeny(code) { msg -> vm.toast(msg) }
                    }
                },
                onDismiss = {
                    if (!qrBusy) {
                        val code = t.code
                        qrTicket = null
                        vm.qrLoginDeny(code) { msg -> vm.toast(msg) }
                    }
                },
            )
        }
    }
}

@Composable
private fun MainFrame(vm: PhoneViewModel, onScan: () -> Unit) {
    // 返回键：先关「添加到歌单」弹层 → 再关歌单详情 → 不在首页时回首页 tab
    val canBack = vm.overlay == Overlay.None &&
        (vm.dest != Dest.Home || vm.playlistDetail != null || vm.playlistPickerTrack != null)
    BackHandler(enabled = canBack) {
        when {
            vm.playlistPickerTrack != null -> vm.closePlaylistPicker()
            vm.dest == Dest.Library && vm.playlistDetail != null -> vm.closePlaylist()
            else -> vm.select(Dest.Home)
        }
    }

    Column(Modifier.fillMaxSize()) {
        AnimatedContent(
            targetState = vm.dest,
            transitionSpec = {
                fadeIn(tween(200, delayMillis = 30, easing = FnMotion.EaseStandard)) togetherWith
                    fadeOut(tween(120, easing = FnMotion.EaseEmphasizedIn))
            },
            label = "phoneDest",
            modifier = Modifier.weight(1f).fillMaxWidth(),
        ) { d ->
            when (d) {
                Dest.Home -> HomeScreen(vm)
                Dest.Library -> LibraryScreen(vm)
                Dest.Search -> SearchScreen(vm)
                Dest.Settings -> MineScreen(vm, onScan = onScan)
            }
        }

        PhoneMiniBar(vm)
        PhoneBottomNav(vm)
    }
}
