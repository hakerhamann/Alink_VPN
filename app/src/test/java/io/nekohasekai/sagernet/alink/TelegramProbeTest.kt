package io.nekohasekai.sagernet.alink

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.DataInputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

class TelegramProbeTest {
    @Test
    fun acceptsAnAbridgedResPqReplyWithTheRequestNonce() {
        assertEquals(TelegramProbe.Status.RESPONSE, exchange(corruptNonce = false))
    }

    @Test
    fun rejectsConnectedSocketsThatReturnTheWrongNonce() {
        assertEquals(TelegramProbe.Status.NO_RESPONSE, exchange(corruptNonce = true))
    }

    @Test
    fun reportsAnUnavailableTunnel() {
        val reading = TelegramProbe.check(TelegramProbe.Endpoint("127.0.0.1", 443)) { null }
        assertEquals(TelegramProbe.Status.NO_TUNNEL, reading.status)
    }

    private fun exchange(corruptNonce: Boolean): TelegramProbe.Status = ServerSocket().use { server ->
        server.bind(InetSocketAddress("127.0.0.1", 0))
        server.soTimeout = 5000
        val responder = FutureTask<Unit> {
            server.accept().use { client ->
                client.soTimeout = 5000
                val input = DataInputStream(client.getInputStream())
                assertEquals(0xef, input.readUnsignedByte())
                assertEquals(10, input.readUnsignedByte())
                val packet = ByteArray(40).also(input::readFully)
                val request = ByteBuffer.wrap(packet).order(ByteOrder.LITTLE_ENDIAN)
                assertEquals(0L, request.long)
                assertEquals(0L, request.long and 3L)
                assertEquals(20, request.int)
                assertEquals(0xbe7e8ef1.toInt(), request.int)
                val nonce = ByteArray(16).also { request.get(it) }
                if (corruptNonce) nonce[0] = (nonce[0].toInt() xor 1).toByte()
                val response = ByteBuffer.allocate(68).order(ByteOrder.LITTLE_ENDIAN)
                    .putLong(0).putLong(1).putInt(48).putInt(0x05162463).put(nonce).put(ByteArray(16))
                    .putInt(0x030f0102).putInt(0x1cb5c415).putInt(0)
                client.getOutputStream().apply {
                    write(response.capacity() / 4)
                    write(response.array())
                    flush()
                }
            }
        }
        thread(isDaemon = true) { responder.run() }
        val reading = TelegramProbe.check(TelegramProbe.Endpoint("127.0.0.1", server.localPort), ::Socket)
        responder.get(5, TimeUnit.SECONDS)
        reading.status
    }
}
