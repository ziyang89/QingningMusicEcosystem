package com.qingning.phonemusic.data

import android.util.Log
import com.qingning.phonemusic.data.model.Track
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * For You 打分器（v2，借鉴公开推荐算法实现；纯本地、无训练、无外网依赖）。
 *
 * 参考：
 *  - **Implicit feedback + 时间衰减半衰期**（Hu/Koren/Volinsky, 2008 隐式反馈思路）：
 *    本地播放记录带时间戳，权重按 7 天半衰期衰减，重复收听开方（避免单曲刷榜）；
 *    服务端 /play-history 无时间戳，只当「听过」的弱权重；收藏是最强信号。
 *  - **IDF 特征加权**（BM25 / TF-IDF 里的逆文档频率思路，implicit 库的 bm25_weight 同款）：
 *    歌手、曲风按它们在曲库里的出现次数打折 —— 周杰伦 232 首、许飞 147 首这类常见歌手
 *    不会把整页推荐占满，小众歌手保留更高的权重。
 *  - **会话（session）短期偏好**：按 lastPlayed 倒序取最近 12 首，额外抬高其歌手/曲风的分数，
 *    让推荐跟随「最近在听什么」，而不只是长期口味。
 *  - **UCB1 探索**（Auer et al., 2002）：探索项按 `1/sqrt(n_i+1)` 给未听/少听的歌更高分
 *    （n_i 为该曲目有效收听次数），再乘每次换一批的随机抖动，不是纯随机。
 *  - **MMR 多样性重排**（Carbonell & Goldstein, 1998, SIGIR）：
 *    `MMR = argmax [ λ·rel(i) − (1−λ)·max_{j∈S} sim(i,j) ]`，先取相关性 top 候选，
 *    再逐个挑「相关性高且与已选最不相似」的歌；相似度 = 同歌手 1.0 + 同专辑 0.35 + 同曲风 0.10。
 *
 * 不采用：协同过滤 / ALS / EASE^R（需要多用户交互矩阵，本 App 是单机单用户，无数据可学）、
 * 深度模型（无训练数据且体积大）、Last.fm/ListenBrainz 推荐 API（需要 key/账号，本地曲库匹配率低）。
 *
 * 最终分 = 偏好 0.55 + 会话 0.10 + 新鲜度 0.15 + 探索 0.20（探索占比对齐 15~25% 的常见实践）。
 */
object Recommender {

    private const val TAG = "FnRec"

    /** 偏好半衰期：7 天前听的一次，权重只剩一半 */
    private const val HALF_LIFE_DAYS = 7.0

    /** 会话窗口：最近听过的 12 首算「当下口味」 */
    private const val SESSION_SIZE = 12

    /** 相关性 / 多样性的权衡：λ=0.62 偏相关，但同歌手/同专辑的惩罚足以把新歌手换进来 */
    private const val MMR_LAMBDA = 0.62f

    /** MMR 候选池大小：先按分数取前 240 首再重排成 30 首 */
    private const val CANDIDATE_POOL = 240

    /** 同一歌手在 30 首里最多出现 3 次（MMR 之外的硬上限，防极端情况） */
    private const val MAX_PER_ARTIST = 3

    /** 刚听过的歌（2 小时内）不再推 */
    private const val RECENT_WINDOW_MS = 2 * 60 * 60 * 1000L

    private const val W_PREF = 0.55f
    private const val W_SESSION = 0.10f
    private const val W_FRESH = 0.15f
    private const val W_EXPLORE = 0.20f

