package com.qingning.eco.client

import kotlinx.serialization.Serializable
import java.io.File

/**
 * 曲库本地快照（带版本号与归属键）。
 *
 *  - 键（[LibraryCacheCodec.keyOf]）：青柠按 `qn:<serverId>`（选路切换端点后 host 会变，但仍是同一台服务端，
 *    快照不该作废）；飞牛按 `fn:<host>`；
 *  - 版本（[LibraryCacheCodec.VERSION]）：模型字段变化时 +1，旧快照自动作废；
 *  - 格式：kotlinx.serialization JSON（字段有默认值，新增字段向后兼容；`ignoreUnknownKeys` 容忍旧客户端读新快照）；
 *  - 写入先写临时文件再改名，写一半被杀也不会留下坏文件。
 */
@Serializable
data class LibrarySnapshot(
    val version: Int = LibraryCacheCodec.VERSION,
    val key: String,
    val savedAt: Long = 0L,
    val tracks: List<Track> = emptyList(),
    val favorites: List<String> = emptyList(),
    val history: List<Track> = emptyList(),
    val recommended: List<Track> = emptyList(),
)

object LibraryCacheCodec {
    const val VERSION: Int = 1
    const val MAX_ITEMS: Int = 200_000

    /** 快照归属键：青柠按 serverId（端点切换不失效）；飞牛按 host */
    fun keyOf(backendId: String, serverId: String, host: String): String =
        if (backendId == "qn") "qn:" + serverId.ifBlank { host } else "$backendId:$host"

    fun encode(snapshot: LibrarySnapshot): String = QnJson.encodeToString(LibrarySnapshot.serializer(), snapshot)

    /** 解码；版本不符 / 归属键不符（expectKey 非空时）/ 解析失败 / 数量异常都返回 null */
    fun decode(text: String, expectKey: String? = null): LibrarySnapshot? {
        val s = runCatching { QnJson.decodeFromString(LibrarySnapshot.serializer(), text) }.getOrNull() ?: return null
        if (s.version != VERSION) return null
        if (expectKey != null && s.key != expectKey) return null
        if (s.tracks.size > MAX_ITEMS || s.history.size > MAX_ITEMS || s.recommended.size > MAX_ITEMS || s.favorites.size > MAX_ITEMS) return null
        return s
    }

    fun write(file: File, snapshot: LibrarySnapshot): Boolean = runCatching {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(encode(snapshot), Charsets.UTF_8)
        if (!tmp.renameTo(file)) {
            file.delete()
            if (!tmp.renameTo(file)) {
                tmp.delete()
                return@runCatching false
            }
        }
        true
    }.getOrDefault(false)

    fun read(file: File, expectKey: String? = null): LibrarySnapshot? {
        if (!file.isFile || file.length() == 0L) return null
        return runCatching { decode(file.readText(Charsets.UTF_8), expectKey) }.getOrNull()
    }

    fun clear(file: File) {
        runCatching { file.delete() }
    }
}
