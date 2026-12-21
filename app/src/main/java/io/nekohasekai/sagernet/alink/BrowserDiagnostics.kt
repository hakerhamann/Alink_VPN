package io.nekohasekai.sagernet.alink

import android.os.SystemClock
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.ktx.app
import io.nekohasekai.sagernet.route.BrowserSites
import kotlinx.coroutines.*
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.InetSocketAddress
import java.net.Proxy
import java.util.concurrent.TimeUnit

/** User-initiated control requests only. No cookie store, browser history or direct fallback. */
internal object BrowserDiagnostics {
    suspend fun check(global: Boolean): String = withContext(Dispatchers.IO) {
        if (!DataStore.serviceState.connected || DataStore.mixedInboundDisabled)
            return@withContext app.getString(R.string.check_failed)
        val hosts = if (global) listOf("chatgpt.com", "www.youtube.com", "web.telegram.org")
            else listOf("www.gosuslugi.ru", "www.ozon.ru", "www.kinopoisk.ru")
        val proxy = Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", DataStore.inboundSocksPort))
        val builder = OkHttpClient.Builder().proxy(proxy).callTimeout(10, TimeUnit.SECONDS)
            .followRedirects(false).retryOnConnectionFailure(false)
        if (DataStore.inboundAuth) {
            val auth = okhttp3.Credentials.basic(DataStore.inboundUser, DataStore.inboundPass)
            builder.proxyAuthenticator { _, response ->
                if (response.request.header("Proxy-Authorization") != null) null
                else response.request.newBuilder().header("Proxy-Authorization", auth).build()
            }
        }
        val client = builder.build()
        val rows = hosts.map { host -> async {
            val start = SystemClock.elapsedRealtime()
            val result = try {
                client.newCall(Request.Builder().url("https://$host/").head().build()).execute().use {
                    "${it.protocol} · ${it.code}"
                }
            } catch (e: java.io.IOException) { e.javaClass.simpleName }
            "$host · $result · ${SystemClock.elapsedRealtime() - start} ${app.getString(R.string.ms_short)}"
        } }.awaitAll()
        app.getString(R.string.site_check, BrowserSites.expected(hosts.first()).orEmpty()) + "\n" + rows.joinToString("\n")
    }
}
