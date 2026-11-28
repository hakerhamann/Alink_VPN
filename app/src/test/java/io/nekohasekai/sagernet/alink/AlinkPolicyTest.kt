package io.nekohasekai.sagernet.alink

import io.nekohasekai.sagernet.outbound.config.ConfigGenerator
import io.nekohasekai.sagernet.outbound.config.GeneratorSettings
import io.nekohasekai.sagernet.outbound.config.ProfileProvider
import io.nekohasekai.sagernet.outbound.config.RoutingInput
import io.nekohasekai.sagernet.outbound.json.JsonInput
import io.nekohasekai.sagernet.outbound.json.JsonObject
import io.nekohasekai.sagernet.outbound.types.Socks
import io.nekohasekai.sagernet.route.RuleSetCatalog
import io.nekohasekai.sagernet.route.AlinkAllowlist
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
    fun automaticUsesOnlyInstalledTargetsAndBrowserDomains() {
        val rules = AlinkAllowlist.parse("""
            {"schema":1,"apps":["example.target","example.missing","example.browser"],
             "browsers":["example.browser"],"domains":["Approved.Example."]}
        """.trimIndent())
        val plan = AlinkTrafficPlan.create(AlinkTrafficMode.AUTO, rules, emptySet(),
            setOf("example.target", "example.browser", "example.ordinary"))
        assertEquals(setOf("example.target", "example.browser"), plan.packages)
        val route = RouteProfile().also(plan::applyTo)
        assertEquals(OutboundIds.DIRECT, route.default_outbound_id)
        assertEquals(listOf("example.target"), route.rules[0].package_name)
        assertEquals(listOf("example.browser"), route.rules[1].package_name)
        assertEquals(listOf("approved.example"), route.rules[1].domain_suffix)
        assertTrue(route.rules.all { it.outbound_id == OutboundIds.PROXY })
    }

    @Test
    fun domainModeIncludesOnlyBrowsersAndLeavesOtherDomainsDirect() {
        val rules = AlinkAllowlist(setOf("example.target"), setOf("example.browser"),
            setOf("approved.example.test"))
        val plan = AlinkTrafficPlan.create(AlinkTrafficMode.DOMAIN, rules, emptySet(),
            setOf("example.browser", "example.target"))
        assertEquals(setOf("example.browser"), plan.packages)
        val route = RouteProfile().also(plan::applyTo)
        assertEquals(OutboundIds.DIRECT, route.default_outbound_id)
        assertEquals(listOf("approved.example.test"), route.rules.single().domain_suffix)
        assertFalse(AlinkTrafficPlan.create(
            AlinkTrafficMode.DOMAIN, rules, emptySet(), setOf("example.target"),
        ).canStart)
    }

    @Test
    fun emptySelectionCannotAccidentallyTunnelEverything() {
        val plan = AlinkTrafficPlan.create(AlinkTrafficMode.MANUAL, AlinkAllowlist.EMPTY,
            setOf("example.missing"), setOf("example.ordinary"))
        assertFalse(plan.canStart)
    }

    @Test
    fun generatedTunAndDnsUseTheSamePolicy() {
        val plan = AlinkTrafficPlan(AlinkTrafficMode.AUTO, setOf("example.target"),
            setOf("example.browser"), setOf("approved.example.test"))
        val route = RouteProfile().also(plan::applyTo)
        val profile = Socks().apply {
            server = "192.0.2.25"
            serverPort = 1080
        }
        val config = ConfigGenerator(
            ProfileProvider { profile },
            GeneratorSettings(vpnMode = true, perAppEnabled = true, perAppBypass = false,
                perAppPackages = plan.packages.toList(), dnsFinalOut = "direct", dnsQueryTimeout = "5s"),
            routing = RoutingInput(route, RuleSetCatalog(emptyList()), managedTraffic = plan),
        ).build(1)
        assertTrue(config.error.orEmpty(), config.ok)
        val json = requireNotNull(JsonInput.parseObjectOrNull(config.coreConfig))
        val tun = json.array("inbounds").filterIsInstance<JsonObject>().single { it.string("type") == "tun" }
        assertEquals(plan.packages, tun.array("include_package").strings().toSet())
        val rules = json.obj("route").array("rules").filterIsInstance<JsonObject>()
        assertEquals("direct", json.obj("route").string("final"))
        assertTrue(rules.any { "example.browser" in it.array("package_name").strings() &&
            "approved.example.test" in it.array("domain_suffix").strings() && it.string("outbound") == "proxy" })
        val dns = json.obj("dns").array("rules").filterIsInstance<JsonObject>()
        assertTrue(dns.any { it.string("server") == "dns-remote" &&
            "example.target" in it.array("package_name").strings() })
        assertTrue(dns.any { it.string("server") == "dns-remote" &&
            "approved.example.test" in it.array("domain_suffix").strings() })
        assertEquals("dns-direct", dns.last().string("server"))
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
