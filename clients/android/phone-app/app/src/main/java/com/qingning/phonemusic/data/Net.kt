package com.qingning.phonemusic.data

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

/**
 * 共享的媒体 / 封面 HTTP 客户端（播放器 OkHttpDataSource、Coil 封面、AudioCache 下载共用）。
 * 服务端可能用自签证书，因此这里信任全部证书，且**只用于用户自己填写的地址**。
 *
 * 拦截器做两件事：
 *  1. 媒体地址改写：Track 里的 streamUri / coverUri / 转码地址用虚拟域名 [MEDIA_HOST]，
 *     请求时改写到 [LibraryRepository.mediaBase]（选路当前端点）—— 选路切换后 Track 里的地址无需重建；
 *  2. 鉴权：补 `Authorization: Bearer <token>`。
 *
 * 选路探测与 API 请求不经过这里（由 qn-client 的 QnHttp 负责，探测不带任何凭证）。
 */
object Net {

    /** 媒体虚拟域名（与 qn-client 约定一致） */
    const val MEDIA_HOST: String = com.qingning.eco.client.MEDIA_HOST

    private val trustAll: Pair<javax.net.ssl.SSLSocketFactory, X509TrustManager> by lazy {
        val tm = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }
        val ctx = SSLContext.getInstance("TLS")
        ctx.init(null, arrayOf<TrustManager>(tm), SecureRandom())
        ctx.socketFactory to tm
    }

    val insecureClient: OkHttpClient by lazy {
        val (factory, tm) = trustAll
        OkHttpClient.Builder()
            .sslSocketFactory(factory, tm)
            .hostnameVerifier { _, _ -> true }
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .addInterceptor { chain ->
                var req = chain.request()
                // 媒体虚拟域名 → 当前选中的服务端端点
                if (req.url.host == MEDIA_HOST) {
                    val base = LibraryRepository.mediaBase.trim().trimEnd('/')
                    if (base.isNotBlank()) {
                        val q = req.url.encodedQuery?.let { "?$it" } ?: ""
                        val real = (base + req.url.encodedPath + q).toHttpUrlOrNull()
                        if (real != null) req = req.newBuilder().url(real).build()
                    }
                }
                val t = LibraryRepository.authToken
                if (!t.isNullOrBlank()) {
                    req = req.newBuilder().header("Authorization", "Bearer $t").build()
                }
                chain.proceed(req)
            }
            .build()
    }
}
