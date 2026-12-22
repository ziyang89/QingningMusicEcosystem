package com.qingning.phonemusic.playback

/**
 * 播放模式，三态循环：
 * 列表循环（默认，队列首尾相接）→ 单曲循环（当前首重播）→ 随机播放（打乱顺序走完再绕回）。
 *
 * 随机播放用 ExoPlayer 自带的 shuffle 模式（见 [PlaybackBridge.applyPlayMode]），
 * 不重排队列：切模式不打断当前播放，自动续播与手动切歌都按同一份乱序走。
 */
enum class PlayMode(val label: String) {
    ListLoop("列表循环"),
    RepeatOne("单曲循环"),
    Shuffle("随机播放");

    fun nextMode(): PlayMode = when (this) {
        ListLoop -> RepeatOne
        RepeatOne -> Shuffle
        Shuffle -> ListLoop
    }

    companion object {
        fun fromName(raw: String?): PlayMode =
            entries.firstOrNull { it.name == raw } ?: ListLoop
    }
}
