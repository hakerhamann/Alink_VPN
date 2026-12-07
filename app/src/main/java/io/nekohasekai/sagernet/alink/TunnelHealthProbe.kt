package io.nekohasekai.sagernet.alink

import io.nekohasekai.sagernet.ktx.liveTunnelHttpClient
import io.nekohasekai.sagernet.ui.AlinkProfiles
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.CacheControl
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Connection
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import kotlin.coroutines.resume

internal object TunnelHealthProbe {
    private val request = Request.Builder().url(AlinkProfiles.PROBE_URL)
        .cacheControl(CacheControl.FORCE_NETWORK)
        .build()

    suspend fun sample(onReading: (WarmTunnelLatency.Reading) -> Unit) =
        sample(request, ::liveTunnelHttpClient, periodMillis = 1000, onReading = onReading)

    internal suspend fun sample(
        request: Request,
        makeClient: () -> OkHttpClient,
        periodMillis: Long,
        onReading: (WarmTunnelLatency.Reading) -> Unit,
    ) {
        var sampler: WarmTunnelLatency? = null
        var failures = 0
        try {
            while (true) {
                val started = System.nanoTime()
                val reading = try {
                    val current = sampler ?: withContext(Dispatchers.IO) {
                        WarmTunnelLatency(makeClient())
                    }.also { sampler = it }
                    current.measure(request)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    WarmTunnelLatency.Reading(false, null)
                }
                onReading(reading)
                if (reading.reachable) {
                    failures = 0
                } else if (++failures >= 2) {
                    // The bound VPN Network or the local proxy may have changed since this client was built.
                    val stale = sampler
                    sampler = null
                    withContext(Dispatchers.IO) { stale?.close() }
                    failures = 0
                }
                val elapsedMillis = (System.nanoTime() - started) / 1_000_000L
                delay((periodMillis - elapsedMillis).coerceAtLeast(1))
            }
        } finally {
            sampler?.let { stale ->
                withContext(NonCancellable + Dispatchers.IO) { stale.close() }
            }
        }
    }
}

/** Prefer a reused HTTPS connection. A server that closes every socket still has measurable tunneled latency. */
internal class WarmTunnelLatency(client: OkHttpClient) : AutoCloseable {
    data class Reading(val reachable: Boolean, val millis: Int?, val includesSetup: Boolean = false)

    private class Attempt {
        var connection: Connection? = null
    }

    private val client = client.newBuilder().addNetworkInterceptor { chain ->
        chain.request().tag(Attempt::class.java)?.connection = chain.connection()
        chain.proceed(chain.request())
    }.build()
    private var previousConnection: Connection? = null
    private var freshConnections = 0

    suspend fun measure(request: Request): Reading {
        val attempt = Attempt()
        val call = client.newCall(request.newBuilder().tag(Attempt::class.java, attempt).build())
        val millis = call.duration()
        val verifiedConnection = attempt.connection.takeIf { millis != null }
        val reused = verifiedConnection != null && verifiedConnection === previousConnection
        previousConnection = verifiedConnection
        if (millis == null) return Reading(false, null)
        if (reused) {
            freshConnections = 0
            return Reading(true, millis)
        }
        freshConnections = (freshConnections + 1).coerceAtMost(3)
        return if (freshConnections == 3) Reading(true, millis, includesSetup = true) else Reading(true, null)
    }

    override fun close() {
        client.connectionPool.evictAll()
    }

    private suspend fun Call.duration(): Int? = suspendCancellableCoroutine { continuation ->
        val start = System.nanoTime()
        continuation.invokeOnCancellation { cancel() }
        enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = continuation.resume(null)

            override fun onResponse(call: Call, response: Response) {
                val elapsed = ((System.nanoTime() - start) / 1_000_000L).toInt().coerceAtLeast(1)
                val millis = response.use { if (it.code == 204) elapsed else null }
                continuation.resume(millis)
            }
        })
    }
}
