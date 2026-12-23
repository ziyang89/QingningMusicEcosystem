package com.qingning.tvmusic.data.model

/** 曲目：对应 /music/api/track/list 的单条 */
data class Track(
    val id: String,
    val title: String,
    val artist: String,
    val album: String,
    val albumId: String,
    val durationMs: Long,
    val palette: Int,           // 封面配色索引，接入真实封面后用作占位
    val coverUri: String? = null,
    val streamUri: String? = null,
    val format: String = "FLAC",
    /** 曲风（取 genres[0]，如 Pop / 国语流行）；为空时推荐算法只靠歌手 */
    val genre: String = "",
    /** audioSpec.codec 小写原值（flac / alac / dsd_lsbf_planar / mp3 ...）；高风险格式靠它识别 */
    val codec: String = "",
    /** 以下来自 audioSpec，供播放页「歌曲信息」面板展示 */
    val bitrateBps: Int = 0,
    val sampleRateHz: Int = 0,
    val channels: Int = 0,
    val bitDepth: Int = 0,
    val sizeBytes: Long = 0L,
)

/** 连接状态：车机端最需要一眼看清的三态 */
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
