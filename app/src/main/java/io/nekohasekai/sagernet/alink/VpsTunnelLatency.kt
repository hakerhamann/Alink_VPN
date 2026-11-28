package io.nekohasekai.sagernet.alink

import io.nekohasekai.sagernet.database.DataStore
import android.os.SystemClock
import io.nekohasekai.sagernet.ktx.liveTunnelHttpClient
import io.nekohasekai.sagernet.ktx.vpsTunnelHttpClient
import io.nekohasekai.sagernet.ui.AlinkHealth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.CacheControl
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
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

    data class Reading(val millis: Int, val globalRoute: Boolean = false)

    private fun probeRequest(endpoint: HttpUrl): Request.Builder = Request.Builder().url(endpoint)
        .header("Connection", "close").cacheControl(CacheControl.FORCE_NETWORK)

    internal fun matchesExit(body: String, expectedIp: String): Boolean =
        AlinkHealth.ipv4(body, trace = true) == expectedIp

    suspend fun sample(onReading: (Reading?) -> Unit) = coroutineScope {
        val (ip, trace) = withContext(Dispatchers.IO) { DataStore.alinkGlobalIp to DataStore.alinkGlobalProbe }
        val endpoint = endpoint(ip)
        if (endpoint == null) {
            onReading(null)
            return@coroutineScope
        }
        val originClient = withContext(Dispatchers.IO) {
            runCatching { vpsTunnelHttpClient(endpoint.host, SERVICE_NAME) }.getOrNull()
        }
        val origin = probeRequest(endpoint).header("Host", "$SERVICE_NAME:$PORT").head().build()
        val traceRequest = trace.toHttpUrlOrNull()?.takeIf {
            it.isHttps && it.username.isEmpty() && it.password.isEmpty()
        }?.let { probeRequest(it).get().build() }
        val traceClient = if (traceRequest == null) null else withContext(Dispatchers.IO) {
            liveTunnelHttpClient()
        }

        var originAvailable = false
        var originAttempted = originClient == null
        var retryOriginAt = 0L
        var originSequence = 0L
        var lastOrigin = -1L
        var activeOrigin = 0
        var traceBusy = false
        while (true) {
            if (originClient != null && activeOrigin < 3 &&
                (originAvailable || activeOrigin == 0 && SystemClock.elapsedRealtime() >= retryOriginAt)) {
                val sequence = originSequence++
                activeOrigin++
                launch {
                    try {
                        val millis = originClient.newCall(origin).measureResponse { it.code in 200..599 }
                        if (sequence > lastOrigin) {
                            lastOrigin = sequence
                            originAttempted = true
                            originAvailable = millis != null
                            retryOriginAt = SystemClock.elapsedRealtime() + 15_000L
                            if (millis != null) onReading(Reading(millis))
                        }
                    } finally {
                        activeOrigin--
                    }
                }
            }
            if (originAttempted && !originAvailable && !traceBusy && traceClient != null && traceRequest != null) {
                traceBusy = true
                launch {
                    try {
                        val millis = traceClient.newCall(traceRequest).measureResponse { response ->
                            if (!response.isSuccessful) false else {
                                val body = response.peekBody(4097)
                                body.contentLength() <= 4096 && matchesExit(body.string(), ip)
                            }
                        }
                        if (!originAvailable) onReading(millis?.let { Reading(it, globalRoute = true) })
                    } finally {
                        traceBusy = false
                    }
                }
            } else if (!originAvailable && traceClient == null) {
                onReading(null)
            }
            delay(1_000L)
        }
    }
}
