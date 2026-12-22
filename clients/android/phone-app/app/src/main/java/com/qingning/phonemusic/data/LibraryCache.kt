package com.qingning.phonemusic.data

import android.content.Context
import android.util.Log
import com.qingning.eco.client.LibraryCacheCodec
import com.qingning.eco.client.LibrarySnapshot
import com.qingning.phonemusic.data.model.Track
import java.io.File

/**
 * 曲库本地快照（M2 起改用共享模块 qn-client 的 [LibraryCacheCodec]：版本化 JSON，键 = `qn:<serverId>`）。
 *
 * 冷启动先读快照把界面撑起来，再后台静默刷新；选路切换端点后 serverId 不变，快照不作废。
 * 旧版的紧凑二进制文件 `library_snapshot.bin` 不再读取，保存 / 清理时顺手删除。
 */
object LibraryCache {

    private const val TAG = "FnCache"
    private const val FILE = "library_snapshot.json"
    private const val LEGACY_FILE = "library_snapshot.bin"

    /** 快照内容：曲库 + 收藏 + 服务端历史 + 当前这批推荐 */
    class Snapshot(
        val tracks: List<Track>,
        val favorites: Set<String>,
        val history: List<Track>,
        val recommended: List<Track>,
    )

    private fun file(ctx: Context) = File(ctx.filesDir, FILE)
    private fun legacyFile(ctx: Context) = File(ctx.filesDir, LEGACY_FILE)

    /** 读快照（IO 线程调用）；键对不上 / 不存在 / 版本不符 / 解析失败都返回 null */
    fun load(ctx: Context, key: String): Snapshot? {
        if (key.isBlank()) return null
        val snap = LibraryCacheCodec.read(file(ctx), key) ?: return null
        return Snapshot(snap.tracks, snap.favorites.toSet(), snap.history, snap.recommended)
    }

    /** 写快照（IO 线程调用）：共享编解码器内部先写临时文件再改名，写一半被杀也不会留下坏文件 */
    fun save(
        ctx: Context,
        key: String,
        tracks: List<Track>,
        favorites: Set<String>,
        history: List<Track>,
        recommended: List<Track>,
    ) {
        if (key.isBlank() || tracks.isEmpty()) return
        val ok = LibraryCacheCodec.write(
            file(ctx),
            LibrarySnapshot(
                key = key,
                savedAt = System.currentTimeMillis() / 1000,
                tracks = tracks,
                favorites = favorites.toList(),
                history = history,
                recommended = recommended,
            ),
        )
        if (ok) {
            runCatching { legacyFile(ctx).delete() }
        } else {
            Log.w(TAG, "library snapshot save failed")
        }
    }

    fun clear(ctx: Context) {
        LibraryCacheCodec.clear(file(ctx))
        runCatching { legacyFile(ctx).delete() }
    }
}
