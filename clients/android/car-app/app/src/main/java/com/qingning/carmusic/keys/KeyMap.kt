package com.qingning.carmusic.keys

import android.view.KeyEvent

/**
 * 方向盘按键接入（真实实现）：
 *
 *  1. 标准媒体键（MEDIA_PLAY_PAUSE / MEDIA_NEXT / MEDIA_PREVIOUS / MEDIA_PLAY / MEDIA_PAUSE /
 *     MEDIA_STOP / 快进快退 / 线控 HEADSETHOOK）由 [MainActivity.dispatchKeyEvent] 先交给
 *     [CarKeyRouter]，命中直接消费，避免和 MediaSession 重复触发；
 *     App 退到后台 / 息屏时 Activity 收不到键，仍由 MediaSession 自己处理。
 *  2. 国产车机的私有 keycode（厂家自定义码）扩张点在 [CarKeyHandler]：拿到键位表后
 *     再包一层 handler，在 onKeyDown 里按「短按 / 长按（repeatCount / isLongPress）」判语义，
 *     Router 与 Activity 都不用改。
 *  3. 音量键（VOLUME_UP / VOLUME_DOWN / VOLUME_MUTE）**绝不拦截** —— 返回 false 交回系统，
 *     否则方向盘音量会失效；驾驶态 OSD 由 DrivingScreen 轮询 AudioManager 画。
 */
interface CarKeyHandler {
    /** @return true 表示已消费，不再向下传递 */
    fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean
    fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean
}

object CarKeyRouter {
    @Volatile
    var handler: CarKeyHandler? = null

    fun dispatchDown(keyCode: Int, event: KeyEvent): Boolean = handler?.onKeyDown(keyCode, event) ?: false
    fun dispatchUp(keyCode: Int, event: KeyEvent): Boolean = handler?.onKeyUp(keyCode, event) ?: false
}

/** 标准媒体键 → 播放控制的桥：把方向盘 / 蓝牙 / 线控的媒体键翻成 UI 层动作 */
class MediaKeyHandler(
    private val onToggle: () -> Unit,
    private val onPlay: () -> Unit,
    private val onPause: () -> Unit,
    private val onNext: () -> Unit,
    private val onPrevious: () -> Unit,
) : CarKeyHandler {

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode !in HANDLED) return false
        if (event.action != KeyEvent.ACTION_DOWN) return true
        // 长按自动重复：只消费，不重复触发切歌/暂停
        if (event.repeatCount > 0) return true
        when (keyCode) {
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
            KeyEvent.KEYCODE_HEADSETHOOK -> onToggle()
            KeyEvent.KEYCODE_MEDIA_PLAY -> onPlay()
            KeyEvent.KEYCODE_MEDIA_PAUSE,
            KeyEvent.KEYCODE_MEDIA_STOP -> onPause()
            KeyEvent.KEYCODE_MEDIA_NEXT,
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> onNext()
            KeyEvent.KEYCODE_MEDIA_PREVIOUS,
            KeyEvent.KEYCODE_MEDIA_REWIND -> onPrevious()
        }
        return true
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean = keyCode in HANDLED

    private companion object {
        val HANDLED = setOf(
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
            KeyEvent.KEYCODE_HEADSETHOOK,
            KeyEvent.KEYCODE_MEDIA_PLAY,
            KeyEvent.KEYCODE_MEDIA_PAUSE,
            KeyEvent.KEYCODE_MEDIA_STOP,
            KeyEvent.KEYCODE_MEDIA_NEXT,
            KeyEvent.KEYCODE_MEDIA_PREVIOUS,
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD,
            KeyEvent.KEYCODE_MEDIA_REWIND,
        )
    }
}
