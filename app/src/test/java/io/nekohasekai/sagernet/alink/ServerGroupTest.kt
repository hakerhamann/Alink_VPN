package io.nekohasekai.sagernet.alink

import io.nekohasekai.sagernet.bg.test.TestSpec
import io.nekohasekai.sagernet.database.ProxyEntity
import io.nekohasekai.sagernet.outbound.config.AutoSelectorPlanner
import io.nekohasekai.sagernet.outbound.config.ConfigGenerator
import io.nekohasekai.sagernet.outbound.config.GeneratorSettings
import io.nekohasekai.sagernet.outbound.config.ProfileProvider
import io.nekohasekai.sagernet.outbound.config.RoutingInput
import io.nekohasekai.sagernet.outbound.config.SelectorGroup
import io.nekohasekai.sagernet.outbound.config.SelectorMember
import io.nekohasekai.sagernet.outbound.config.SelectorStore
import io.nekohasekai.sagernet.outbound.`import`.ProfileImport
import io.nekohasekai.sagernet.outbound.json.JsonInput
import io.nekohasekai.sagernet.outbound.json.JsonObject
import io.nekohasekai.sagernet.outbound.types.AutoSelector
import io.nekohasekai.sagernet.ui.ServerGroup
import io.nekohasekai.sagernet.ui.ServerGroups
import io.nekohasekai.sagernet.ui.test.RowPhase
import io.nekohasekai.sagernet.ui.test.RowState
import io.nekohasekai.sagernet.ui.test.TestUiState
import org.junit.Assert.*
import org.junit.Test

class ServerGroupTest {
    private fun row(id: Long, name: String) = ProxyEntity(id = id).putOutbound(
        ProfileImport.parse("trojan://fixture@edge$id.example.test:443?security=tls").outbounds.single().apply {
            this.name = name
        }
    )

    @Test fun categoriesAndManualCorrections() {
        val global = "192.0.2.1"
        fun classify(label: String, host: String = "") = ServerGroup.detect(label, host, global)
        assertEquals(ServerGroup.MAIN, classify("MASQUE — РФ"))
        assertEquals(ServerGroup.YOUTUBE, classify("YouTube · CDN"))
        assertEquals(ServerGroup.YOUTUBE, classify("Ютуб без рекламы"))
        assertEquals(ServerGroup.YOUTUBE, classify("🇷🇺 Запрет2 · CDN", global))
        assertEquals(ServerGroup.YOUTUBE, classify("VLESS ZAPRET-2"))
        assertEquals(ServerGroup.YOUTUBE, classify("запрет 2"))
        assertEquals(ServerGroup.MAIN, classify("Запрет20"))
        assertEquals(ServerGroup.RESERVE, classify("Cloudflare RU"))
        assertEquals(ServerGroup.RESERVE, classify("Gcore Reserve", global))
        assertEquals(ServerGroup.RESERVE, ServerGroup.detect("WS", "192.0.2.2", global, "cdn-ru.example.test"))
        assertEquals(ServerGroup.DIRECT, classify("VLESS REALITY IPv6 Direct"))
        assertEquals(ServerGroup.DIRECT, classify("VLESS", global))
        val rows = listOf(row(1, "Same"), row(2, "Same"))
        val groups = ServerGroups(global, listOf("2:DIRECT"), rows)
        assertEquals(setOf(1L), groups.members(ServerGroup.MAIN))
        assertEquals(setOf(2L), groups.members(ServerGroup.DIRECT))
    }

    @Test fun roundCountersIgnorePartialOrCancelledResults() {
        val counts = ProbeSummary()
        val completed = TestUiState(kind = TestSpec.KIND_URL, total = 2, done = 2, rows = mapOf(
            1L to RowState(RowPhase.DONE, latency = 90, ok = true),
            2L to RowState(RowPhase.DONE, failed = true, error = "timeout"),
        ))
        counts.accept(completed)
        counts.accept(completed.copy(cancelled = true, rows = emptyMap()))
        counts.accept(completed.copy(running = true, done = 1, rows = emptyMap()))
        assertEquals(1, counts.count(listOf(1L, 2L)))
        assertEquals(0, counts.count(listOf(2L)))
        assertNull(counts.count(listOf(3L)))
    }

    @Test fun scopedSelectorSurvivesStorageAndRestrictsRankingAndGeneratedConfig() {
        val rows = (1L..3L).map { row(it, "Same") }
        val initial = AutoSelector().apply {
            gids.add(10L)
            pool.addAll(listOf(1L, 2L, 3L))
            allowedMembers = setOf(2L, 3L)
            passive = true
            balance = true
            balanceMode = "connection"
            expected = 2
            toleranceMs = 57
            intervalSec = 80
            maxRTTms = 650
            interruptOnSwitch = false
        }
        fun reload() = ProxyEntity.parseOutbound(initial.type, initial.exportToJson().toCompact()) as AutoSelector
        val selector = reload()
        val group = SelectorGroup(10, "subscription", -1, -1, null, null,
            rows.map { SelectorMember(it.id, it.outbound, it.id.toInt() * 10, 0, "") })
        val store = SelectorStore { group }
        val planner = AutoSelectorPlanner(store)
        assertEquals(setOf(2L, 3L), planner.rankingCandidates(4L, selector).toSet())
        assertEquals(setOf(2L, 3L), planner.rerank(4L, selector).toSet())
        val config = ConfigGenerator(
            ProfileProvider { id -> if (id == 4L) selector else rows.firstOrNull { it.id == id }?.outbound },
            GeneratorSettings(vpnMode = true, tunMtu = 1320, ipv6Enabled = false, dnsQueryTimeout = "5s"),
            routing = RoutingInput(RoutingInput.DEFAULT.profile, RoutingInput.DEFAULT.catalog, store),
        ).build(4)
        assertTrue(config.error.orEmpty(), config.ok)
        val json = requireNotNull(JsonInput.parseObjectOrNull(config.coreConfig))
        assertFalse(config.coreConfig.contains("edge1.example.test"))
        val auto = json.array("outbounds").filterIsInstance<JsonObject>().single { it.string("type") == "auto-selector" }
        assertEquals("connection", auto.string("balance_mode"))
        assertTrue(auto.obj("passive").bool("enabled"))
        assertEquals("80s", auto.string("interval"))
        assertEquals(57, auto.int("tolerance"))
        assertEquals(2, auto.int("expected"))
        assertEquals("650ms", auto.string("max_rtt"))
        assertFalse(auto.bool("interrupt_exist_connections"))
        val tun = json.array("inbounds").filterIsInstance<JsonObject>().single { it.string("type") == "tun" }
        assertEquals(1320, tun.int("mtu"))
        assertEquals(1, tun.array("address").size)
        initial.allowedMembers = emptySet()
        assertFalse(planner.plan(4, reload()).ok)
        initial.allowedMembers = null
        assertEquals(3, planner.rankingCandidates(4L, reload()).size)
    }
}
