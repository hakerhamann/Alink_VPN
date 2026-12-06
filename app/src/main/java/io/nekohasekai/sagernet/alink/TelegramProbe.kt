package io.nekohasekai.sagernet.alink

import io.nekohasekai.sagernet.ktx.tunnelProbeSocket
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import java.io.DataInputStream
import java.io.IOException
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.SecureRandom
import kotlin.time.TimeSource

internal object TelegramProbe {
    data class Endpoint(val address: String, val port: Int) {
        fun label() = if (':' in address) "[$address]:$port" else "$address:$port"
    }

    enum class Status { RESPONSE, TIMEOUT, NO_RESPONSE, CONNECTION_FAILED, NO_TUNNEL }

    data class Reading(val endpoint: Endpoint, val status: Status, val milliseconds: Long = 0)

    private val endpoints = listOf(
        Endpoint("149.154.167.51", 443),
        Endpoint("2001:67c:4e8:f002::a", 443),
        Endpoint("2001:67c:4e8:f002::a", 8714),
    )
    private val random by lazy { SecureRandom() }

    suspend fun check(): List<Reading> = coroutineScope {
        endpoints.map { endpoint -> async(Dispatchers.IO) { check(endpoint, ::tunnelProbeSocket) } }.awaitAll()
    }

    internal fun check(endpoint: Endpoint, openSocket: () -> Socket?): Reading {
        val start = TimeSource.Monotonic.markNow()
        var established = false
        val status = try {
            val socket = openSocket() ?: return Reading(endpoint, Status.NO_TUNNEL)
            socket.use {
                it.connect(InetSocketAddress(endpoint.address, endpoint.port), TIMEOUT_MS)
                established = true
                it.soTimeout = TIMEOUT_MS
                val nonce = ByteArray(NONCE_BYTES).also(random::nextBytes)
                sendRequest(it.getOutputStream(), nonce)
                if (readResponse(DataInputStream(it.getInputStream()), nonce)) Status.RESPONSE else Status.NO_RESPONSE
            }
        } catch (_: SocketTimeoutException) {
            Status.TIMEOUT
        } catch (_: IOException) {
            if (established) Status.NO_RESPONSE else Status.CONNECTION_FAILED
        } catch (_: SecurityException) {
            Status.CONNECTION_FAILED
        }
        val duration = if (status == Status.RESPONSE) start.elapsedNow().inWholeMilliseconds.coerceAtLeast(1L) else 0
        return Reading(endpoint, status, duration)
    }

    private fun sendRequest(output: OutputStream, nonce: ByteArray) {
        val now = System.currentTimeMillis()
        val messageId = ((now / 1000) shl 32) + (((now % 1000) shl 32) / 1000 and -4L)
        val packet = littleEndian(40)
            .putLong(0)
            .putLong(messageId)
            .putInt(4 + NONCE_BYTES)
            .putInt(REQ_PQ_MULTI)
            .put(nonce)
        output.write(0xef) // MTProto abridged transport
        output.write(packet.capacity() / 4)
        output.write(packet.array())
        output.flush()
    }

    private fun readResponse(input: DataInputStream, nonce: ByteArray): Boolean {
        val marker = input.readUnsignedByte()
        val words = when {
            marker in 1..126 -> marker
            marker == 127 -> input.readUnsignedByte() or
                (input.readUnsignedByte() shl 8) or (input.readUnsignedByte() shl 16)
            else -> return false
        }
        if (words !in MIN_RESPONSE_WORDS..MAX_RESPONSE_WORDS) return false
        val bytes = ByteArray(words * 4).also(input::readFully)
        val response = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        if (response.long != 0L) return false
        response.long // Server message ID.
        val length = response.int
        if (length != response.remaining() || response.int != RES_PQ) return false
        return ByteArray(NONCE_BYTES).also { response.get(it) }.contentEquals(nonce)
    }

    private fun littleEndian(bytes: Int) = ByteBuffer.allocate(bytes).order(ByteOrder.LITTLE_ENDIAN)

    private const val NONCE_BYTES = 16
    private const val TIMEOUT_MS = 4_000
    private const val MIN_RESPONSE_WORDS = 17
    private const val MAX_RESPONSE_WORDS = 1024
    private const val REQ_PQ_MULTI = 0xbe7e8ef1.toInt()
    private const val RES_PQ = 0x05162463
}
