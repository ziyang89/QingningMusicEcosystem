package com.qingning.tvmusic.data

import com.github.promeg.pinyinhelper.Pinyin
import com.qingning.tvmusic.data.model.Track

/**
 * 电视端首字母搜索（遥控器场景）：
 * - 歌名 / 歌手 / 专辑一起建索引：原文小写 + 分段的全拼 / 首字母
 *   分段规则：连续汉字合成一段（"天空之城" → 全拼 tiankongzhicheng / 首字母 tkzc），
 *   英文/数字单词各自成段（"Live" → live），避免「再见 (Live)」被 zjl 误命中
 * - 查询支持：zjl → 周杰伦；tkzc → 天空之城；zhoujielun 全拼；英文原名（carly）；数字键 T9（2=abc … 9=wxyz）
 * - 多关键词空格分词，全部命中才算结果；按命中位置打分排序（标题/首字母前缀 > 歌手前缀 > 包含）
 */
object PinyinSearch {
    data class Entry(
        val track: Track,
        val titleLower: String,
        val artistLower: String,
        val albumLower: String,
        val titleFull: List<String>,
        val titleInit: List<String>,
        val artistFull: List<String>,
        val artistInit: List<String>,
        val albumFull: List<String>,
        val albumInit: List<String>,
        val initialsDigits: List<String>,
    )

    private fun isSeparator(ch: Char): Boolean = ch.isWhitespace() || !(ch.isLetterOrDigit() || Pinyin.isChinese(ch))

    /**
     * 把字符串拆成若干段：
     * - 连续汉字 → 一段：fullPinyin=true 时拼成全拼（tiankongzhicheng），否则取首字母（tkzc）
     * - 连续拉丁字母/数字 → 一段小写原文（live / sandy / 2024）
     */
    private fun segment(s: String, initials: Boolean): List<String> {
        val out = ArrayList<String>()
        val run = StringBuilder()
        var runIsHan = false
        fun flush() {
            if (run.isNotEmpty()) {
                out.add(run.toString())
                run.setLength(0)
            }
        }
        for (ch in s) {
            if (isSeparator(ch)) {
                flush()
                runIsHan = false
                continue
            }
            if (Pinyin.isChinese(ch)) {
                if (!runIsHan) flush()
                runIsHan = true
                val py = runCatching { Pinyin.toPinyin(ch) }.getOrNull().orEmpty().lowercase()
                if (initials) {
                    if (py.isNotEmpty()) run.append(py[0])
                } else {
                    run.append(py)
                }
            } else {
                if (runIsHan) flush()
                runIsHan = false
                run.append(ch.lowercaseChar())
            }
        }
        flush()
        return out
    }

    private fun digitOf(c: Char): Char = when (c) {
        in 'a'..'c' -> '2'
        in 'd'..'f' -> '3'
        in 'g'..'i' -> '4'
        in 'j'..'l' -> '5'
        in 'm'..'o' -> '6'
        in 'p'..'s' -> '7'
        in 't'..'v' -> '8'
        in 'w'..'z' -> '9'
        in '0'..'9' -> c
        else -> '1'
    }

    fun build(tracks: List<Track>): List<Entry> = tracks.map { t ->
        val titleInit = segment(t.title, initials = true)
        val artistInit = segment(t.artist, initials = true)
        Entry(
            track = t,
            titleLower = t.title.lowercase(),
            artistLower = t.artist.lowercase(),
            albumLower = t.album.lowercase(),
            titleFull = segment(t.title, initials = false),
            titleInit = titleInit,
            artistFull = segment(t.artist, initials = false),
            artistInit = artistInit,
            albumFull = segment(t.album, initials = false),
            albumInit = segment(t.album, initials = true),
            initialsDigits = (titleInit + artistInit).map { seg -> buildString { seg.forEach { append(digitOf(it)) } } },
        )
    }

    private fun tokenScore(e: Entry, t: String): Int {
        // 纯数字：按九宫格 T9 映射匹配首字母（2=abc … 9=wxyz），电视遥控器数字键直接搜
        if (t.all { it in '0'..'9' }) {
            var best = 0
            if (e.initialsDigits.any { it.startsWith(t) }) best = 80
            if (e.initialsDigits.any { it.contains(t) }) best = maxOf(best, 60)
            if (e.titleLower.contains(t) || e.artistLower.contains(t)) best = maxOf(best, 70)
            return best
        }
        var best = 0
        if (e.titleLower.startsWith(t)) best = 100
        if (e.titleInit.any { it.startsWith(t) }) best = maxOf(best, 96)
        if (e.artistLower.startsWith(t)) best = maxOf(best, 92)
        if (e.artistInit.any { it.startsWith(t) }) best = maxOf(best, 90)
        if (e.titleFull.any { it.startsWith(t) }) best = maxOf(best, 84)
        if (e.titleLower.contains(t)) best = maxOf(best, 74)
        if (e.titleInit.any { it.contains(t) }) best = maxOf(best, 70)
        if (e.artistLower.contains(t) || e.artistInit.any { it.contains(t) }) best = maxOf(best, 64)
        if (e.artistFull.any { it.contains(t) }) best = maxOf(best, 60)
        if (e.titleFull.any { it.contains(t) }) best = maxOf(best, 56)
        if (e.albumLower.contains(t) || e.albumInit.any { it.contains(t) } || e.albumFull.any { it.contains(t) }) best = maxOf(best, 46)
        return best
    }

    /** 返回按相关度排序的结果；query 为空返回空列表 */
    fun search(index: List<Entry>, query: String): List<Track> {
        val tokens = query.trim().lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return emptyList()
        val scored = ArrayList<Pair<Entry, Int>>()
        for (e in index) {
            var total = 0
            var ok = true
            for (t in tokens) {
                val s = tokenScore(e, t)
                if (s == 0) {
                    ok = false
                    break
                }
                total += s
            }
            if (ok) scored.add(e to total)
        }
        scored.sortWith(compareByDescending<Pair<Entry, Int>> { it.second }.thenBy { it.first.track.title.lowercase() })
        return scored.map { it.first.track }
    }
}
