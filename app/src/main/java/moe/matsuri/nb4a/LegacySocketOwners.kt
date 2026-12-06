package moe.matsuri.nb4a

import android.system.OsConstants
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.nio.ByteOrder

/** Android 8 and 9 keep IPv4 traffic from dual-stack sockets in the IPv6 tables. */
internal object LegacySocketOwners {
    private val whitespace = Regex("\\s+")
    private val littleEndian = ByteOrder.nativeOrder() == ByteOrder.LITTLE_ENDIAN

    fun find(protocol: Int, source: String, sourcePort: Int, destination: String, destinationPort: Int): Int? {
        val table = when (protocol) {
            OsConstants.IPPROTO_TCP -> "tcp"
            OsConstants.IPPROTO_UDP -> "udp"
            else -> return null
        }
        return findInTables(source, sourcePort, destination, destinationPort, table == "udp") { ipv6, scan ->
            try {
                File("/proc/net/$table${if (ipv6) "6" else ""}").useLines(block = scan)
            } catch (_: IOException) {
                emptyList()
            }
        }
    }

    internal fun findInTables(
        source: String,
        sourcePort: Int,
        destination: String,
        destinationPort: Int,
        udp: Boolean,
        read: (ipv6: Boolean, scan: (Sequence<String>) -> List<Match>) -> List<Match>,
    ): Int? {
        val local = InetAddress.getByName(source).address
        val remote = InetAddress.getByName(destination).address
        val matches = (if (local.size == 4 && remote.size == 4) listOf(false, true) else listOf(true))
            .flatMap { ipv6 ->
                val localKey = key(local, sourcePort, ipv6)
                val remoteKey = key(remote, destinationPort, ipv6)
                val wildcard = "0".repeat(if (ipv6) 32 else 8)
                val anyLocal = "$wildcard:${hexPort(sourcePort)}"
                val anyRemote = "$wildcard:0000"
                read(ipv6) { rows ->
                    rows.drop(1).mapNotNull { row ->
                        val fields = row.trim().split(whitespace, limit = 9)
                        val uid = fields.getOrNull(7)?.toIntOrNull() ?: return@mapNotNull null
                        when {
                            fields[1] == localKey && fields[2] == remoteKey -> Match(uid, 2)
                            udp && fields[2] == anyRemote && fields[1] == localKey -> Match(uid, 1)
                            udp && fields[2] == anyRemote && fields[1] == anyLocal -> Match(uid, 0)
                            else -> null
                        }
                    }.toList()
                }
            }
        val strongest = matches.maxOfOrNull { it.specificity } ?: return null
        return matches.filter { it.specificity == strongest }.map { it.uid }.distinct().singleOrNull()
    }

    private fun key(address: ByteArray, port: Int, ipv6: Boolean): String {
        val bytes = if (ipv6 && address.size == 4) {
            ByteArray(12).apply {
                this[10] = 0xff.toByte()
                this[11] = 0xff.toByte()
            } + address
        } else address
        val hex = buildString {
            for (word in bytes.indices step 4) {
                val offsets = if (littleEndian) 3 downTo 0 else 0..3
                for (offset in offsets) append((bytes[word + offset].toInt() and 0xff).toString(16).padStart(2, '0'))
            }
        }.uppercase()
        return "$hex:${hexPort(port)}"
    }

    private fun hexPort(port: Int) = port.toString(16).padStart(4, '0').uppercase()

    internal data class Match(val uid: Int, val specificity: Int)
}
