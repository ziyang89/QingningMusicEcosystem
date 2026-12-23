package com.qingning.tvmusic.data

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
 * 旧版（1.8.0 早期原型）把会话存在 "fncar" 表里，首次启动由 [migrateFromLegacy] 把青柠会话搬过来；
 * 旧表里的飞牛会话（backend=fn）已不再支持，直接忽略。
 */
class PrefsSessionStore(context: Context) : SessionStore {

    private val app: Context = context.applicationContext
    private val prefs: SharedPreferences = app.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    override fun load(): SessionRecord? {
        // 1.8.0 早期版本会话表带 backend 字段（"fn"/"qn"）：飞牛后端已移除，读到 fn 记录直接丢弃
        val legacyBackend = prefs.getString(K_LEGACY_BACKEND, null)
        if (legacyBackend != null) {
            if (legacyBackend != "qn") {
                prefs.edit().clear().apply()
                return null
            }
            prefs.edit().remove(K_LEGACY_BACKEND).apply()
        }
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
            .remove(K_LEGACY_BACKEND)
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

    /**
     * 旧版把 backend/host/user/token/serverId/endpoints/serverName 存在 "fncar" 表里：
     * 新表为空时，仅把青柠服务端会话（backend=qn）一次性搬过来，老用户升级后免重登。
     */
    fun migrateFromLegacy() {
        if (!prefs.getString(K_HOST, "").isNullOrBlank()) return
        val old = app.getSharedPreferences(LEGACY_PREF, Context.MODE_PRIVATE)
        val backend = old.getString("backend", null) ?: return
        if (backend != "qn") return
        val host = old.getString("host", "").orEmpty()
        val token = old.getString("token", "").orEmpty()
        if (host.isBlank() || token.isBlank()) return
        val legacyEndpoints = old.getString("endpoints", "").orEmpty()
        val endpointsOk = legacyEndpoints.isNotBlank() && runCatching {
            QnStoreJson.decodeFromString(ListSerializer(Endpoint.serializer()), legacyEndpoints)
        }.isSuccess
        prefs.edit()
            .putString(K_HOST, host)
            .putString(K_USER, old.getString("user", "").orEmpty())
            .putString(K_TOKEN, token)
            .putString(K_SERVER_ID, old.getString("serverId", "").orEmpty())
            .putString(K_SERVER_NAME, old.getString("serverName", "").orEmpty())
            .putString(K_ENDPOINTS, if (endpointsOk) legacyEndpoints else "[]")
            .putString(K_CURRENT, host)
            .apply()
        old.getString("deviceId", null)?.takeIf { it.isNotBlank() }?.let {
            prefs.edit().putString(K_DEVICE, it).apply()
        }
    }

    private companion object {
        const val PREF = "qn_session"
        const val LEGACY_PREF = "fncar"
        const val K_LEGACY_BACKEND = "backend"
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
