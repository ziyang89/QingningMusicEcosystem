package com.qingning.eco.client

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull

/** 轻量 JSON 读取助手（kotlinx.serialization，无 Android / org.json 依赖） */
internal val QnJson: Json = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
    explicitNulls = false
    isLenient = true
}

internal fun parseObjectOrNull(text: String?): JsonObject? {
    if (text.isNullOrBlank()) return null
    return runCatching { QnJson.parseToJsonElement(text).jsonObject }.getOrNull()
}

internal fun JsonObject.str(key: String): String {
    val v: JsonElement = this[key] ?: return ""
    if (v is JsonNull) return ""
    return (v as? JsonPrimitive)?.content ?: ""
}

/** 字符串字段；空白或字面量 "null" 视为空串（服务端 JSON 里 null 用 optString 会得到 "null"） */
internal fun JsonObject.strNonBlank(key: String): String {
    val s = str(key).trim()
    return if (s.isEmpty() || s.equals("null", ignoreCase = true)) "" else s
}

internal fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull

internal fun JsonObject.long(key: String): Long? = (this[key] as? JsonPrimitive)?.longOrNull

internal fun JsonObject.bool(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull

internal fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject

internal fun JsonObject.arr(key: String): JsonArray? = this[key] as? JsonArray

/** 解析服务端端点数组 `[{ id, kind, url, label }]` */
internal fun parseEndpoints(el: JsonElement?): List<Endpoint> {
    val arr = el as? JsonArray ?: return emptyList()
    val out = ArrayList<Endpoint>(arr.size)
    for (item in arr) {
        val o = item as? JsonObject ?: continue
        val url = o.str("url").trim().trimEnd('/')
        if (url.isEmpty()) continue
        val kind = o.str("kind").ifBlank { "wan" }
        out.add(Endpoint(id = o.str("id").ifBlank { url }, kind = kind, url = url, label = o.str("label")))
    }
    return out
}

/** 解析 `/api/v1/network` 的 data（或 UDP 发现应答） */
internal fun parseServerInfo(o: JsonObject): ServerInfo = ServerInfo(
    serverId = o.str("serverId"),
    name = o.str("name"),
    version = o.str("version"),
    protocol = o.int("protocol") ?: 1,
    tls = o.bool("tls") ?: false,
    port = o.int("port") ?: 58300,
    discoverPort = o.int("discoverPort") ?: 0,
    endpoints = parseEndpoints(o["endpoints"]),
    ping = o.str("ping").ifBlank { "/api/v1/ping" },
    features = (o["features"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content } ?: emptyList(),
)
