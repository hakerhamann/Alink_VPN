package io.nekohasekai.sagernet.alink

import io.nekohasekai.sagernet.ktx.liveTunnelHttpClient
import io.nekohasekai.sagernet.ui.AlinkProfiles
import kotlinx.coroutines.Dispatchers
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

    suspend fun sample(onReading: (WarmTunnelLatency.Reading) -> Unit) {
        val sampler = withContext(Dispatchers.IO) { WarmTunnelLatency(liveTunnelHttpClient()) }
        try {
            while (true) {
                val started = System.nanoTime()
                onReading(sampler.measure(request))
                val elapsedMillis = (System.nanoTime() - started) / 1_000_000L
                delay((1_000L - elapsedMillis).coerceAtLeast(1))
            }
        } finally {
            sampler.close()
        }
    }
}

/** A successful request on a new connection verifies the tunnel and warms the next measurement. */
internal class WarmTunnelLatency(client: OkHttpClient) : AutoCloseable {
    data class Reading(val reachable: Boolean, val millis: Int?)

    private class Attempt {
        var connection: Connection? = null
    }

    private val client = client.newBuilder().addNetworkInterceptor { chain ->
        chain.request().tag(Attempt::class.java)?.connection = chain.connection()
        chain.proceed(chain.request())
    }.build()
    private var previousConnection: Connection? = null

    suspend fun measure(request: Request): Reading {
        val attempt = Attempt()
        val call = client.newCall(request.newBuilder().tag(Attempt::class.java, attempt).build())
        val millis = call.duration()
        val verifiedConnection = attempt.connection.takeIf { millis != null }
        val reused = verifiedConnection != null && verifiedConnection === previousConnection
        previousConnection = verifiedConnection
        return Reading(millis != null, millis.takeIf { reused })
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
