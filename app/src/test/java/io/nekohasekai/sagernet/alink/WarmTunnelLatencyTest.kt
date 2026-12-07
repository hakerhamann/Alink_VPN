package io.nekohasekai.sagernet.alink

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

class WarmTunnelLatencyTest {
    @Test
    fun measuresOnlyReusedConnectionsAndWarmsAReplacement() = runBlocking {
        val ports = CopyOnWriteArrayList<Int>()
        val server = ServerSocket().apply {
            bind(InetSocketAddress("127.0.0.1", 0))
            soTimeout = 5_000
        }
        val responder = thread(isDaemon = true) {
            while (ports.size < 5) {
                val socket = try {
                    server.accept()
                } catch (_: java.io.IOException) {
                    break
                }
                socket.use {
                    it.soTimeout = 5_000
                    val reader = it.getInputStream().bufferedReader(Charsets.US_ASCII)
                    val out = it.getOutputStream()
                    while (ports.size < 5) {
                        val line = reader.readLine() ?: break
                        while (!reader.readLine().isNullOrEmpty()) { }
                        val closes = line.startsWith("GET /close ")
                        ports += it.port
                        val connection = if (closes) "Connection: close\r\n" else ""
                        out.write(("HTTP/1.1 204 No Content\r\n" + connection + "\r\n").toByteArray(Charsets.US_ASCII))
                        out.flush()
                        if (closes) break
                    }
                }
            }
        }
        try {
            val client = OkHttpClient.Builder().proxy(Proxy.NO_PROXY).callTimeout(3, TimeUnit.SECONDS).build()
            val base = "http://127.0.0.1:${server.localPort}"
            val normal = Request.Builder().url("$base/").build()
            val closes = Request.Builder().url("$base/close").build()
            WarmTunnelLatency(client).use { sampler ->
                val cold = sampler.measure(normal)
                assertTrue(cold.reachable)
                assertNull(cold.millis)
                assertNotNull(sampler.measure(normal).millis)
                assertNotNull(sampler.measure(closes).millis)
                val replacement = sampler.measure(normal)
                assertTrue(replacement.reachable)
                assertNull(replacement.millis)
                assertNotNull(sampler.measure(normal).millis)
            }

            assertEquals(5, ports.size)
            assertEquals(listOf(ports[0], ports[0], ports[0]), ports.take(3))
            assertNotEquals(ports[0], ports[3])
            assertEquals(ports[3], ports[4])
        } finally {
            server.close()
            responder.join(5_000)
        }
    }
    @Test
    fun alwaysClosingServerStillProducesATiming() = runBlocking {
        val server = ServerSocket().apply {
            bind(InetSocketAddress("127.0.0.1", 0))
            soTimeout = 5_000
        }
        val responder = thread(isDaemon = true) {
            repeat(3) {
                val socket = try {
                    server.accept()
                } catch (_: IOException) {
                    return@thread
                }
                socket.use {
                    it.soTimeout = 5_000
                    val input = it.getInputStream().bufferedReader(Charsets.US_ASCII)
                    while (!input.readLine().isNullOrEmpty()) Unit
                    it.getOutputStream().apply {
                        write("HTTP/1.1 204 No Content\r\nConnection: close\r\n\r\n".toByteArray(Charsets.US_ASCII))
                        flush()
                    }
                }
            }
        }
        try {
            val client = OkHttpClient.Builder().proxy(Proxy.NO_PROXY).callTimeout(3, TimeUnit.SECONDS).build()
            val request = Request.Builder().url("http://127.0.0.1:${server.localPort}/").build()
            WarmTunnelLatency(client).use { sampler ->
                assertNull(sampler.measure(request).millis)
                assertNull(sampler.measure(request).millis)
                val reading = sampler.measure(request)
                assertTrue(reading.reachable)
                assertTrue(reading.includesSetup)
                assertNotNull(reading.millis)
            }
        } finally {
            server.close()
            responder.join(5_000)
        }
    }

    @Test
    fun retriesWithAFreshClientAfterTheBoundNetworkDisappears() = runBlocking {
        val clients = AtomicInteger()
        val failures = AtomicInteger()
        val recovered = CompletableDeferred<Unit>()
        val request = Request.Builder().url("https://example.invalid/").build()
        val sampler = launch {
            TunnelHealthProbe.sample(request, makeClient = {
                val index = clients.incrementAndGet()
                OkHttpClient.Builder().addInterceptor { chain ->
                    if (index == 1) throw IOException("Original test network is gone")
                    Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                        .code(204).message("No Content").body("".toResponseBody()).build()
                }.build()
            }, periodMillis = 1) {
                if (it.reachable) recovered.complete(Unit) else failures.incrementAndGet()
            }
        }
        try {
            withTimeout(5_000) { recovered.await() }
            assertEquals(2, clients.get())
            assertEquals(2, failures.get())
        } finally {
            sampler.cancelAndJoin()
        }
    }

    @Test
    fun retriesWhenOpeningTheTunnelClientThrows() = runBlocking {
        val clients = AtomicInteger()
        val failed = CompletableDeferred<Unit>()
        val recovered = CompletableDeferred<Unit>()
        val request = Request.Builder().url("https://example.invalid/").build()
        val sampler = launch {
            TunnelHealthProbe.sample(request, makeClient = {
                if (clients.incrementAndGet() == 1) throw IllegalStateException("Network is being replaced")
                OkHttpClient.Builder().addInterceptor { chain ->
                    Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                        .code(204).message("No Content").body("".toResponseBody()).build()
                }.build()
            }, periodMillis = 1) {
                if (it.reachable) recovered.complete(Unit) else failed.complete(Unit)
            }
        }
        try {
            withTimeout(5_000) { recovered.await() }
            assertTrue(failed.isCompleted)
            assertEquals(2, clients.get())
        } finally {
            sampler.cancelAndJoin()
        }
    }
}
