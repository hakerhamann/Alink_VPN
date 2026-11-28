package io.nekohasekai.sagernet.alink

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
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
}
