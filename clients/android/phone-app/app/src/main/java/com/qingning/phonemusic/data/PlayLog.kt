package com.qingning.phonemusic.data

import android.content.Context
import android.content.SharedPreferences

/**
 * 本地播放记录：曲目 id → 播放次数 + 最近一次播放时间。
 *
 * 为什么必须本地记：服务端 /play-history/list 只给「听过哪些」，条目里没有 playedAt
 * （createdAt 是曲目入库时间，不是播放时间），拿它做时间衰减会把顺序算错。
 * 所以时间信号在这里自己攒，服务端历史只当作「听过」的弱权重。
 */
object PlayLog {

    private const val PREF = "fncar_play_log"

    private var prefs: SharedPreferences? = null
    private val stats = HashMap<String, Stat>()

    data class Stat(val count: Int, val lastPlayed: Long)

    fun init(context: Context) {
        if (prefs != null) return
        val p = context.applicationContext.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        prefs = p
        for ((id, raw) in p.all) {
            val parts = (raw as? String)?.split('|') ?: continue
            val count = parts.getOrNull(0)?.toIntOrNull() ?: continue
            val at = parts.getOrNull(1)?.toLongOrNull() ?: continue
            stats[id] = Stat(count, at)
        }
    }

    fun all(): Map<String, Stat> = stats

    /** 最近 [withinMs] 内播过的曲目（用于「刚听过别马上再来」） */
    fun recent(now: Long, withinMs: Long): Set<String> =
        stats.filterValues { now - it.lastPlayed < withinMs }.keys

    /**
     * 记一次「播放过」：只刷新时间，不累加次数。
     * 切歌瞬间就调用，让「2 小时内别重复推」立刻生效。
     */
    fun touch(id: String, now: Long = System.currentTimeMillis()) {
        if (id.isBlank()) return
        val s = Stat(stats[id]?.count ?: 0, now)
        stats[id] = s
        prefs?.edit()?.putString(id, "${s.count}|${s.lastPlayed}")?.apply()
    }

    /**
     * 记一次「真的听了」：次数 +1。
     * 只有播够 30 秒（或播完）才算 —— 快速划过的歌不该抬高偏好分。
     */
    fun listen(id: String, now: Long = System.currentTimeMillis()) {
        if (id.isBlank()) return
        val s = Stat((stats[id]?.count ?: 0) + 1, now)
        stats[id] = s
        prefs?.edit()?.putString(id, "${s.count}|${s.lastPlayed}")?.apply()
    }
}
