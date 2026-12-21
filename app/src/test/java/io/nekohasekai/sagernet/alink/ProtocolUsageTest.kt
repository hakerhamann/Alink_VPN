package io.nekohasekai.sagernet.alink

import io.nekohasekai.sagernet.bg.ProtocolSession
import io.nekohasekai.sagernet.bg.ProtocolTotals
import io.nekohasekai.sagernet.bg.Usage
import io.nekohasekai.sagernet.bg.proto.AppTraffic
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import org.junit.Assert.*
import org.junit.Test

class ProtocolUsageTest {
    @Test fun appTrafficUsesDeltasAcrossConcurrentConnectionsAndIgnoresDirectTraffic() {
        val totals = ProtocolTotals()
        val traffic = AppTraffic(setOf("proxy", "pool-1"), totals)
        fun row(id: String, bytes: Long, exit: String = "proxy", owner: String = "example.app:worker (123)",
                inbound: String = "tun/tun-in") = JSONObject()
            .put("id", id).put("download", bytes).put("upload", bytes / 2)
            .put("metadata", JSONObject().put("type", inbound).put("processPath", owner))
            .put("chains", JSONArray().put(exit))
        totals.add("trojan", Usage(99, 3))
        val first = JSONArray().put(row("a", 100)).put(row("b", 50, "pool-1"))
            .put(row("c", 100, "direct")).put(row("d", 100, owner = "123"))
            .put(row("e", 100, inbound = "mixed/mixed-in"))
        traffic.sample(first)
        traffic.sample(first)
        traffic.sample(JSONArray().put(row("a", 140)).put(row("a", 140)).put(row("f", 10, owner = "other.app")))
        traffic.sample(JSONArray())
        val rows = ProtocolTotals.decode(totals.encode())
        assertEquals(mapOf("app:example.app" to Usage(190, 95), "app:other.app" to Usage(10, 5),
            "trojan" to Usage(99, 3)), rows)
    }

    @Test fun incompleteTrackerRowDoesNotRecountPreviouslyCreditedBytes() {
        val totals = ProtocolTotals()
        val traffic = AppTraffic(setOf("proxy"), totals)
        val meta = JSONObject().put("type", "tun/tun-in").put("processPath", "example.reader (12001)")
        val row = JSONObject().put("id", "active").put("metadata", meta)
            .put("download", 500).put("upload", 40).put("chains", JSONArray().put("pool-0-0").put("proxy"))
        traffic.sample(JSONArray().put(row))
        traffic.sample(JSONArray().put(JSONObject().put("id", "active")))
        traffic.sample(JSONArray().put(row.put("download", 700)))
        assertEquals(mapOf("app:example.reader" to Usage(700, 40)), ProtocolTotals.decode(totals.encode()))
    }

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
        assertEquals("0.10.23", versions.first().version)
        assertEquals("2026-12-21T14:43:47Z", versions.first().published)
        assertEquals(versions.size, versions.distinctBy { it.version }.size)
        assertTrue(versions.zipWithNext().all { (a, b) -> Instant.parse(a.published) > Instant.parse(b.published) })
    }
}
