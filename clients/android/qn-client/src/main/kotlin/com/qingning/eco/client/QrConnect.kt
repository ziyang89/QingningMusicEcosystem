package com.qingning.eco.client

/**
 * 扫码登录（服务端 0.3.12）：未登录端（网页 / TV / 桌面端）展示的登录二维码 ↔ 手机端「我的 → 扫一扫」。
 *
 * - 二维码内容：`qingning://login?code=<32 位十六进制登录码>`（纯 ASCII，不含账号、密码或令牌）
 * - 登录码由服务端一次性生成、默认 120 秒内有效、用一次即废；手机端确认后服务端给发起端签发会话 token
 * - 只认 `qingning://login`；旧的地址码 `qingning://connect` 与其他任意二维码一律拒绝（返回 null）
 */
object QrLoginCode {

    const val SCHEME: String = "qingning://login"

    /** 生成二维码内容（文档 / 测试用）；登录码非法返回空串 */
    fun encode(code: String): String {
        val c = normalize(code) ?: return ""
        return "$SCHEME?code=$c"
    }

    /** 解析扫码结果得到登录码；不是青柠音乐登录二维码时返回 null */
    fun parse(raw: String): String? {
        val s = raw.trim()
        if (s.isEmpty() || s.length > 512) return null
        if (!s.lowercase().startsWith("qingning://")) return null
        val rest = s.substring("qingning://".length)
        val host = rest.substringBefore('?').substringBefore('#').trimEnd('/').lowercase()
        if (host != "login") return null
        val q = rest.substringAfter('?', "")
        if (q.isEmpty()) return null
        for (kv in q.substringBefore('#').split('&')) {
            val i = kv.indexOf('=')
            if (i <= 0) continue
            if (kv.substring(0, i).trim().lowercase() == "code") return normalize(kv.substring(i + 1))
        }
        return null
    }

    /** 登录码格式：32 位小写十六进制（服务端 128 bit 随机，统一转小写） */
    fun normalize(code: String): String? {
        val c = code.trim().lowercase()
        if (c.length != 32) return null
        for (ch in c) if (ch !in '0'..'9' && ch !in 'a'..'f') return null
        return c
    }
}
