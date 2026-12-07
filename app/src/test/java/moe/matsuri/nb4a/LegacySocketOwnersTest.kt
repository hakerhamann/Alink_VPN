package moe.matsuri.nb4a

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LegacySocketOwnersTest {
    @Test fun findsIpv4FlowInDualStackTable() {
        val tcp6 = listOf(
            "  sl  local_address remote_address st tx_queue rx_queue tr tm->when retrnsmt uid",
            "   0: 0000000000000000FFFF0000020013AC:BEEF 0000000000000000FFFF00000202000A:8D7F 01 0:0 00:0 0 10062",
        )
        val owner = LegacySocketOwners.findInTables("172.19.0.2", 0xbeef, "10.0.2.2", 36223, false) { ipv6, scan ->
            scan(if (ipv6) tcp6.asSequence() else emptySequence())
        }
        assertEquals(10062, owner)
    }

    @Test fun ambiguousWildcardDnsSocketDoesNotPickAnArbitraryApp() {
        val udp = listOf(
            "header",
            "   0: 00000000:1234 00000000:0000 07 0:0 00:0 0 10062",
            "   1: 00000000:1234 00000000:0000 07 0:0 00:0 0 10063",
        )
        val owner = LegacySocketOwners.findInTables("172.19.0.2", 0x1234, "172.19.0.2", 53, true) { ipv6, scan ->
            scan(if (ipv6) emptySequence() else udp.asSequence())
        }
        assertNull(owner)
    }
}
