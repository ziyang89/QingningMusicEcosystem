package com.qingning.tvmusic.data

/** 当前会话 token，供播放器/封面等非 API 通道附加 Cookie */
object Auth {
    @Volatile
    var token: String? = null
        private set

    @Volatile
    var mediaBase: String = ""
        private set

    fun configure(host: String, token: String?) {
        mediaBase = host.trimEnd('/')
        this.token = token
    }
}
