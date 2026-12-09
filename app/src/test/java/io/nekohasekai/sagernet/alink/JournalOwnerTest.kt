package io.nekohasekai.sagernet.alink

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class JournalOwnerTest {
    @Test
    fun packageAndItsWorkerProcessesShareOneCard() {
        val owners = listOf("org.example.browser (10200)", "org.example.browser:renderer (10200)",
            "org.example.browser").map(JournalOwner::fromTracker)
        assertEquals(setOf(JournalOwner("org.example.browser", "")), owners.toSet())
    }

    @Test
    fun differentPackagesAndUnresolvedOwnersRemainDistinct() {
        val owners = listOf("org.example.first (10200)", "org.example.second (10200)", "10200", "")
            .map(JournalOwner::fromTracker)
        assertEquals(owners.size, owners.distinct().size)
        assertNotEquals(JournalOwner.fromTracker("android (1000)"), JournalOwner.fromTracker(""))
    }
}
