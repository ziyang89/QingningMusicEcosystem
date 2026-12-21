package com.qingning.eco.client

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException

/**
 * UDP 局域网发现（docs/NETWORK.md §1）：
 * 向 `255.255.255.255:58309` 广播 `QN_DISCOVER_V1`，收集约 0.9 秒内的单播应答，
 * 按 `serverId` 过滤后返回应答里的全部端点。
 * 部分企业 Wi-Fi / AP 隔离网络不通广播——失败时返回空列表，不影响其它候选来源。
 */
object UdpDiscovery {

    const val PORT: Int = 58309
    const val MAGIC: String = "QN_DISCOVER_V1"

    suspend fun discover(
        expectServerId: String = "",
        port: Int = PORT,
        timeoutMs: Long = 900,
    ): List<Endpoint> = withContext(Dispatchers.IO) {
        val found = LinkedHashMap<String, Endpoint>()
        runCatching {
            DatagramSocket().use { sock ->
                sock.broadcast = true
                sock.soTimeout = 250
                val msg = MAGIC.toByteArray(Charsets.UTF_8)
                sock.send(DatagramPacket(msg, msg.size, InetAddress.getByName("255.255.255.255"), port))
                val deadline = System.currentTimeMillis() + timeoutMs
                val buf = ByteArray(2048)
                while (System.currentTimeMillis() < deadline) {
                    val pkt = DatagramPacket(buf, buf.size)
                    try {
                        sock.receive(pkt)
                    } catch (e: SocketTimeoutException) {
                        continue
                    }
                    val text = String(pkt.data, pkt.offset, pkt.length, Charsets.UTF_8)
                    val j: JsonObject = parseObjectOrNull(text) ?: continue
                    val sid = j.str("serverId")
                    if (expectServerId.isNotBlank() && sid.isNotBlank() && sid != expectServerId) continue
                    parseEndpoints(j["endpoints"]).forEach { ep ->
                        if (!found.containsKey(ep.url)) found[ep.url] = ep
                    }
                }
            }
        }
        found.values.toList()
    }
}
