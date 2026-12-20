package io.nekohasekai.sagernet.bg.proto

import io.nekohasekai.sagernet.outbound.config.LocalPorts
import io.nekohasekai.sagernet.outbound.config.PortLease
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.Proxy
import java.util.concurrent.TimeUnit

/** The core's tracker is queried inside :bg. Its loopback credential never crosses Binder. */
internal class ConnectionJournalFeed(ports: PortLease) {
    val port = LocalPorts.reserve(1, "127.0.0.1", ports).single().also { require(it > 0) }
    val secret: String = LocalPorts.randomAuth(48)
    private val client = OkHttpClient.Builder().proxy(Proxy.NO_PROXY)
        .callTimeout(1200, TimeUnit.MILLISECONDS).followRedirects(false).retryOnConnectionFailure(false).build()
    private val request = Request.Builder().url("http://127.0.0.1:$port/connections")
        .header("Authorization", "Bearer $secret").build()

    private fun connections(): JSONArray? = runCatching {
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return null
            val source = response.body?.source() ?: return null
            if (source.request(2 * 1024 * 1024L)) return null
            JSONObject(source.readUtf8()).getJSONArray("connections")
        }
    }.getOrNull()

    fun sample(traffic: AppTraffic) {
        connections()?.let(traffic::sample)
    }

    fun snapshot(): String? = connections()?.let { connections ->
        val count = connections.length()
        val recent = (0 until count).mapNotNull(connections::optJSONObject)
            .sortedByDescending { it.optString("start") }.take(60)
        val output = JSONArray()
        for (connection in recent) {
            val meta = connection.optJSONObject("metadata") ?: continue
            val row = JSONObject()
            for (key in listOf("host", "destinationIP", "destinationPort", "sourceIP", "sourcePort", "network", "type", "processPath")) {
                row.put(key, meta.optString(key).take(255))
            }
            for (key in listOf("id", "rule", "start")) row.put(key, connection.optString(key).take(255))
            row.put("tx", connection.optLong("upload"))
            row.put("rx", connection.optLong("download"))
            val chain = connection.optJSONArray("chains")
            row.put("route", (0 until minOf(chain?.length() ?: 0, 8))
                .joinToString(" → ") { chain!!.optString(it).take(64) })
            output.put(row)
        }
        JSONObject().put("count", count).put("rows", output).toString()
    }
}
