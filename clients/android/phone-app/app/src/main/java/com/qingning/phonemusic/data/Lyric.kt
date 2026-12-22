package com.qingning.phonemusic.data

/** 一行歌词：时间戳 + 原文，可选译文（同一时间戳的第二行视为译文） */
data class LyricLine(
    val timeMs: Long,
    val text: String,
    val translation: String? = null,
)

/**
 * LRC 歌词格式解析（支持 [mm:ss.xx] 时间戳与同行译文）。
 *
 * /lyric/list?trackGUID= 返回的 content 是这样的：
 * ```
 * [00:00.261] <00:00.261>瞳<00:00.846>を<00:01.046>と<...>て
 * [04:54.664]能够克服 失去至爱的那份坚强
 * ```
 * 原文行带 `<mm:ss.xxx>` 逐字同步标签，译文行没有 —— 靠这一点区分：
 * 不带逐字标签、且时间戳和上一行相同 ⇒ 是上一行的译文，不单独成行。
 */
object Lrc {

    private val timeTag = Regex("""\[(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?]""")
    private val wordTag = Regex("""<\d{1,3}:\d{1,2}(?:[.:]\d{1,3})?>""")
    /** 词/曲/编曲/制作这类制作信息行，不算歌词（QQ、网易云公开歌词里大量带时间戳） */
    private val creditLine = Regex(
        """^(作词|作曲|编曲|填词|制作人|制作|监制|出品|发行人|发行|混音|混音师|录音|录音师|录音棚|吉他|贝斯|鼓手|鼓|键盘|合成器|和声|合声|和声编写|合声编写|编写|企划|统筹|策划|营销|母带|弦乐|钢琴|封面|OP|SP|词|曲)\s*[:：]""",
        RegexOption.IGNORE_CASE,
    )

    fun parse(raw: String?, trackTitle: String = ""): List<LyricLine> {
        if (raw.isNullOrBlank()) return emptyList()
        val out = ArrayList<LyricLine>(96)

        for (line in raw.lineSequence()) {
            val tags = timeTag.findAll(line).toList()
            if (tags.isEmpty()) continue

            val hasWordSync = wordTag.containsMatchIn(line)
            val body = line.substring(tags.last().range.last + 1)
                .replace(wordTag, "")
                .trim()
            if (body.isEmpty()) continue

            // QQ 音乐一部分带译文的歌词是「原文 + 细空格(U+2009) + 译文」挤在同一行，
            // 拆成原文与译文两行存储（否则整句挤一行会被省略号截断）
            var text = body
            var inlineTranslation: String? = null
            val sep = body.indexOf('\u2009')
            if (sep > 0 && sep < body.lastIndex) {
                val left = body.substring(0, sep).trim()
                val right = body.substring(sep + 1).trim()
                if (left.isNotEmpty() && right.isNotEmpty()) {
                    text = left
                    inlineTranslation = right
                }
            }

            for (m in tags) {
                val min = m.groupValues[1].toLongOrNull() ?: continue
                val sec = m.groupValues[2].toLongOrNull() ?: 0L
                val frac = m.groupValues[3]
                val ms = when (frac.length) {
                    0 -> 0L
                    1 -> frac.toLong() * 100
                    2 -> frac.toLong() * 10
                    else -> frac.take(3).toLong()
                }
                val time = min * 60_000L + sec * 1_000L + ms

                val last = out.lastOrNull()
                if (!hasWordSync && inlineTranslation == null &&
                    last != null && last.timeMs == time && last.translation == null
                ) {
                    out[out.lastIndex] = last.copy(translation = body)
                } else {
                    out.add(LyricLine(time, text, inlineTranslation))
                }
            }
        }
        // 词/曲/编曲这类元数据不算歌词；开头那条「歌名 - 歌手」是 LRC 标题行，也去掉
        return out
            .filterNot { it.text.startsWith("词：") || it.text.startsWith("曲：") }
            .filterNot { it.text.startsWith("作词：") || it.text.startsWith("作曲：") }
            .filterNot { it.text.startsWith("编曲：") || it.text.startsWith("制作人：") }
            .filterNot { creditLine.containsMatchIn(it.text.trim()) }
            // 开头那条「歌名 - 歌手」是 LRC 标题行：时间戳在 3 秒内且以当前歌名开头，不算歌词
            .filterNot { it.timeMs < 3_000L && trackTitle.isNotBlank() && it.text.startsWith(trackTitle) }
            .sortedBy { it.timeMs }
    }

    /** 当前应高亮的行下标；还没到第一句时返回 -1 */
    fun indexAt(lines: List<LyricLine>, positionMs: Long): Int {
        if (lines.isEmpty()) return -1
        var lo = 0
        var hi = lines.lastIndex
        var ans = -1
        while (lo <= hi) {
            val mid = (lo + hi) / 2
            if (lines[mid].timeMs <= positionMs) {
                ans = mid
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }
        return ans
    }
}
