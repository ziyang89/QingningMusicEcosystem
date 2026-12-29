package com.qingning.phonemusic.playback

import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import android.net.Uri
import com.qingning.phonemusic.data.OnlineAssets
import java.util.concurrent.CopyOnWriteArrayList

/**
 * 流转（小爱音箱）期间给系统媒体会话（通知栏 / 锁屏 / 系统媒体卡片 / 蓝牙媒体键）看的「影子播放器」。
 *
 * 流转时本机 ExoPlayer 会被暂停静音：系统媒体会话直接读它就会显示「已暂停、没有进度」；
 * 而且 MediaSessionService 只在播放中才保持前台服务，流转时进程退到后台会被系统冻结，
 * 流转状态轮询停摆 —— 一首放完不会自动切下一首。
 *
 * 这里在流转期间把会话看到的状态改报为音箱的真实状态（[PlaybackBridge.castShadow]）：
 *  - 系统媒体卡片显示播放中 + 实时进度 + 当前流转曲目；
 *  - 播放中时 MediaSessionService 保持前台服务，后台轮询不被冻结（自然播完能自动续播）；
 *  - 卡片 / 媒体键的 播放暂停 / 上一首 / 下一首 / 停止 转给流转控制（[PlaybackBridge.onCastControl]），
 *    不会误操作本机已静音的 ExoPlayer。
 * 未流转时所有方法原样转发给本机 ExoPlayer。
 */
@UnstableApi
class CastAwarePlayer(delegate: Player) : ForwardingPlayer(delegate) {

    /** 挂在会话上的监听（MediaSession 的 PlayerListener 包装）；流转影子状态变化时由 [notifyCastStateChanged] 手工派发 */
    private val listeners = CopyOnWriteArrayList<Player.Listener>()
    private var lastItemId: String? = null

