package io.nekohasekai.sagernet.alink

import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.ktx.vpsTunnelHttpClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.CacheControl
import okhttp3.HttpUrl
import okhttp3.Request

internal object VpsTunnelLatency {
    private const val SERVICE_NAME = "hamannhaker.ru"
    private const val PORT = 2096

    internal fun endpoint(ip: String): HttpUrl? {
        val octets = ip.split('.')
        if (octets.size != 4 || octets.any { part ->
                part.isEmpty() || part.length > 3 || part.any { it !in '0'..'9' } ||
                    part.toInt() !in 0..255 || (part.length > 1 && part.startsWith('0'))
            }) return null
        return HttpUrl.Builder().scheme("https").host(ip).port(PORT).build()
    }

    suspend fun sample(onReading: (Int?) -> Unit) = coroutineScope {
        val endpoint = withContext(Dispatchers.IO) { endpoint(DataStore.alinkGlobalIp) }
        if (endpoint == null) {
            onReading(null)
            return@coroutineScope
        }
        val client = withContext(Dispatchers.IO) { vpsTunnelHttpClient(endpoint.host, SERVICE_NAME) }
        val request = Request.Builder().url(endpoint)
            .header("Host", "$SERVICE_NAME:$PORT")
            .header("Connection", "close")
            .cacheControl(CacheControl.FORCE_NETWORK)
            .head().build()
        var inFlight = 0
        var next = 0L
        var lastReported = -1L
        while (true) {
            if (inFlight < 3) {
                val sequence = next++
                inFlight++
                launch {
                    try {
                        val reading = client.newCall(request).measureResponse { it in 200..599 }
                        if (sequence > lastReported) {
                            lastReported = sequence
                            onReading(reading)
                        }
                    } finally {
                        inFlight--
                    }
                }
            }
            delay(1_000L)
        }
    }
}
