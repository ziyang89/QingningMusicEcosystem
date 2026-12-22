package com.qingning.phonemusic.playback

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** 播放音效预设（播放页「音效」胶囊面板） */
enum class FxPreset(val label: String) {
    Off("关闭"),
    Pop("流行"),
    Rock("摇滚"),
    Vocal("人声"),
    Bass("低音增强"),
}

/**
 * 播放音效入口：纯软件 DSP（见 [FxAudioProcessor]），不再依赖系统 Equalizer/BassBoost。
 *
 *  - [processor] 是挂在 ExoPlayer AudioSink 上的 PCM 处理器单例，由 PlaybackService 装入；
 *  - [select] 只改状态，音频线程在下个缓冲区自动生效（10ms 交叉淡化）；
 *  - 预设持久化到 SharedPreferences，重启 App 后恢复。
 */
object SoundEffects {

    private const val PREFS = "fncar_fx"
    private const val KEY_PRESET = "preset"

    /** UI 读的 Compose 状态 */
    var preset by mutableStateOf(FxPreset.Off)
        private set

    /** 音频线程读的镜像（@Volatile，避免在音频线程碰 Compose 快照） */
    @Volatile
    var audioPreset: FxPreset = FxPreset.Off
        private set

    /** 唯一的 DSP 处理器实例，PlaybackService 装到 AudioSink 上 */
    val processor = FxAudioProcessor()

    private var appContext: Context? = null

    fun init(context: Context) {
        appContext = context.applicationContext
        val saved = prefs()?.getString(KEY_PRESET, null)
        val p = FxPreset.entries.firstOrNull { it.name == saved } ?: FxPreset.Off
        preset = p
        audioPreset = p
    }

    fun select(p: FxPreset) {
        if (preset == p) return
        preset = p
        audioPreset = p
        prefs()?.edit()?.putString(KEY_PRESET, p.name)?.apply()
    }

    private fun prefs() = appContext?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
