package com.qingning.phonemusic.playback

import android.app.PendingIntent
import android.content.Intent
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.qingning.phonemusic.MainActivity

/**
 * 唯一播放出口。App 内所有「播放/暂停/上一首/下一首」最终都落到这里，
 * 这样后台、息屏、标准媒体键（PLAY_PAUSE / NEXT / PREVIOUS / STOP）走同一条链路。
 */
@UnstableApi
class PlaybackService : MediaSessionService() {

    private var session: MediaSession? = null

    override fun onCreate() {
        super.onCreate()

        // 音频流需要 Bearer 鉴权 + 选路端点改写，交给带拦截器的 OkHttp 数据源
        val mediaSourceFactory = DefaultMediaSourceFactory(this)
            .setDataSourceFactory(
                // DefaultDataSource：http/https 走带鉴权拦截的 OkHttp；file://（自动缓存的本地文件）/ android.resource:// 走本地数据源
                // （之前直接用 OkHttpDataSource 不认 file://，缓存命中的曲目会播放失败再降级转码）
                DefaultDataSource.Factory(this, OkHttpDataSource.Factory(com.qingning.phonemusic.data.Net.insecureClient)),
            )

        val player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(mediaSourceFactory)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                /* handleAudioFocus = */ true,
            )
            .setHandleAudioBecomingNoisy(true) // 拔钥匙/断开蓝牙自动暂停
            .build()

        // 曲目自然播完（AUTO 自动续播 / REPEAT 单曲循环重播）只在真实 ExoPlayer 上可靠：
        // MediaController 在单曲循环时收不到 onMediaItemTransition。定时关闭「播完当前歌曲」靠它触发。
        var lastId = player.currentMediaItem?.mediaId
        player.addListener(object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                val prevId = lastId
                lastId = mediaItem?.mediaId
                val natural = reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO ||
                    reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT
                if (natural && !prevId.isNullOrBlank()) PlaybackBridge.dispatchTrackEnded(prevId)
            }
        })

        // 点通知 / 系统媒体卡片上的曲目信息时回到播放界面
        val openApp = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        // 流转（小爱音箱）期间本机 ExoPlayer 被暂停静音：用 CastAwarePlayer 把会话状态改报为音箱的真实状态，
        // 状态栏 / 锁屏才有播放中与实时进度，播放中时服务保持前台，后台轮询不被冻结（播完才能自动续播）
        val castAwarePlayer = CastAwarePlayer(player)
        PlaybackBridge.setCastNotifier { castAwarePlayer.notifyCastStateChanged() }
        PlaybackBridge.setLocalPause { castAwarePlayer.pauseDelegate() }
        PlaybackBridge.setMetadataNotifier { castAwarePlayer.notifyMetadataChanged() }
        session = MediaSession.Builder(this, castAwarePlayer)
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
        PlaybackBridge.setCastNotifier(null)
        PlaybackBridge.setLocalPause(null)
        PlaybackBridge.setMetadataNotifier(null)
        PlaybackBridge.setCastAwake(false)
        session?.run {
            player.release()
            release()
        }
        session = null
        super.onDestroy()
    }
}
