package io.nekohasekai.sagernet.outbound

import io.nekohasekai.sagernet.outbound.config.AutoSelectorPlanner
import io.nekohasekai.sagernet.outbound.config.SelectorGroup
import io.nekohasekai.sagernet.outbound.config.SelectorMember
import io.nekohasekai.sagernet.outbound.config.SelectorStore
import io.nekohasekai.sagernet.outbound.types.AutoSelector
import io.nekohasekai.sagernet.outbound.types.Socks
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
}
