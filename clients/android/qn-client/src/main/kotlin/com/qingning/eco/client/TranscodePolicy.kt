package com.qingning.eco.client

/** 转码档位：codec ∈ mp3 / flac / aac / opus；bitrate 为 0 表示用服务端该格式默认码率（flac 无损忽略码率） */
data class TranscodeTier(val codec: String, val bitrate: Int = 0)

/**
 * 转码策略（客户端侧，与服务端 `/api/v1/transcode/{id}?codec=&bitrate=` 对齐）：
 *  - 原生可直放的格式（flac / mp3 / aac / vorbis / opus / pcm）走原始流直链，不转码；
 *  - ALAC / APE / WavPack / DSD / Musepack 等高风险格式按 `flac → mp3 320 → mp3 128` 逐级降级
 *    （服务端转码为 progressive 直链，拖动进度时用 `start=` 重启）。
 */
object TranscodePolicy {

    val DIRECT_CODECS: Set<String> = setOf("flac", "mp3", "aac", "vorbis", "opus", "pcm")

    /** 降级顺序：先尝试无损重封装（ALAC→FLAC），失败再降到 MP3 320，最后 MP3 128 */
    val TIERS: List<TranscodeTier> = listOf(
        TranscodeTier("flac", 0),
        TranscodeTier("mp3", 320),
        TranscodeTier("mp3", 128),
    )

    fun normalizeCodec(codec: String): String = codec.trim().lowercase()

    /** 是否需要服务端转码（codec 为空/未知时按需要处理，让服务端兜底） */
    fun needsTranscode(codec: String): Boolean = normalizeCodec(codec) !in DIRECT_CODECS

    /** 该格式的降级档位列表；可直接播放时为空 */
    fun tiersFor(codec: String): List<TranscodeTier> = if (needsTranscode(codec)) TIERS else emptyList()

    /** 当前档位失败后的下一档；已是最后一档返回 null */
    fun nextTier(tried: TranscodeTier?): TranscodeTier? {
        if (tried == null) return TIERS.first()
        val idx = TIERS.indexOfFirst { it.codec == normalizeCodec(tried.codec) && it.bitrate == tried.bitrate }
        return when {
            idx < 0 -> TIERS.first()
            else -> TIERS.getOrNull(idx + 1)
        }
    }

    /** 把任意 (codec, bitrate) 归一化成合法档位（未知 codec 回落 mp3） */
    fun sanitize(codec: String, bitrate: Int): TranscodeTier {
        val c = normalizeCodec(codec)
        return when (c) {
            "mp3", "flac", "aac", "opus" -> TranscodeTier(c, if (c == "flac") 0 else bitrate)
            else -> TranscodeTier("mp3", bitrate.takeIf { it in 32..320 } ?: 320)
        }
    }

    /** progressive 转码直链（虚拟媒体域名，经 [QnHttp.api] 拦截器改写到当前端点） */
    fun transcodeUrl(trackId: String, tier: TranscodeTier): String =
        QnHttp.mediaUrl("/api/v1/transcode/$trackId?codec=${tier.codec}&bitrate=${tier.bitrate}")
}
