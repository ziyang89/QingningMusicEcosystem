package com.qingning.eco.client

import kotlinx.serialization.Serializable
import java.util.UUID

/**
 * 会话记录（登录态与端点列表）。**密码永不落盘**。
 * Android 侧实现用 SharedPreferences / DataStore（见各端 `PrefsSessionStore`）；单测用 [InMemorySessionStore]。
 */
@Serializable
data class SessionRecord(
    val host: String = "",
    val username: String = "",
    val token: String? = null,
    val serverId: String = "",
    val serverName: String = "",
    val endpoints: List<Endpoint> = emptyList(),
    /** 上次选中的端点（下次启动先按它连，再由选路择优） */
    val currentUrl: String = "",
)

interface SessionStore {
    fun load(): SessionRecord?
    fun save(record: SessionRecord)
    fun clearToken()
    fun deviceId(): String
}

class InMemorySessionStore(initial: SessionRecord? = null) : SessionStore {
    private var record: SessionRecord? = initial
    private var device: String = UUID.randomUUID().toString().replace("-", "")

    override fun load(): SessionRecord? = record

    override fun save(record: SessionRecord) {
        this.record = record
    }

    override fun clearToken() {
        record = record?.copy(token = null)
    }

    override fun deviceId(): String = device
}
