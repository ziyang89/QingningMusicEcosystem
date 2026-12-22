package com.qingning.phonemusic.data.model

/**
 * 曲目模型统一用共享模块 qn-client 的 `Track`（字段与原 pad-app 的 Track 同名同义），
 * 界面 / 播放器 / 缓存代码零改动。
 */
typealias Track = com.qingning.eco.client.Track

/** 连接状态：平板端最需要一眼看清的三态 */
sealed interface LinkState {
    data object Disconnected : LinkState
    data object Connecting : LinkState
    data class Online(val host: String, val user: String) : LinkState
    data class Failed(val reason: String) : LinkState
}

/**
 * 按歌手分组，曲目多的在前、同数量按名字排。
 * 音乐库左栏与搜索页「按歌手浏览」共用同一份口径，否则两边顺序会对不上。
 */
fun List<Track>.groupByArtist(): List<Pair<String, List<Track>>> =
    groupBy { it.artist.ifBlank { "未知歌手" } }
        .toList()
        .sortedWith(
            compareByDescending<Pair<String, List<Track>>> { it.second.size }
                .thenBy { it.first },
        )
