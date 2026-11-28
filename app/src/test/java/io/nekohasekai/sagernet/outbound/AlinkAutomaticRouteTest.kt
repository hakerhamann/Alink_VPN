package io.nekohasekai.sagernet.outbound

import io.nekohasekai.sagernet.outbound.config.AutoSelectorPlanner
import io.nekohasekai.sagernet.outbound.config.SelectorGroup
import io.nekohasekai.sagernet.outbound.config.SelectorMember
import io.nekohasekai.sagernet.outbound.config.SelectorStore
import io.nekohasekai.sagernet.outbound.types.AutoSelector
import io.nekohasekai.sagernet.outbound.types.Socks
import io.nekohasekai.sagernet.outbound.types.Vless
import org.junit.Assert.assertEquals
import org.junit.Test

class AlinkAutomaticRouteTest {
    @Test
    fun rankingUsesMeasuredLatencyAndMovesFailedServerBehindAlternatives() {
        val now = 1_800_000_000L
        fun member(id: Long, latency: Int) = SelectorMember(
            id, Socks().apply {
                name = "Fixture $id"
                server = "server-$id.example.test"
                serverPort = 1080
            },
            latency, now, "",
        )

        val selector = AutoSelector().apply {
            gids.add(7L)
            buildLimit = 6
            expected = 2
            passive = true
        }
        fun rank(fastLatency: Int): List<Long> {
            val group = SelectorGroup(
                7L, "Fixture", -1L, -1L, null, null,
                listOf(member(1L, 251), member(2L, fastLatency), member(3L, 0)),
            )
            return AutoSelectorPlanner(SelectorStore { group }) { now }.rerank(9L, selector)
        }

        assertEquals(listOf(2L, 1L, 3L), rank(87))
        assertEquals(listOf(1L, 3L, 2L), rank(-1))
    }

    @Test
    fun savedProtocolFiltersRankingAndRunningPool() {
        val now = 1_800_000_000L
        val socks = Socks().apply {
            server = "proxy.example.test"
            serverPort = 1080
        }
        val vless = Vless().apply {
            server = "relay.example.test"
            serverPort = 443
        }
        val group = SelectorGroup(7L, "Fixture", -1L, -1L, null, null,
            listOf(SelectorMember(1L, socks, 15, now, ""), SelectorMember(2L, vless, 45, now, "")),
        )
        val original = AutoSelector().apply {
            gids.add(7L)
            protocolFilter = vless.type
        }
        val restored = AutoSelector().apply { parseFromJson(original.exportToJson()) }
        val planner = AutoSelectorPlanner(SelectorStore { group }) { now }

        assertEquals(listOf(2L), planner.rankingCandidates(9L, restored))
        assertEquals(listOf(2L), planner.plan(9L, restored).build)
        restored.protocolFilter = ""
        assertEquals(listOf(1L, 2L), planner.plan(9L, restored).build)
    }
}
