package com.qingning.eco.client

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

/** 青柠媒体虚拟域名：Track 的 streamUri / coverUri 统一用这个主机，请求时由拦截器改写到当前选中的端点 */
const val MEDIA_HOST: String = "qn-media.qingning.local"

/**
 * 鉴权状态（由 [QnBackend] 持有）：
 *  - [token]：登录后的 Bearer token；为空时不加 Authorization 头
 *  - [mediaBase]：当前选中的服务端端点，虚拟媒体域名改写目标（选路切换后无需重建 Track）
 */
class AuthState {
    @Volatile
    var token: String? = null

    @Volatile
    var mediaBase: String = ""
}

/**
 * 共享 HTTP 客户端：
 *  - [raw]：信任全部证书（NAS / 自签 HTTPS 场景），**不带任何凭证**，用于选路探测 / 健康检查 / 登录前请求；
 *  - [api]：在 raw 基础上加拦截器——虚拟媒体域名 → 当前端点，附带 `Authorization: Bearer <token>`。
 *
 * 只用于用户自己填写的地址（与 docs/NETWORK.md 的「仅信任用户输入的地址」约定一致）。
 */
object QnHttp {

    private val trustAll: Pair<SSLSocketFactory, X509TrustManager> by lazy {
        val tm = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }
        val ctx = SSLContext.getInstance("TLS")
        ctx.init(null, arrayOf<TrustManager>(tm), SecureRandom())
        ctx.socketFactory to tm
    }

    private val sharedRaw: OkHttpClient by lazy {
        val (factory, tm) = trustAll
        OkHttpClient.Builder()
            .sslSocketFactory(factory, tm)
            .hostnameVerifier { _, _ -> true }
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }

    fun raw(): OkHttpClient = sharedRaw

    /** 带鉴权与媒体域名改写的客户端（每个 AuthState 一个实例） */
    fun api(auth: AuthState, base: OkHttpClient = sharedRaw): OkHttpClient =
        base.newBuilder()
            .addInterceptor { chain ->
                var req = chain.request()
                if (req.url.host == MEDIA_HOST) {
                    val baseUrl = auth.mediaBase.trim().trimEnd('/')
                    if (baseUrl.isNotEmpty()) {
                        val query = req.url.encodedQuery?.let { "?$it" } ?: ""
                        val real = (baseUrl + req.url.encodedPath + query).toHttpUrlOrNull()
                        if (real != null) req = req.newBuilder().url(real).build()
                    }
                }
                val t = auth.token
                if (!t.isNullOrBlank()) {
                    req = req.newBuilder().header("Authorization", "Bearer $t").build()
                }
                chain.proceed(req)
            }
            .build()

    /** 相对媒体路径 → 虚拟域名绝对地址（真实端点由 [api] 拦截器改写） */
    fun mediaUrl(path: String): String {
        val p = if (path.startsWith("http://") || path.startsWith("https://")) {
            val after = path.substringAfter("://")
            val idx = after.indexOf('/')
            if (idx >= 0) after.substring(idx) else "/"
        } else {
            path
        }
        return "http://$MEDIA_HOST" + (if (p.startsWith("/")) p else "/$p")
    }
}