    /**
     * 本机 ExoPlayer 每次上报事件（例如进入流转时暂停 ExoPlayer）后，若正处于流转，
     * 把会话里的状态重新校正回流转影子状态。注册在委托监听链的最后才能覆盖同一轮事件里的真实值。
     */
    private val corrector = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            if (shadow() == null) return
            if (events.containsAny(
                    Player.EVENT_PLAYBACK_STATE_CHANGED,
                    Player.EVENT_PLAY_WHEN_READY_CHANGED,
                    Player.EVENT_PLAYBACK_SUPPRESSION_REASON_CHANGED,
                    Player.EVENT_IS_PLAYING_CHANGED,
                    Player.EVENT_IS_LOADING_CHANGED,
                    Player.EVENT_MEDIA_ITEM_TRANSITION,
                    Player.EVENT_MEDIA_METADATA_CHANGED,
                    Player.EVENT_TIMELINE_CHANGED,
                    Player.EVENT_PLAYER_ERROR,
                )
            ) {
                notifyCastStateChanged()
            }
        }
    }

    private fun shadow(): CastShadow? = PlaybackBridge.castShadow?.invoke()

    /**
     * 直接暂停本机 ExoPlayer（绕过流转影子拦截）。
     * 进入流转时 VM 要先停掉本机声音，此时 [shadow] 已经生效，走 [pause] 会被当成流转的「暂停音箱」指令。
     */
    fun pauseDelegate() {
        getWrappedPlayer().pause()
    }

    override fun addListener(listener: Player.Listener) {
        if (!listeners.contains(listener)) listeners.add(listener)
        super.addListener(listener)
        // 校正监听保持最后：真实播放器事件先走会话监听，再由它把状态拉回流转影子状态
        getWrappedPlayer().removeListener(corrector)
        getWrappedPlayer().addListener(corrector)
    }

    override fun removeListener(listener: Player.Listener) {
        listeners.remove(listener)
        super.removeListener(listener)
    }

    // ---- 状态读数：流转期间改报影子状态，未流转走本机 ExoPlayer ----

    override fun getPlaybackState(): Int = if (shadow() != null) Player.STATE_READY else super.getPlaybackState()

    override fun getPlayWhenReady(): Boolean = shadow()?.playing ?: super.getPlayWhenReady()

    override fun isPlaying(): Boolean = shadow()?.playing ?: super.isPlaying()

    override fun isLoading(): Boolean = if (shadow() != null) false else super.isLoading()

    override fun getPlaybackSuppressionReason(): Int =
        if (shadow() != null) Player.PLAYBACK_SUPPRESSION_REASON_NONE else super.getPlaybackSuppressionReason()

    override fun getPlayerError(): PlaybackException? = if (shadow() != null) null else super.getPlayerError()

    override fun getCurrentPosition(): Long = shadow()?.let { it.positionMs.coerceAtLeast(0L) } ?: super.getCurrentPosition()

    override fun getContentPosition(): Long = getCurrentPosition()

    override fun getDuration(): Long {
        val s = shadow() ?: return super.getDuration()
        return if (s.durationMs > 0L) s.durationMs else C.TIME_UNSET
    }

    override fun getContentDuration(): Long = getDuration()

    override fun getBufferedPosition(): Long {
        val s = shadow() ?: return super.getBufferedPosition()
        return if (s.durationMs > 0L) s.durationMs else s.positionMs.coerceAtLeast(0L)
    }

    override fun getBufferedPercentage(): Int = if (shadow() != null) 100 else super.getBufferedPercentage()

    override fun getTotalBufferedDuration(): Long {
        val s = shadow() ?: return super.getTotalBufferedDuration()
        return (getBufferedPosition() - s.positionMs.coerceAtLeast(0L)).coerceAtLeast(0L)
    }

    override fun getContentBufferedPosition(): Long = getBufferedPosition()

    override fun isPlayingAd(): Boolean = if (shadow() != null) false else super.isPlayingAd()

    override fun getCurrentMediaItem(): MediaItem? = withLocalArtwork(shadow()?.item ?: super.getCurrentMediaItem())

    override fun getMediaMetadata(): MediaMetadata =
        getCurrentMediaItem()?.mediaMetadata ?: MediaMetadata.EMPTY

    private var artBase: MediaItem? = null
    private var artUri: String? = null
    private var artItem: MediaItem? = null

    /**
     * 给当前曲目补上已落盘的本地封面（file://）：系统媒体卡片只认本地文件 / 内嵌图，
     * 队列里 MediaItem 的 artworkUri 是建队列那一刻的快照，封面异步落盘后要靠这里按 id 实时取。
     */
    private fun withLocalArtwork(item: MediaItem?): MediaItem? {
        if (item == null) return null
        val uri = OnlineAssets.localArtworkUri(item.mediaId) ?: return item
        if (item.mediaMetadata.artworkUri?.toString() == uri) return item
        if (artBase === item && artUri == uri) return artItem
        val built = item.buildUpon()
            .setMediaMetadata(item.mediaMetadata.buildUpon().setArtworkUri(Uri.parse(uri)).build())
            .build()
        artBase = item
        artUri = uri
        artItem = built
        return built
    }

    /** 当前曲目封面补全落盘后调用（主线程）：重读带本地封面的 metadata 并推给会话监听 */
    fun notifyMetadataChanged() {
        val meta = getMediaMetadata()
        for (l in listeners) l.onMediaMetadataChanged(meta)
    }

    override fun getCurrentMediaItemIndex(): Int {
        val s = shadow() ?: return super.getCurrentMediaItemIndex()
        val count = getCurrentTimeline().windowCount
        return if (count > 0) s.index.coerceIn(0, count - 1) else 0
    }

    override fun getCurrentPeriodIndex(): Int {
        if (shadow() == null) return super.getCurrentPeriodIndex()
        // 队列里每个媒体项对应一个 period：与流转下标保持一致，周期性的进度同步才不会被会话跳过
        return getCurrentMediaItemIndex()
    }

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun getCurrentWindowIndex(): Int = getCurrentMediaItemIndex()

    // ---- 控制指令：流转期间转给流转控制，不碰本机静音中的 ExoPlayer ----

    override fun play() {
        if (shadow() != null) {
            PlaybackBridge.dispatchCastControl(CastControl.Play)
            return
        }
        super.play()
    }

    override fun pause() {
        if (shadow() != null) {
            PlaybackBridge.dispatchCastControl(CastControl.Pause)
            return
        }
        super.pause()
    }

    override fun setPlayWhenReady(playWhenReady: Boolean) {
        if (shadow() != null) {
            PlaybackBridge.dispatchCastControl(if (playWhenReady) CastControl.Play else CastControl.Pause)
            return
        }
        super.setPlayWhenReady(playWhenReady)
    }

    override fun stop() {
        if (shadow() != null) {
            PlaybackBridge.dispatchCastControl(CastControl.Stop)
            return
        }
        super.stop()
    }

    override fun seekToNext() {
        if (shadow() != null) {
            PlaybackBridge.dispatchCastControl(CastControl.Next)
            return
        }
        super.seekToNext()
    }

    override fun seekToNextMediaItem() {
        if (shadow() != null) {
            PlaybackBridge.dispatchCastControl(CastControl.Next)
            return
        }
        super.seekToNextMediaItem()
    }

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun seekToNextWindow() {
        if (shadow() != null) {
            PlaybackBridge.dispatchCastControl(CastControl.Next)
            return
        }
        super.seekToNextWindow()
    }

    override fun seekToPrevious() {
        if (shadow() != null) {
            PlaybackBridge.dispatchCastControl(CastControl.Previous)
            return
        }
        super.seekToPrevious()
    }

    override fun seekToPreviousMediaItem() {
        if (shadow() != null) {
            PlaybackBridge.dispatchCastControl(CastControl.Previous)
            return
        }
        super.seekToPreviousMediaItem()
    }

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun seekToPreviousWindow() {
        if (shadow() != null) {
            PlaybackBridge.dispatchCastControl(CastControl.Previous)
            return
        }
        super.seekToPreviousWindow()
    }

    override fun seekTo(positionMs: Long) {
        if (shadow() != null) {
            PlaybackBridge.dispatchCastControl(CastControl.SeekBlocked)
            return
        }
        super.seekTo(positionMs)
    }

    override fun seekTo(mediaItemIndex: Int, positionMs: Long) {
        if (shadow() != null) {
            PlaybackBridge.dispatchCastControl(CastControl.SeekBlocked)
            return
        }
        super.seekTo(mediaItemIndex, positionMs)
    }

    override fun seekToDefaultPosition() {
        if (shadow() != null) return
        super.seekToDefaultPosition()
    }

    override fun seekToDefaultPosition(mediaItemIndex: Int) {
        if (shadow() != null) return
        super.seekToDefaultPosition(mediaItemIndex)
    }

    override fun seekBack() {
        if (shadow() != null) {
            PlaybackBridge.dispatchCastControl(CastControl.SeekBlocked)
            return
        }
        super.seekBack()
    }

    override fun seekForward() {
        if (shadow() != null) {
            PlaybackBridge.dispatchCastControl(CastControl.SeekBlocked)
            return
        }
        super.seekForward()
    }

    /**
     * 把当前生效状态（流转中 = 影子状态，未流转 = 本机 ExoPlayer 状态）重新推给会话监听，主线程调用。
     * 流转进出、切歌、播放暂停、进度校准后由 VM 经 [PlaybackBridge.notifyCastChanged] 触发。
     */
    fun notifyCastStateChanged() {
        val s = shadow()
        // 本地负责切歌时保持 CPU 唤醒；服务端托管连播时由服务端切歌，释放唤醒锁降低待机耗电
        PlaybackBridge.setCastAwake(s != null && !s.serverManaged)
        val item = getCurrentMediaItem()
        val meta = getMediaMetadata()
        val state = if (s != null) Player.STATE_READY else super.getPlaybackState()
        val pwr = s?.playing ?: super.getPlayWhenReady()
        val playing = s?.playing ?: super.isPlaying()
        val suppression =
            if (s != null) Player.PLAYBACK_SUPPRESSION_REASON_NONE else super.getPlaybackSuppressionReason()
        val itemId = item?.mediaId
        val itemChanged = itemId != lastItemId
        lastItemId = itemId
        for (l in listeners) {
            if (itemChanged) {
                l.onMediaItemTransition(item, Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED)
                l.onMediaMetadataChanged(meta)
            }
            l.onPlaybackStateChanged(state)
            l.onPlaybackSuppressionReasonChanged(suppression)
            l.onPlayWhenReadyChanged(pwr, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
            l.onIsPlayingChanged(playing)
        }
    }
}
