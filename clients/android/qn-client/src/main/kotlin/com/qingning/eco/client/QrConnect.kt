package com.qingning.eco.client

import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder

/**
 * 扫码连接（网页端「设置 → 连接手机」展示的二维码 ↔ 手机端「扫码连接」）：
 * - 二维码内容：`qingning://connect?url=<百分号编码的服务器地址>&name=<百分号编码的服务端名称>`（纯 ASCII）
 * - 解析时同时兼容直接是地址的二维码：`http(s)://host:port` 或 `host:port`（自动补 `http://`，默认端口交给 [QnBackend.candidateBase]）
 * 二维码里只有服务器地址与显示名，不含账号、密码或任何令牌。
 */
data class QrConnectInfo(val url: String, val name: String = "")

object QrConnect {

    const val SCHEME: String = "qingning://connect"

    /** 生成二维码内容；地址非法时返回空串 */
    fun encode(url: String, name: String = ""): String {
        val clean = normalizeUrl(url) ?: return ""
        val sb = StringBuilder(SCHEME).append("?url=").append(enc(clean))
        if (name.isNotBlank()) sb.append("&name=").append(enc(name.trim()))
        return sb.toString()
    }

    /** 解析扫码结果；不是青柠音乐的连接信息时返回 null */
    fun parse(raw: String): QrConnectInfo? {
        val s = raw.trim()
        if (s.isEmpty() || s.length > 2048) return null
        val lower = s.lowercase()
        if (lower.startsWith("qingning://") || lower.startsWith("qn://")) {
            val q = s.substringAfter('?', "")
            if (q.isEmpty()) return null
            val params = HashMap<String, String>()
            q.substringBefore('#').split('&').forEach { kv ->
                val i = kv.indexOf('=')
                if (i > 0) params[dec(kv.substring(0, i))] = dec(kv.substring(i + 1))
            }
            val url = normalizeUrl(params["url"].orEmpty()) ?: return null
            val name = (params["name"] ?: "").trim().take(64)
            return QrConnectInfo(url, name)
        }
        val url = normalizeUrl(s) ?: return null
        return QrConnectInfo(url, "")
    }

    /** 规范化服务器地址：只保留 `scheme://host[:port]`（去掉路径/参数/末尾斜杠）；无协议补 `http://`；非法返回 null */
    fun normalizeUrl(input: String): String? {
        var s = input.trim()
        if (s.isEmpty() || s.length > 512) return null
        if (!s.contains("://")) s = "http://$s"
        val uri = runCatching { URI(s) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase() ?: return null
        if (scheme != "http" && scheme != "https") return null
        if (uri.rawUserInfo != null) return null
        val host = uri.host?.lowercase() ?: return null
        if (host.isEmpty()) return null
        val isV6 = host.startsWith("[") && host.endsWith("]")
        val isV4 = !isV6 && V4_RE.matches(host) && host.split('.').all { (it.toIntOrNull() ?: 256) in 0..255 }
        val isDomain = !isV6 && !isV4 && host.contains('.') && DOMAIN_RE.matches(host)
        if (!isV6 && !isV4 && !isDomain) return null
        val port = uri.port
        if (port > 65535) return null
        return buildString {
            append(scheme).append("://").append(host)
            if (port in 1..65535) append(':').append(port)
        }
    }

    private val V4_RE = Regex("""\d{1,3}(\.\d{1,3}){3}""")
    private val DOMAIN_RE = Regex("""[a-z0-9]([a-z0-9-]*[a-z0-9])?(\.[a-z0-9]([a-z0-9-]*[a-z0-9])?)+""")

    private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    private fun dec(s: String): String = runCatching { URLDecoder.decode(s, "UTF-8") }.getOrDefault(s)
}
