package io.nekohasekai.sagernet.alink

import android.os.SystemClock
import io.nekohasekai.sagernet.ktx.liveTunnelHttpClient
import io.nekohasekai.sagernet.ui.AlinkProfiles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.CacheControl
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import kotlin.coroutines.resume

internal object TunnelHealthProbe {
    private val request = Request.Builder().url(AlinkProfiles.PROBE_URL)
        .cacheControl(CacheControl.FORCE_NETWORK)
        .header("Connection", "close")
        .build()

    suspend fun sample(onReading: (Int?) -> Unit) {
        val client = withContext(Dispatchers.IO) { liveTunnelHttpClient() }
        while (true) {
            onReading(client.newCall(request).measureResponse { it == 204 })
            delay(5_000L)
        }
    }
}

internal suspend fun Call.measureResponse(accepted: (Int) -> Boolean): Int? = suspendCancellableCoroutine { continuation ->
    val start = SystemClock.elapsedRealtime()
    continuation.invokeOnCancellation { cancel() }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) = continuation.resume(null)

        override fun onResponse(call: Call, response: Response) {
            val elapsed = (SystemClock.elapsedRealtime() - start).toInt().coerceAtLeast(1)
            val result = response.use { if (accepted(it.code)) elapsed else null }
            continuation.resume(result)
        }
    })
}
