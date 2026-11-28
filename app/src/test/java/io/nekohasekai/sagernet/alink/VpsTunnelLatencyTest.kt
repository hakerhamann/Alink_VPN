package io.nekohasekai.sagernet.alink

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Test

class VpsTunnelLatencyTest {
    @Test
    fun usesOnlyTheConfiguredIpv4OriginAndPublicResponsePath() {
        assertEquals("https://192.0.2.10:2096/", VpsTunnelLatency.endpoint("192.0.2.10").toString())
        listOf("vps.example.org", "192.0.2.256", "192.0.02.10", "192.0.2.10:443", "192.0.2.10/path")
            .forEach { assertNull(VpsTunnelLatency.endpoint(it)) }
    }

    @Test
    fun globalRouteRequiresTheExpectedForeignExitAddress() {
        val expected = "192.0.2.20"
        assertTrue(VpsTunnelLatency.matchesExit("colo=TEST\nip=$expected\n", expected))
        assertFalse(VpsTunnelLatency.matchesExit("HTTP 200", expected))
        assertFalse(VpsTunnelLatency.matchesExit("ip=192.0.2.10", expected))
        assertFalse(VpsTunnelLatency.matchesExit("ip=$expected\nip=192.0.2.10", expected))
    }
}
