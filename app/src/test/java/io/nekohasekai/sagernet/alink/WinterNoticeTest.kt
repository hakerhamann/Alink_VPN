package io.nekohasekai.sagernet.alink

import io.nekohasekai.sagernet.update.nextUpdateNotice
import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class WinterNoticeTest {
    @Test fun seasonalBoundaries() {
        for (day in listOf("2026-12-15", "2026-12-31", "2027-01-01", "2027-01-14"))
            assertTrue(winterSeason(LocalDate.parse(day)))
        for (day in listOf("2026-12-14", "2027-01-15", "2027-07-01"))
            assertFalse(winterSeason(LocalDate.parse(day)))
    }

    @Test fun notifyOncePerPhase() {
        val first = requireNotNull(nextUpdateNotice(true, 42000, false, ""))
        assertNull(nextUpdateNotice(true, 42000, false, first))
        val ready = requireNotNull(nextUpdateNotice(true, 42000, true, first))
        assertNull(nextUpdateNotice(true, 42000, false, ready))
        assertNull(nextUpdateNotice(true, 42000, true, ready))
        assertNotNull(nextUpdateNotice(true, 43000, false, ready))
        assertNotNull(nextUpdateNotice(true, 43000, true, ""))
        assertNull(nextUpdateNotice(false, 43000, true, ready))
        assertNull(nextUpdateNotice(false, 43000, false, ready))
    }
}
