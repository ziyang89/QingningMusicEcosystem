package com.qingning.eco.client

import kotlinx.serialization.Serializable

/**
 * 曲目（青柠音乐服务端 `/api/v1/tracks` 与飞牛 `/track/list` 的统一模型）。
 *
 * 字段与 tv-app 现有的 `com.qingning.tvmusic.data.model.Track` 保持一致（同名同义），
 * 便于 M2 把三端切换到 qn-client 时上层界面 / 播放器 / 缓存代码零改动。
 */
@Serializable
data class Track(
    val id: String,
    val title: String = "未知曲目",
    val artist: String = "未知歌手",
    val album: String = "未知专辑",
    val albumId: String = "",
    val durationMs: Long = 0L,
    /** 封面配色索引（无封面时的占位色） */
    val palette: Int = 0,
    val coverUri: String? = null,
    val streamUri: String? = null,
    val format: String = "",
    /** 曲风（取 genres[0] / genre）；为空时推荐算法只靠歌手 */
    val genre: String = "",
    /** 小写 codec 原值（flac / alac / dsd_lsbf_planar / mp3 ...）；转码策略与「高风险格式」识别靠它 */
    val codec: String = "",
    val bitrateBps: Int = 0,
    val sampleRateHz: Int = 0,
    val channels: Int = 0,
    val bitDepth: Int = 0,
    val sizeBytes: Long = 0L,
    val trackNo: Int = 0,
    val year: Int = 0,
    /** 入库时间（Unix 秒；青柠服务端提供，飞牛为 0） */
    val createdAt: Long = 0L,
    val isFavorite: Boolean = false,
)

@Serializable
data class Album(
    val id: String,
    val name: String,
    val artist: String = "",
    val artistId: String? = null,
    val year: Int = 0,
    val coverId: String? = null,
    val coverUri: String? = null,
    val trackCount: Int = 0,
    val durationMs: Long = 0L,
)

@Serializable
data class Artist(
    val id: String,
    val name: String,
    val trackCount: Int = 0,
    val albumCount: Int = 0,
    val avatarId: String? = null,
    val avatarUri: String? = null,
)

/** 服务端公布的一个端点（`kind` = "lan" | "wan"） */
@Serializable
data class Endpoint(
    val id: String = "",
    val kind: String = "wan",
    val url: String,
    val label: String = "",
)

/** `GET /api/v1/network` 的响应模型 */
@Serializable
data class ServerInfo(
    val serverId: String = "",
    val name: String = "",
    val version: String = "",
    val protocol: Int = 1,
    val tls: Boolean = false,
    val port: Int = 58300,
    val discoverPort: Int = 0,
    val endpoints: List<Endpoint> = emptyList(),
    val ping: String = "/api/v1/ping",
    val features: List<String> = emptyList(),
)

@Serializable
data class SearchTotal(val tracks: Int = 0, val albums: Int = 0, val artists: Int = 0)

@Serializable
data class SearchResult(
    val tracks: List<Track> = emptyList(),
    val albums: List<Album> = emptyList(),
    val artists: List<Artist> = emptyList(),
    val total: SearchTotal = SearchTotal(),
)

@Serializable
data class TrackPage(
    val total: Int = 0,
    val page: Int = 1,
    val size: Int = 0,
    val list: List<Track> = emptyList(),
)

/** 与服务端一致的封面配色索引（0..7） */
fun paletteOf(key: String): Int {
    val h = key.hashCode()
    return ((h % 8) + 8) % 8
}
