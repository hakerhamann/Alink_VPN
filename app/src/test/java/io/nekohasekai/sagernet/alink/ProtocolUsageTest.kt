package io.nekohasekai.sagernet.alink

import io.nekohasekai.sagernet.bg.ProtocolSession
import io.nekohasekai.sagernet.bg.ProtocolTotals
import io.nekohasekai.sagernet.bg.Usage
import java.time.Instant
import org.junit.Assert.*
import org.junit.Test

class ProtocolUsageTest {
    @Test fun selectorSwitchesAndParallelTrafficDoNotMultiplyElapsedTime() {
        val totals = ProtocolTotals()
        val session = ProtocolSession(mapOf("pool-0" to "trojan", "pool-1" to "vless"), totals)
        session.select("pool-0", 10)
        session.connected(100)
        session.tick(1100)
        session.traffic("pool-0", 500, 300)
        session.traffic("pool-1", 400, 200)
        session.traffic("direct", 700, 500)
        session.select("pool-1", 2100)
        session.stop(5100)
        session.tick(6100)
        val rows = ProtocolTotals.decode(totals.encode())
        assertEquals(mapOf("trojan" to Usage(500, 300, 2000), "vless" to Usage(400, 200, 3000)), rows)
    }

    @Test fun survivesQuitAndCreditsScreenOffIntervalOnce() {
        val totals = ProtocolTotals()
        totals.add("masque", Usage(60, 120))
        val session = ProtocolSession(mapOf("proxy" to "masque"), totals)
        session.tick(400)
        session.connected(500)
        session.connected(600)
        session.stop(3_600_500)
        session.stop(3_601_500)
        session.traffic("proxy", 70, 50)
        val restored = ProtocolTotals()
        ProtocolTotals.decode(totals.encode()).forEach(restored::add)
        restored.add("masque", Usage(2, 1, 200))
        assertEquals(Usage(132, 171, 3_600_200), ProtocolTotals.decode(restored.encode())["masque"])
    }

    @Test fun stableReleaseCatalogIsChronologicalAndUnique() {
        val versions = ZenUpdateHistory.releases
        assertEquals(versions.size, versions.distinctBy { it.version }.size)
        assertTrue(versions.zipWithNext().all { (a, b) -> Instant.parse(a.published) > Instant.parse(b.published) })
    }
}
