package com.qingning.carmusic.playback

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioCapabilities
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.qingning.carmusic.MainActivity

/**
 * 唯一播放出口。App 内所有「播放/暂停/上一首/下一首」最终都落到这里，
 * 这样后台、息屏、方向盘标准媒体键（PLAY_PAUSE / NEXT / PREVIOUS / STOP）走同一条链路。
 */
@UnstableApi
class PlaybackService : MediaSessionService() {

    private var session: MediaSession? = null

    override fun onCreate() {
        super.onCreate()

        // 音频流需要 Cookie: music-token，交给带鉴权拦截的 OkHttp 数据源
        val mediaSourceFactory = DefaultMediaSourceFactory(this)
            .setDataSourceFactory(
                // DefaultDataSource：http/https 走带鉴权拦截的 OkHttp；file://（自动缓存的本地文件）/ android.resource:// 走本地数据源
                // （之前直接用 OkHttpDataSource 不认 file://，缓存命中的曲目会播放失败再降级转码）
                DefaultDataSource.Factory(this, OkHttpDataSource.Factory(com.qingning.carmusic.data.Net.insecureClient)),
            )

        // 音效：把纯软件 DSP 处理器（FxAudioProcessor）装进 AudioSink 的 PCM 管线，
        // 直连原声和服务端转码 HLS 都走同一个 sink，因此两种源音效一致生效。
        val renderersFactory = object : DefaultRenderersFactory(this) {
            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean,
            ): AudioSink {
                return DefaultAudioSink.Builder(context)
                    .setAudioCapabilities(AudioCapabilities.getCapabilities(context))
                    .setAudioProcessors(arrayOf(SoundEffects.processor))
                    .setEnableFloatOutput(enableFloatOutput)
                    .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                    .build()
            }
        }

        val player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(mediaSourceFactory)
            .setRenderersFactory(renderersFactory)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                /* handleAudioFocus = */ true,
            )
            .setHandleAudioBecomingNoisy(true) // 拔钥匙/断开蓝牙自动暂停
            .build()

        // 点通知 / 车机媒体卡片 / 仪表上的曲目信息时回到播放界面
        val openApp = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        session = MediaSession.Builder(this, player)
            .setSessionActivity(openApp)
            .build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    /**
     * 用户从最近任务划掉。
     * 规范要求「后台 30 分钟以上不应被杀进程」：队列还在（哪怕暂停着）就保留服务驻留，
     * 下次打开直接接回同一条队列；只有队列空（没播过/播完了）才自尽。
     */
    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = session?.player
        if (player == null || player.mediaItemCount == 0) stopSelf()
    }

    override fun onDestroy() {
        session?.run {
            player.release()
            release()
        }
        session = null
        super.onDestroy()
    }
}
