package io.nekohasekai.sagernet.bg.test

import org.json.JSONObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AlinkRegionDefinitionsTest {
    @Test
    fun matchesTheExactExitInsteadOfAcceptingAnySuccessfulRequest() {
        val document = AlinkRegionRunner.definitions(
            "https://ru.example.test/ip", "192.0.2.100", "https://global.example.test/trace", "198.51.100.20",
        )
        val checks = JSONObject(document).getJSONArray("checks")
        fun responseBodyPattern(position: Int) = Regex(
            checks.getJSONObject(position).getJSONArray("rules").getJSONObject(0)
                .getJSONArray("if").getJSONObject(0).getString("body")
        )

        assertTrue(responseBodyPattern(0).containsMatchIn("192.0.2.100\n"))
        assertFalse(responseBodyPattern(0).containsMatchIn("192x0x2x100"))
        assertFalse(responseBodyPattern(0).containsMatchIn("192.0.2.101"))
        assertTrue(responseBodyPattern(1).containsMatchIn("ts=1\nip=198.51.100.20\ncolo=ABC"))
        assertFalse(responseBodyPattern(1).containsMatchIn("ipv6=198.51.100.20\n"))
    }
}
