package com.qingning.eco.client

/**
 * 曲库分页拉取（Android 五端共用）。
 *
 * 约定：
 * - [first] 是调用方已经成功拿到的首页；后续从第 2 页开始拉。
 * - 只有服务端**成功返回空列表**才算分页结束，不设固定页数上限（原实现 40 页 = 2 万首即静默截断）。
 * - 任意一页请求失败会把异常原样抛给调用方；调用方不得用不完整结果覆盖旧曲库或写入快照。
 * - 如果某一页没有任何新曲目（服务端异常地重复返回同一页），同样抛错中止，避免死循环或静默截断。
 */
suspend fun <T> loadAllTrackPages(
    first: List<T>,
    idOf: (T) -> String,
    pageSize: Int = 500,
    fetch: suspend (page: Int, size: Int) -> List<T>,
    onProgress: (List<T>) -> Unit = {},
): List<T> {
    if (first.isEmpty()) return emptyList()
    val acc = ArrayList<T>(first.size + pageSize)
    val seen = HashSet<String>(first.size * 2)
    for (item in first) {
        if (seen.add(idOf(item))) acc.add(item)
    }
    var page = 2
    while (true) {
        val chunk = fetch(page, pageSize)
        if (chunk.isEmpty()) return acc.toList()
        var added = 0
        for (item in chunk) {
            if (seen.add(idOf(item))) {
                acc.add(item)
                added++
            }
        }
        if (added == 0) {
            throw QnException(ErrorKind.Unknown, 0, 0, "曲库分页未前进，已保留原曲库")
        }
        onProgress(acc.toList())
        page++
    }
}
