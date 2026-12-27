package com.qingning.eco.client

/**
 * 音乐服务端后端抽象：青柠音乐服务端（[QnBackend]，`/api/v1`，端口 58300，Bearer token，自动选路，progressive 转码）。
 *
 * 上层（曲库仓库 / 播放器 / ViewModel / Compose 界面）只面向本接口，不直接接触 HTTP 细节。
 * 目前只有 [QnBackend] 一个实现（已移除飞牛 NAS 后端）；保留接口是为了上层与单测解耦。
 *
 * 媒体地址约定：`streamUri / coverUri / transcodePlayUrl` 使用虚拟媒体域名 [MEDIA_HOST]，
 * 请求时由 [QnHttp.api] 拦截器改写到当前选中端点——选路切换后 Track 里的地址无需重建。
 */
interface MusicBackend {
    /** 后端标识（恒为 "qn"） */
    val id: String

    /** 展示名（连接页 / 设置页 / 首页提示用） */
    val label: String

    /** 当前服务端基地址（含协议与端口，无尾斜杠；即选路当前端点） */
    val host: String

    val isReady: Boolean

    /** 恢复会话：配置基地址与 token（token 可为 null） */
    fun configure(host: String, token: String?)

    /** 清掉登录态（保留 host） */
    fun clearToken()

    /** 把用户输入整理成规范基地址（补协议 / 默认端口 58300） */
    fun normalizeHost(input: String): String

    /** 登录并返回 token；失败抛 [QnException]（消息可直接展示给用户） */
    suspend fun login(user: String, password: String, deviceId: String): String

    suspend fun tracks(page: Int = 1, size: Int = 500): List<Track>

    /** 搜索（中文子串 / 拼音全拼 / 首字母，服务端 `/api/v1/search`） */
    suspend fun search(query: String, type: String = "all", page: Int = 1, size: Int = 50): SearchResult

    /** 歌词原文（LRC）；没有返回 null。歌词由服务端统一获取（本地 .lrc / 缓存 / 在线补全） */
    suspend fun lyric(trackId: String): String?

    /**
     * 单曲按需补全：请求服务端为这首歌在线匹配封面与歌词（服务端关闭在线补全时只返回当前状态）。
     * 失败抛 [QnException]；成功返回最新封面地址 / 歌词状态。
     */
    suspend fun enrichTrack(trackId: String): TrackEnrich

    /** 收藏曲目 id 集合（分页拉全） */
    suspend fun favoriteIds(): Set<String>

    suspend fun setFavorite(trackId: String, on: Boolean): Boolean

    /** 播放历史（最近听过；用于推荐 /「听过哪些」） */
    suspend fun playHistory(size: Int = 200): List<Track>

    /** 原始音频流地址（支持 Range） */
    fun streamUrl(id: String): String

    /** 封面地址；coverId 为空 / "null" 返回 null */
    fun coverUrl(coverId: String, size: Int = 480): String?

    /**
     * 准备服务端转码：记住该曲目的档位（progressive 无状态直链，无需建任务）。
     * 成功返回可播放地址，失败返回 null。
     */
    suspend fun prepareTranscode(trackId: String, codec: String, bitrate: Int): String?

    /** 当前这首曲目的转码播放地址（播放器重建媒体源时用）；未准备过返回 null */
    fun transcodePlayUrl(trackId: String): String?

    /** 清掉该曲目记录的转码档位（progressive 直链无服务端会话，仅清本地档位） */
    suspend fun transcodeQuit(trackId: String): Boolean
}