    fun build(
        library: List<Track>,
        favorites: Set<String>,
        localStats: Map<String, PlayLog.Stat>,
        serverHistory: List<Track>,
        limit: Int = 30,
        now: Long = System.currentTimeMillis(),
        seed: Long = System.currentTimeMillis(),
    ): List<Track> {
        if (library.isEmpty()) return emptyList()

        val byId = library.associateBy { it.id }
        val n = library.size

        // ---- 曲库里歌手 / 曲风的出现次数（DF）→ IDF 系数 ----
        val artistDf = HashMap<String, Int>()
        val genreDf = HashMap<String, Int>()
        for (t in library) {
            for (a in splitArtists(t.artist)) artistDf[a] = (artistDf[a] ?: 0) + 1
            if (t.genre.isNotBlank()) genreDf[t.genre] = (genreDf[t.genre] ?: 0) + 1
        }
        val lnN = ln(n.toDouble().coerceAtLeast(2.0))

        /** ln(N/(1+df))/ln(N) ∈ [0,1]；保留 0.35 底，避免冷门歌手过度支配 */
        fun idf(df: Int): Float {
            val raw = (ln(n.toDouble() / (1 + df)) / lnN).toFloat().coerceIn(0f, 1f)
            return 0.35f + 0.65f * raw
        }

        val artistW = HashMap<String, Float>()
        val genreW = HashMap<String, Float>()

        fun bump(track: Track, w: Float) {
            if (w <= 0f) return
            for (a in splitArtists(track.artist)) artistW[a] = (artistW[a] ?: 0f) + w
            if (track.genre.isNotBlank()) genreW[track.genre] = (genreW[track.genre] ?: 0f) + w
        }

        // 1) 本地记录：带时间衰减，重复听有加成（开方，避免单曲刷榜）
        for ((id, stat) in localStats) {
            val track = byId[id] ?: continue
            val ageDays = (now - stat.lastPlayed).coerceAtLeast(0L) / 86_400_000.0
            val decay = 0.5.pow(ageDays / HALF_LIFE_DAYS)
            bump(track, (decay * stat.count.coerceAtMost(6).toDouble().pow(0.5)).toFloat())
        }

        // 2) 服务端历史：无时间戳，按顺序给递减的固定权重（越靠前算越近）
        serverHistory.take(200).forEachIndexed { i, t ->
            bump(t, (0.55f * exp(-ln(2.0) * i / 60.0)).toFloat())
        }

        // 3) 收藏：最强的静态偏好
        for (t in library) {
            if (t.id in favorites) bump(t, 1.2f)
        }

        // 4) 会话（最近 12 首）→ 当下口味：歌手 / 曲风各记一笔
        val sessionArtist = HashMap<String, Float>()
        val sessionGenre = HashMap<String, Float>()
        localStats.entries
            .sortedByDescending { it.value.lastPlayed }
            .asSequence()
            .mapNotNull { byId[it.key] }
            .take(SESSION_SIZE)
            .forEachIndexed { i, t ->
                // 越近权重越高（线性递减），歌手/曲风分开累计
                val w = (SESSION_SIZE - i).toFloat() / SESSION_SIZE
                for (a in splitArtists(t.artist)) sessionArtist[a] = (sessionArtist[a] ?: 0f) + w
                if (t.genre.isNotBlank()) sessionGenre[t.genre] = (sessionGenre[t.genre] ?: 0f) + w
            }

        val maxArtist = artistW.values.maxOrNull() ?: 0f
        val maxGenre = genreW.values.maxOrNull() ?: 0f
        val maxSessArtist = sessionArtist.values.maxOrNull() ?: 0f
        val maxSessGenre = sessionGenre.values.maxOrNull() ?: 0f

        // UCB1 探索：总收听次数 N，每首歌的有效收听次数 n_i
        val totalListens = localStats.values.sumOf { it.count }
        val ucbNorm = sqrt(ln(totalListens + 2.0)).coerceAtLeast(1.0)

        val recent = PlayLog.recent(now, RECENT_WINDOW_MS)
        val rnd = Random(seed)

        // ---- 全量打分（偏好 + 会话 + 新鲜度 + 探索）----
        val scored = library
            .mapIndexed { idx, track ->
                val artists = splitArtists(track.artist)

                // 偏好：歌手为主、曲风为辅；各自乘 IDF 折扣（常见歌手/曲风降权）
                var a = 0f
                for (x in artists) {
                    val w = artistW[x] ?: continue
                    val v = w * idf(artistDf[x] ?: 0)
                    if (v > a) a = v
                }
                val g = if (track.genre.isNotBlank() && maxGenre > 0f) {
                    (genreW[track.genre] ?: 0f) * idf(genreDf[track.genre] ?: 0)
                } else 0f
                val pref = if (maxArtist > 0f) {
                    val ap = (a / maxArtist).coerceIn(0f, 1f)
                    val gp = if (maxGenre > 0f) (g / maxGenre).coerceIn(0f, 1f) else 0f
                    if (maxGenre > 0f) ap * 0.65f + gp * 0.35f else ap
                } else 0f

                // 会话：最近在听的歌手 / 曲风
                var sa = 0f
                for (x in artists) {
                    val v = sessionArtist[x] ?: 0f
                    if (v > sa) sa = v
                }
                val sg = if (track.genre.isNotBlank()) sessionGenre[track.genre] ?: 0f else 0f
                val sess = if (maxSessArtist > 0f) {
                    val sap = (sa / maxSessArtist).coerceIn(0f, 1f)
                    val sgp = if (maxSessGenre > 0f) (sg / maxSessGenre).coerceIn(0f, 1f) else 0f
                    sap * 0.65f + sgp * 0.35f
                } else 0f

                // 新鲜度：library 本身按 createdAt,desc 返回，下标越小越新
                val fresh = exp(-idx / 700.0).toFloat()

                // 探索（UCB1）：n_i=0 → 1.0，听 1 次 → 0.707，听 4 次 → 0.447；乘随机抖动让「换一批」有变化
                val nListen = localStats[track.id]?.count ?: 0
                val ucb = (sqrt(ln(totalListens + 2.0) / (nListen + 1)) / ucbNorm).toFloat().coerceIn(0f, 1f)
                val explore = ucb * (0.70f + 0.30f * rnd.nextFloat())

                track to (W_PREF * pref + W_SESSION * sess + W_FRESH * fresh + W_EXPLORE * explore)
            }
            // 2 小时内刚听过的、以及已收藏的（首页「收藏」区已能看到）都不再推荐
            .filter { (t, _) -> t.id !in favorites && t.id !in recent }
            .sortedByDescending { it.second }
            // 同一首只留分最高的一版：Live / 重制 / 不同专辑会让同一首歌反复占位
            .distinctBy { normalizeTitle(it.first.title) + "|" + normalizeTitle(it.first.artist) }

        if (scored.isEmpty()) return emptyList()

        // ---- MMR 多样性重排：从 top 候选里挑「既相关又彼此不像」的 limit 首 ----
        val pool = scored.take(CANDIDATE_POOL)
        val rel = FloatArray(pool.size)
        val lo = pool.last().second
        val hi = pool.first().second
        for (i in pool.indices) {
            rel[i] = if (hi - lo > 1e-6f) ((pool[i].second - lo) / (hi - lo)).coerceIn(0f, 1f) else 1f
        }

        val out = ArrayList<Track>(limit)
        val picked = BooleanArray(pool.size)
        val maxSim = FloatArray(pool.size) // 与已选集合的最大相似度，每轮只增不减
        val perArtist = HashMap<String, Int>()

        while (out.size < limit) {
            var best = -1
            var bestV = Float.NEGATIVE_INFINITY
            for (i in pool.indices) {
                if (picked[i]) continue
                val t = pool[i].first
                // 硬上限：同歌手最多 3 首（MMR 通常已经打散，这里兜住极端情况）
                val used = artistsOf(t).maxOfOrNull { perArtist[it] ?: 0 } ?: 0
                if (used >= MAX_PER_ARTIST) continue
                val v = MMR_LAMBDA * rel[i] - (1f - MMR_LAMBDA) * maxSim[i]
                if (v > bestV) {
                    bestV = v
                    best = i
                }
            }
            if (best < 0) break
            picked[best] = true
            val chosen = pool[best].first
            out += chosen
            for (a in artistsOf(chosen)) perArtist[a] = (perArtist[a] ?: 0) + 1
            for (i in pool.indices) {
                if (picked[i]) continue
                val s = similarity(chosen, pool[i].first)
                if (s > maxSim[i]) maxSim[i] = s
            }
        }

        // 歌手硬上限导致凑不满：放宽上限把候选池里剩下的按原分数顺序补齐
        if (out.size < limit) {
            for (i in pool.indices) {
                if (out.size >= limit) break
                if (!picked[i]) {
                    picked[i] = true
                    out += pool[i].first
                }
            }
        }
        // 候选池被过滤后不足 limit：从剩余 scored 里补（宁可有重复歌手，也不要短队列）
        if (out.size < limit) {
            val have = out.mapTo(HashSet()) { it.id }
            for ((t, _) in scored) {
                if (out.size >= limit) break
                if (have.add(t.id)) out += t
            }
        }

        Log.i(
            TAG,
            "build lib=$n picked=${out.size} artists=${out.mapTo(HashSet()) { it.artist }.size} " +
                "albums=${out.mapTo(HashSet()) { it.albumId }.size} genres=${out.mapTo(HashSet()) { it.genre }.size} " +
                "top=${out.take(4).joinToString(" / ") { it.title + "-" + it.artist }}",
        )
        return out
    }

