package com.qingning.tvmusic.data

import com.qingning.eco.client.MEDIA_HOST
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

/**
 * 共享的 HTTP 客户端。NAS 普遍使用自签证书，因此这里信任全部证书，
 * 且**只用于用户自己填写的局域网地址**（界面不提供公网跳转）。
 * 播放、封面、列表共用同一个 client，避免三处各写一份信任逻辑。
 */
object Net {

    val insecureClient: OkHttpClient by lazy {
        val tm = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }
        val ctx = SSLContext.getInstance("TLS")
        ctx.init(null, arrayOf<TrustManager>(tm), SecureRandom())

        OkHttpClient.Builder()
            .sslSocketFactory(ctx.socketFactory, tm)
            .hostnameVerifier { _, _ -> true }
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            // 音频流与封面拿不到 API 的 Cookie，这里统一补上
            .addInterceptor { chain ->
                var req = chain.request()
                if (req.url.host == MEDIA_HOST) {
                    val base = Auth.mediaBase.trimEnd('/')
                    if (base.isNotBlank()) {
                        val query = req.url.encodedQuery?.let { "?$it" }.orEmpty()
                        (base + req.url.encodedPath + query).toHttpUrlOrNull()?.let { req = req.newBuilder().url(it).build() }
                    }
                }
                Auth.token?.takeIf { it.isNotBlank() }?.let {
                    req = req.newBuilder().header("Authorization", "Bearer $it").build()
                }
                chain.proceed(req)
            }
            .build()
    }
}
