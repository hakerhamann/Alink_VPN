package io.nekohasekai.sagernet.alink

import io.nekohasekai.sagernet.outbound.config.*
import io.nekohasekai.sagernet.outbound.json.JsonInput
import io.nekohasekai.sagernet.outbound.json.JsonObject
import io.nekohasekai.sagernet.outbound.types.Socks
import io.nekohasekai.sagernet.outbound.types.Vless
import io.nekohasekai.sagernet.route.*
import org.junit.Assert.*
import org.junit.Test

class ShortsRoutingTest {
    private val youtube = "com.google.android.youtube"
    private val chrome = "com.android.chrome"
    private val profile = Vless().apply {
        server = "192.0.2.25"
        serverPort = 30541
        uuid = "00000000-0000-4000-8000-000000000001"
        tls.enabled = true
    }

    @Test fun onlyNativeYoutubeSelectedInAutoVless() {
        val plan = AlinkTrafficPlan(AlinkTrafficMode.AUTO, setOf(youtube))
        for (mode in AlinkTrafficMode.entries) {
            val route = AlinkRouting.profile(profile, plan.copy(mode = mode), "")
            assertEquals(mode == AlinkTrafficMode.AUTO, route.rules.any { youtube in it.package_name })
        }
        assertTrue(AlinkRouting.profile(Socks(), plan, "").rules.isEmpty())
        val excluded = AlinkTrafficPlan.create(AlinkTrafficMode.AUTO, AlinkGlobalApps.packages,
            emptySet(), emptySet(), listOf("-$youtube"), setOf(youtube, "com.google.android.apps.youtube.music"))
        assertTrue(AlinkRouting.profile(profile, excluded, "").rules.isEmpty())
    }

    @Test fun compiledTunRulesKeepTcpDnsAndChromeSeparate() {
        for (blockAds in listOf(false, true)) {
            val plan = AlinkTrafficPlan(AlinkTrafficMode.AUTO, setOf(chrome, youtube), setOf(chrome))
            val route = AlinkRouting.profile(profile, plan, "")
            val config = ConfigGenerator(ProfileProvider { profile },
                GeneratorSettings(vpnMode = true, perAppEnabled = true, perAppBypass = false,
                    perAppPackages = plan.packages.toList(), adblockEnable = blockAds, dnsQueryTimeout = "5s", dnsFinalOut = "remote"),
                routing = RoutingInput(route, RuleSetCatalog(emptyList()))).build(1)
            assertTrue(config.error.orEmpty(), config.ok)
            val json = requireNotNull(JsonInput.parseObjectOrNull(config.coreConfig))
            val tun = json.array("inbounds").filterIsInstance<JsonObject>().single { it.string("type") == "tun" }
            assertEquals(plan.packages, tun.array("include_package").strings().toSet())
            val rules = json.obj("route").array("rules").filterIsInstance<JsonObject>()
            val rule = rules.single { youtube in it.array("package_name").strings() }
            assertEquals(listOf(youtube), rule.array("package_name").strings())
            assertEquals("reject", rule.string("action"))
            assertTrue(rule.bool("no_drop"))
            assertFalse(rule.contains("outbound"))
            assertEquals("udp", rule.string("network"))
            assertEquals(443, (rule.array("port").single() as Number).toInt())
            assertEquals(listOf("googlevideo.com", "youtube.com", "youtubei.googleapis.com"),
                rule.array("domain_suffix").strings())
            for (action in listOf("sniff", "hijack-dns")) {
                assertTrue(rules.indexOfFirst { it.string("action") == action } in 0 until rules.indexOf(rule))
            }
            assertTrue(rules.any { chrome in it.array("package_name").strings() && it.string("action") == "reject" })
            assertEquals("proxy", json.obj("route").string("final"))
        }
    }
}
