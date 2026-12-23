package com.qingning.tvmusic.data

import android.content.Context
import android.util.Log
import com.qingning.tvmusic.data.model.Track
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File

/**
 * 曲库本地快照。
 *
 * 以前每次冷启动（或进程被系统回收后回来）都要重新向 NAS 拉 11 页曲目 + 收藏 + 历史，
 * 车机上要转好几秒，看起来就是「每次重进都在重新载入」。这里把最近一次拉到的曲库
 * 整份写到 filesDir，启动时先读快照把界面撑起来，再后台静默刷新。
 *
 * 格式是手写的紧凑二进制（字段按 Track 顺序依次读写）：
 *  - 比 Java 序列化快得多（实测 4000 首 30~50ms vs 200ms+，后者反射开销大）；
 *  - 比 JSON 快得多也小得多（省掉键名与解析）；
 *  - 代价是改 Track 字段时必须同步改这里的读写顺序，并且把 [VERSION] +1 让旧文件作废。
 * 快照里带 host，换了 NAS 地址自动作废；版本对不上 / 解析失败直接当没有。
 */
object LibraryCache {

    private const val TAG = "FnCache"
    private const val FILE = "library_snapshot.bin"
    private const val MAGIC = 0x514E4D53 // "QNMS"
    private const val VERSION = 2
    private const val MAX_COUNT = 200_000

    /** 快照内容：曲库 + 收藏 + 服务端历史 + 当前这批推荐（后两个不存的话首屏会跳/闪） */
    class Snapshot(
        val tracks: List<Track>,
        val favorites: Set<String>,
        val history: List<Track>,
        val recommended: List<Track>,
    )

    private fun file(ctx: Context) = File(ctx.filesDir, FILE)

    /** 读快照（IO 线程调用）；host 对不上 / 不存在 / 解析失败都返回 null */
    fun load(ctx: Context, host: String): Snapshot? {
        val f = file(ctx)
        if (!f.exists() || f.length() == 0L) return null
        return runCatching {
            DataInputStream(f.inputStream().buffered()).use { ins ->
                if (ins.readInt() != MAGIC) return@use null
                if (ins.readInt() != VERSION) return@use null
                if (ins.readUTF() != host) return@use null
                val tracks = readTracks(ins)
                val favCount = ins.readInt()
                if (favCount < 0 || favCount > MAX_COUNT) return@use null
                val favorites = HashSet<String>(favCount * 2)
                repeat(favCount) { favorites.add(ins.readUTF()) }
                val history = readTracks(ins)
                val recommended = readTracks(ins)
                Snapshot(tracks, favorites, history, recommended)
            }
        }.onFailure { Log.w(TAG, "library snapshot load failed: ${it.message}") }.getOrNull()
    }

    /** 写快照（IO 线程调用）：先写临时文件再改名，写一半被杀也不会留下坏文件 */
    fun save(
        ctx: Context,
        host: String,
        tracks: List<Track>,
        favorites: Set<String>,
        history: List<Track>,
        recommended: List<Track>,
    ) {
        if (host.isBlank() || tracks.isEmpty()) return
        runCatching {
            val target = file(ctx)
            val tmp = File(ctx.filesDir, "$FILE.tmp")
            DataOutputStream(tmp.outputStream().buffered()).use { out ->
                out.writeInt(MAGIC)
                out.writeInt(VERSION)
                out.writeUTF(host)
                writeTracks(out, tracks)
                out.writeInt(favorites.size)
                for (id in favorites) out.writeUTF(id)
                writeTracks(out, history)
                writeTracks(out, recommended)
            }
            if (!tmp.renameTo(target)) {
                target.delete()
                if (!tmp.renameTo(target)) tmp.delete()
            }
        }.onFailure { Log.w(TAG, "library snapshot save failed: ${it.message}") }
    }

    fun clear(ctx: Context) {
        runCatching { file(ctx).delete() }
    }

    // ---- 读写：顺序与 Track 字段一一对应，改字段记得改这里 + VERSION ----

    private fun writeTracks(out: DataOutputStream, list: List<Track>) {
        out.writeInt(list.size)
        for (t in list) {
            out.writeUTF(t.id)
            out.writeUTF(t.title)
            out.writeUTF(t.artist)
            out.writeUTF(t.album)
            out.writeUTF(t.albumId)
            out.writeLong(t.durationMs)
            out.writeInt(t.palette)
            writeOptStr(out, t.coverUri)
            writeOptStr(out, t.streamUri)
            out.writeUTF(t.format)
            out.writeUTF(t.genre)
            out.writeUTF(t.codec)
            out.writeInt(t.bitrateBps)
            out.writeInt(t.sampleRateHz)
            out.writeInt(t.channels)
            out.writeInt(t.bitDepth)
            out.writeLong(t.sizeBytes)
        }
    }

    private fun readTracks(ins: DataInputStream): List<Track> {
        val n = ins.readInt()
        if (n < 0 || n > MAX_COUNT) throw IllegalStateException("bad track count: $n")
        val out = ArrayList<Track>(n)
        repeat(n) {
            out += Track(
                id = ins.readUTF(),
                title = ins.readUTF(),
                artist = ins.readUTF(),
                album = ins.readUTF(),
                albumId = ins.readUTF(),
                durationMs = ins.readLong(),
                palette = ins.readInt(),
                coverUri = readOptStr(ins),
                streamUri = readOptStr(ins),
                format = ins.readUTF(),
                genre = ins.readUTF(),
                codec = ins.readUTF(),
                bitrateBps = ins.readInt(),
                sampleRateHz = ins.readInt(),
                channels = ins.readInt(),
                bitDepth = ins.readInt(),
                sizeBytes = ins.readLong(),
            )
        }
        return out
    }

    private fun writeOptStr(out: DataOutputStream, s: String?) {
        if (s == null) {
            out.writeBoolean(false)
        } else {
            out.writeBoolean(true)
            out.writeUTF(s)
        }
    }

    private fun readOptStr(ins: DataInputStream): String? = if (ins.readBoolean()) ins.readUTF() else null
}
