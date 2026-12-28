package com.qingning.tvmusic.data

import com.qingning.eco.client.QnBackend
import com.qingning.eco.client.TrackEnrich
import com.qingning.eco.client.QnHttp
import com.qingning.tvmusic.data.model.Track

/**
 * Android 5/6 兼容版的数据适配层。
 * UI 和播放器继续使用旧版模型；所有服务端请求统一走 qn-client 的生态版 API。
 */
class FnMusicApi {

    internal val backend = QnBackend()
    var host: String = ""
        private set

    val isReady: Boolean get() = backend.isReady

    fun restoreSession(serverId: String, name: String, endpoints: List<com.qingning.eco.client.Endpoint>, currentUrl: String, token: String?) {
        backend.restoreSession(serverId, name, endpoints, currentUrl, token)
        host = backend.host
        Auth.configure(host, token)
    }

    fun clearSession() {
        backend.router.clearSession()
        Auth.configure("", null)
        host = ""
    }

    fun configure(host: String, token: String?) {
        this.host = normalizeHost(host)
        backend.configure(this.host, token)
        Auth.configure(this.host, token)
    }

    fun clearToken() {
        backend.clearToken()
        clearSession()
    }

    suspend fun login(user: String, password: String, deviceId: String): String {
        val token = backend.login(user, password, deviceId)
        host = backend.host
        Auth.configure(host, token)
        return token
    }

    /** 扫码登录：用服务端签发的一次性会话 token 接管会话（密码不经过电视） */
    suspend fun loginWithToken(base: String, token: String): String {
        backend.connectWithLoginToken(base, token)
        host = backend.host
        Auth.configure(host, token)
        return token
    }

    suspend fun tracks(page: Int = 1, size: Int = 500): List<Track> =
        backend.tracks(page, size).map { track ->
            Track(
                id = track.id,
                title = track.title,
                artist = track.artist,
                album = track.album,
                albumId = track.albumId,
                durationMs = track.durationMs,
                palette = ((track.id.hashCode() % 8) + 8) % 8,
                coverUri = track.coverUri,
                streamUri = track.streamUri ?: backend.streamUrl(track.id),
                format = track.format.ifBlank { track.codec.uppercase() },
                genre = track.genre,
                codec = track.codec,
                bitrateBps = track.bitrateBps,
                sampleRateHz = track.sampleRateHz,
                channels = track.channels,
                bitDepth = track.bitDepth,
                sizeBytes = track.sizeBytes,
            )
        }

    suspend fun lyric(trackGuid: String): String? = backend.lyric(trackGuid)

    suspend fun enrichTrack(trackId: String): TrackEnrich = backend.enrichTrack(trackId)

    suspend fun favoriteIds(): Set<String> = backend.favoriteIds()

    suspend fun setFavorite(trackGuid: String, on: Boolean): Boolean =
        backend.setFavorite(trackGuid, on)

    suspend fun playHistory(size: Int = 200): List<Track> = backend.playHistory(size).map { track ->
        Track(
            id = track.id,
            title = track.title,
            artist = track.artist,
            album = track.album,
            albumId = track.albumId,
            durationMs = track.durationMs,
            palette = ((track.id.hashCode() % 8) + 8) % 8,
            coverUri = track.coverUri,
            streamUri = track.streamUri ?: backend.streamUrl(track.id),
            format = track.format.ifBlank { track.codec.uppercase() },
            genre = track.genre,
            codec = track.codec,
            bitrateBps = track.bitrateBps,
            sampleRateHz = track.sampleRateHz,
            channels = track.channels,
            bitDepth = track.bitDepth,
            sizeBytes = track.sizeBytes,
        )
    }.take(size)

    suspend fun transcode(guid: String, codec: String, bitrate: Int, channel: Int = 2): Boolean =
        backend.prepareTranscode(guid, codec, bitrate) != null

    suspend fun transcodeHeartbeat(guid: String): Boolean = true

    suspend fun transcodeQuit(guid: String): Boolean = backend.transcodeQuit(guid)

    fun streamUrl(guid: String): String = QnHttp.mediaUrl("/api/v1/stream/$guid")

    fun coverUrl(coverId: String, size: Int = 480): String? = backend.coverUrl(coverId, size)

    companion object {
        fun normalizeHost(input: String): String = QnBackend.candidateBase(input)
    }
}
