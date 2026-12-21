package com.qingning.eco.client

/**
 * 音乐服务端后端抽象（双后端：青柠音乐服务端 [QnBackend] / 飞牛 NAS [FnBackend]）。
 *
 * 上层（曲库仓库 / 播放器 / ViewModel / Compose 界面）只面向本接口：
 *  - [QnBackend]：青柠音乐服务端 `/api/v1`，端口 58300，Bearer token，progressive 转码，自动选路；
 *  - [FnBackend]：飞牛 NAS 自带 trim_music（`/music/api/v1`，端口 5667，Cookie music-token，HLS 转码）。
 *
 * 媒体地址约定：青柠的 `streamUri / coverUri / transcodePlayUrl` 使用虚拟媒体域名 [MEDIA_HOST]，
 * 请求时由 [QnHttp.api] 拦截器改写到当前选中端点——选路切换后 Track 里的地址无需重建。
 */
interface MusicBackend {
    /** 后端标识："qn"（青柠音乐服务端）/ "fn"（飞牛 NAS） */
    val id: String

    /** 展示名（连接页 / 设置页 / 首页提示用） */
    val label: String

    /** 当前服务端基地址（含协议与端口，无尾斜杠） */
    val host: String

    val isReady: Boolean

    /** 媒体地址是否为 HLS（飞牛 m3u8；青柠是 progressive 直链） */
    val transcodeHls: Boolean

    /** 恢复会话：配置基地址与 token（token 可为 null） */
    fun configure(host: String, token: String?)

    /** 清掉登录态（保留 host） */
    fun clearToken()

    /** 把用户输入整理成规范基地址（补协议 / 默认端口） */
    fun normalizeHost(input: String): String

    /** 登录并返回 token；失败抛 [QnException]（消息可直接展示给用户） */
    suspend fun login(user: String, password: String, deviceId: String): String

    suspend fun tracks(page: Int = 1, size: Int = 500): List<Track>

    /** 搜索（青柠服务端：中文子串 / 拼音全拼 / 首字母；飞牛：客户端本地过滤兜底） */
    suspend fun search(query: String, type: String = "all", page: Int = 1, size: Int = 50): SearchResult

    /** 歌词原文（LRC）；没有返回 null */
    suspend fun lyric(trackId: String): String?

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
     * 准备服务端转码：飞牛是「建 HLS 任务」，青柠是「记住档位」（progressive 无状态直链）。
     * 成功返回可播放地址，失败返回 null。
     */
    suspend fun prepareTranscode(trackId: String, codec: String, bitrate: Int): String?

    /** 当前这首曲目的转码播放地址（播放器重建媒体源时用）；未准备过返回 null */
    fun transcodePlayUrl(trackId: String): String?

    suspend fun transcodeHeartbeat(trackId: String): Boolean

    suspend fun transcodeQuit(trackId: String): Boolean
}