    /**
     * 两首歌的内容相似度（MMR 的 sim）：同歌手 1.0、同专辑 0.35、同曲风 0.10，clamp 到 0..1。
     * 同歌手是「同一个人」的强信号，给满 1.0 —— MMR 对已出现歌手的下一首罚 0.38，
     * 相当于要求它比一个全新歌手高约 0.6 的归一化相关性才会再次入选，从而把歌手打散。
     * 合作曲按「任意一位歌手相同」算同歌手。
     */
    private fun similarity(a: Track, b: Track): Float {
        var s = 0f
        val aa = splitArtists(a.artist)
        val ba = splitArtists(b.artist)
        if (aa.isNotEmpty() && ba.isNotEmpty() && aa.any { it in ba }) s += 1.0f
        if (a.albumId.isNotBlank() && a.albumId == b.albumId) s += 0.35f
        if (a.genre.isNotBlank() && a.genre == b.genre) s += 0.10f
        return s.coerceIn(0f, 1f)
    }

    /** 归一化后的歌手列表；空则退回整串，保证永远有 key 可用 */
    private fun artistsOf(track: Track): List<String> =
        splitArtists(track.artist).ifEmpty { listOf(track.artist) }

    /** "A / B" → ["A","B"]；也吃 "," 与 "&"，避免组合歌手永远匹配不上 */
    private fun splitArtists(raw: String): List<String> =
        raw.split('/', ',', '&', '、')
            .map { it.trim() }
            .filter { it.isNotBlank() && it != "未知歌手" }

    /**
     * 歌名归一化，用来判断「是不是同一首」。
     * 只剥括号段和「 - Live / - Remastered」这类尾注 —— 不能见空格就截断，
     * 英文歌名本身带空格（"Bombastic Love"），那样会把不同歌并成一首。
     */
    private fun normalizeTitle(raw: String): String {
        var s = raw.lowercase().replace('\u3000', ' ').trim()
        s = s.replace(Regex("""[(\[（【][^)\]）】]*[)\]）】]"""), "")
        s = s.replace(
            Regex("""\s*[-–—]\s*(live|remaster(ed)?.*|remix|version.*|edit|mix|acoustic|instrumental|karaoke|伴奏|现场).*$"""),
            "",
        )
        return s.trim()
    }
}
