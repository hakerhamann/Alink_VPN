package io.nekohasekai.sagernet.alink

import android.os.SystemClock
import io.nekohasekai.sagernet.ktx.liveTunnelHttpClient
import io.nekohasekai.sagernet.ui.AlinkProfiles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.CacheControl
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import kotlin.coroutines.resume

internal object LiveTunnelLatency {
    private val request = Request.Builder().url(AlinkProfiles.PROBE_URL)
        .cacheControl(CacheControl.FORCE_NETWORK)
        .header("Connection", "close")
        .build()

    suspend fun sample(onReading: (Int?) -> Unit): Unit = coroutineScope {
        val client = withContext(Dispatchers.IO) { liveTunnelHttpClient() }
        var inFlight = 0
        var next = 0L
        var lastReported = -1L
        while (true) {
            if (inFlight < 3) {
                val sequence = next++
                inFlight++
                launch {
                    try {
                        val reading = client.newCall(request).measure()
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

    private suspend fun Call.measure(): Int? = suspendCancellableCoroutine { continuation ->
        val start = SystemClock.elapsedRealtime()
        continuation.invokeOnCancellation { cancel() }
        enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = continuation.resume(null)

            override fun onResponse(call: Call, response: Response) {
                val elapsed = (SystemClock.elapsedRealtime() - start).toInt().coerceAtLeast(1)
                val result = response.use { if (it.code == 204) elapsed else null }
                continuation.resume(result)
            }
        })
    }
}
