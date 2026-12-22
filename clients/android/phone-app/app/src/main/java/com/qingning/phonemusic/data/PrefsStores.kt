package com.qingning.phonemusic.data

import android.content.Context
import android.content.SharedPreferences
import com.qingning.eco.client.CachedEndpoint
import com.qingning.eco.client.Endpoint
import com.qingning.eco.client.EndpointStore
import com.qingning.eco.client.SessionRecord
import com.qingning.eco.client.SessionStore
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.util.UUID

/** qn-client 模型持久化用的 JSON 配置（字段有默认值，旧数据缺字段也能解） */
internal val QnStoreJson: Json = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
    explicitNulls = false
    isLenient = true
}

/**
 * 会话存储（SharedPreferences 实现）：登录态与端点列表，**密码永不落盘**。
 *
 * 旧版（1.0.3 及以前）的会话存在 "fncar" 表里，是飞牛 NAS 的会话（Cookie 鉴权、5667 端口），
 * 与青柠音乐服务端不通用，因此不做迁移：首次启动直接从连接页登录青柠服务端。
 */
class PrefsSessionStore(context: Context) : SessionStore {

    private val app: Context = context.applicationContext
    private val prefs: SharedPreferences = app.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    override fun load(): SessionRecord? {
        val host = prefs.getString(K_HOST, "").orEmpty()
        if (host.isBlank()) return null
        val endpoints = runCatching {
            QnStoreJson.decodeFromString(ListSerializer(Endpoint.serializer()), prefs.getString(K_ENDPOINTS, "").orEmpty())
        }.getOrDefault(emptyList())
        return SessionRecord(
            host = host,
            username = prefs.getString(K_USER, "").orEmpty(),
            token = prefs.getString(K_TOKEN, "")?.takeIf { it.isNotBlank() },
            serverId = prefs.getString(K_SERVER_ID, "").orEmpty(),
            serverName = prefs.getString(K_SERVER_NAME, "").orEmpty(),
            endpoints = endpoints,
            currentUrl = prefs.getString(K_CURRENT, "").orEmpty(),
        )
    }

    override fun save(record: SessionRecord) {
        prefs.edit()
            .putString(K_HOST, record.host)
            .putString(K_USER, record.username)
            .putString(K_TOKEN, record.token.orEmpty())
            .putString(K_SERVER_ID, record.serverId)
            .putString(K_SERVER_NAME, record.serverName)
            .putString(K_ENDPOINTS, QnStoreJson.encodeToString(ListSerializer(Endpoint.serializer()), record.endpoints))
            .putString(K_CURRENT, record.currentUrl)
            .apply()
    }

    override fun clearToken() {
        prefs.edit().putString(K_TOKEN, "").apply()
    }

    override fun deviceId(): String {
        prefs.getString(K_DEVICE, null)?.takeIf { it.isNotBlank() }?.let { return it }
        val id = UUID.randomUUID().toString().replace("-", "")
        prefs.edit().putString(K_DEVICE, id).apply()
        return id
    }

    private companion object {
        const val PREF = "qn_session"
        const val K_HOST = "host"
        const val K_USER = "user"
        const val K_TOKEN = "token"
        const val K_SERVER_ID = "serverId"
        const val K_SERVER_NAME = "serverName"
        const val K_ENDPOINTS = "endpoints"
        const val K_CURRENT = "currentUrl"
        const val K_DEVICE = "deviceId"
    }
}

/** 端点缓存存储（按 serverId 分键，docs/NETWORK.md §2.9）：连续失败 / 过期剔除由 [com.qingning.eco.client.QnRouter] 负责 */
class PrefsEndpointStore(context: Context) : EndpointStore {

    private val prefs: SharedPreferences = context.applicationContext.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    override fun load(serverId: String): List<CachedEndpoint> {
        if (serverId.isBlank()) return emptyList()
        val text = prefs.getString(key(serverId), null) ?: return emptyList()
        return runCatching {
            QnStoreJson.decodeFromString(ListSerializer(CachedEndpoint.serializer()), text)
        }.getOrDefault(emptyList())
    }

    override fun save(serverId: String, entries: List<CachedEndpoint>) {
        if (serverId.isBlank()) return
        val text = QnStoreJson.encodeToString(ListSerializer(CachedEndpoint.serializer()), entries)
        prefs.edit().putString(key(serverId), text).apply()
    }

    private fun key(serverId: String) = "ep:$serverId"

    private companion object {
        const val PREF = "qn_endpoints"
    }
}
