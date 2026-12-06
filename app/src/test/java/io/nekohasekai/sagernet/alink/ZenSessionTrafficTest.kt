package io.nekohasekai.sagernet.alink

import io.nekohasekai.sagernet.aidl.LiveStatsBatch
import io.nekohasekai.sagernet.ui.AlinkHealth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ZenSessionTrafficTest {
    @Test
    fun restoresOnlyTheCurrentConnectionAndFillsTheForegroundGap() {
        val traffic = ZenSessionTraffic()
        traffic.merge(batch(4, 3, 1000L, 5000L, 6000L), 5000L)
        traffic.merge(batch(4, 6, 6000L, 7000L, 8000L, 9000L), 5000L)
        assertEquals(listOf(5000L, 6000L, 7000L, 8000L, 9000L), times(traffic))
        assertEquals(8f, traffic.history.value(0, 4), .001f)
        assertEquals(4f, traffic.history.value(1, 4), .001f)
    }

    @Test
    fun aNewServiceReplacesTheOldHistory() {
        val traffic = ZenSessionTraffic()
        traffic.merge(batch(4, 3, 1000L, 2000L, 3000L), 1000L)
        traffic.merge(batch(5, 2, 8000L, 9000L), 8000L)
        assertEquals(listOf(8000L, 9000L), times(traffic))
    }

    @Test
    fun countryComesFromASingleValidTraceField() {
        assertEquals("DE", AlinkHealth.traceCountry("ip=192.0.2.7\nloc=DE\n"))
        assertNull(AlinkHealth.traceCountry("loc=NL\nloc=DE"))
        assertNull(AlinkHealth.traceCountry("loc=XX"))
        assertNull(AlinkHealth.traceCountry("colo=FRA"))
    }

    private fun times(traffic: ZenSessionTraffic) =
        (0 until traffic.history.size).map(traffic.history::time)

    private fun batch(session: Long, serial: Long, vararg times: Long): LiveStatsBatch {
        val values = FloatArray(times.size * LiveStatsBatch.FIELDS)
        times.indices.forEach { i ->
            values[i * LiveStatsBatch.FIELDS + LiveStatsBatch.PROXY_DOWN] = 1000f
            values[i * LiveStatsBatch.FIELDS + LiveStatsBatch.PROXY_UP] = 500f
        }
        return LiveStatsBatch(session, serial, times, values)
    }
}
