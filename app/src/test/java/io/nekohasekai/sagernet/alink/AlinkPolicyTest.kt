package io.nekohasekai.sagernet.alink

import io.nekohasekai.sagernet.outbound.config.ConfigGenerator
import io.nekohasekai.sagernet.outbound.config.GeneratorSettings
import io.nekohasekai.sagernet.outbound.config.ProfileProvider
import io.nekohasekai.sagernet.outbound.config.RoutingInput
import io.nekohasekai.sagernet.outbound.json.JsonInput
import io.nekohasekai.sagernet.outbound.json.JsonObject
import io.nekohasekai.sagernet.outbound.types.Socks
import io.nekohasekai.sagernet.route.RuleSetCatalog
import io.nekohasekai.sagernet.route.AlinkGlobalApps
import io.nekohasekai.sagernet.route.AlinkSmartOverrides
import io.nekohasekai.sagernet.route.AlinkTrafficMode
import io.nekohasekai.sagernet.route.AlinkTrafficPlan
import io.nekohasekai.sagernet.route.OutboundIds
import io.nekohasekai.sagernet.route.RouteProfile
import io.nekohasekai.sagernet.ui.test.RowPhase
import io.nekohasekai.sagernet.ui.test.RowState
import org.junit.Assert.*
import org.junit.Test

class AlinkPolicyTest {
    @Test
    fun smartUsesInstalledApprovedAppsAndBrowsersWithoutImport() {
        val plan = AlinkTrafficPlan.create(AlinkTrafficMode.AUTO, AlinkGlobalApps.packages,
            setOf("example.browser"), emptySet(), emptyList(),
            setOf("com.google.android.youtube", "example.browser", "example.ordinary", "com.google.android.gms"))
        assertEquals(setOf("com.google.android.youtube", "example.browser"), plan.packages)
    }

    @Test
    fun smartChangesAreSeparateFromManualAndSurviveAppRemoval() {
        val installed = setOf("example.target", "example.browser", "example.extra")
        val approved = setOf("example.target")
        val browsers = setOf("example.browser")
        val manual = setOf("example.target")
        val overrides = AlinkSmartOverrides.set(
            AlinkSmartOverrides.set(emptyList(), "example.target", false), "example.extra", true,
        )
        fun plan(mode: AlinkTrafficMode, installedApps: Set<String> = installed) =
            AlinkTrafficPlan.create(mode, approved, browsers, manual, overrides, installedApps)
        assertEquals(setOf("example.browser", "example.extra"), plan(AlinkTrafficMode.AUTO).packages)
        assertEquals(setOf("example.browser"), plan(AlinkTrafficMode.AUTO, installed - "example.extra").packages)
        assertEquals(manual, plan(AlinkTrafficMode.MANUAL).packages)
        assertEquals(browsers, plan(AlinkTrafficMode.DOMAIN).packages)
        assertEquals(setOf("example.browser", "example.extra"), plan(AlinkTrafficMode.AUTO).packages)
        assertFalse(plan(AlinkTrafficMode.AUTO, setOf("example.target")).canStart)
    }

    @Test
    fun generatedTunLeavesSelectedBrowserTrafficAndDnsToVpn() {
        val plan = AlinkTrafficPlan(AlinkTrafficMode.AUTO, setOf("example.target", "example.browser"))
        val route = RouteProfile()
        val profile = Socks().apply {
            server = "192.0.2.25"
            serverPort = 1080
        }
        val config = ConfigGenerator(
            ProfileProvider { profile },
            GeneratorSettings(vpnMode = true, perAppEnabled = true, perAppBypass = false,
                perAppPackages = plan.packages.toList(), dnsFinalOut = "remote", dnsQueryTimeout = "5s"),
            routing = RoutingInput(route, RuleSetCatalog(emptyList())),
        ).build(1)
        assertTrue(config.error.orEmpty(), config.ok)
        val json = requireNotNull(JsonInput.parseObjectOrNull(config.coreConfig))
        val tun = json.array("inbounds").filterIsInstance<JsonObject>().single { it.string("type") == "tun" }
        assertEquals(plan.packages, tun.array("include_package").strings().toSet())
        assertEquals(OutboundIds.PROXY, route.default_outbound_id)
        assertEquals("proxy", json.obj("route").string("final"))
        val dns = json.obj("dns").array("rules").filterIsInstance<JsonObject>()
        assertEquals("dns-remote", dns.last().string("server"))
    }

    @Test
    fun probeOnlyRanksAnApplicationResponse() {
        assertEquals(ProbeStatus.MEASURED, probeStatus(RowState(RowPhase.DONE, latency = 42, ok = true)))
        assertEquals(ProbeStatus.UNAVAILABLE, probeStatus(RowState(RowPhase.DONE, latency = -2, ok = true)))
        assertEquals(ProbeStatus.TIMEOUT, probeStatus(RowState(RowPhase.DONE, latency = -1,
            error = "context deadline exceeded", failed = true)))
        assertEquals(ProbeStatus.PENDING, probeStatus(RowState(RowPhase.DONE, latency = -1, inconclusive = true)))
    }
}
