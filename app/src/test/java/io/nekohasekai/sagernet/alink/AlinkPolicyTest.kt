package io.nekohasekai.sagernet.alink

import io.nekohasekai.sagernet.outbound.config.ConfigGenerator
import io.nekohasekai.sagernet.outbound.config.GeneratorSettings
import io.nekohasekai.sagernet.outbound.config.ProfileProvider
import io.nekohasekai.sagernet.outbound.config.RoutingInput
import io.nekohasekai.sagernet.outbound.json.JsonInput
import io.nekohasekai.sagernet.outbound.json.JsonObject
import io.nekohasekai.sagernet.outbound.types.Socks
import io.nekohasekai.sagernet.route.RuleSetCatalog
import io.nekohasekai.sagernet.route.RuleSets
import io.nekohasekai.sagernet.route.browserSelection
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
    fun chromeIsSelectedWhenOnlyFirefoxResolvesAndOverridesStillWin() {
        val chrome = "com.android.chrome"
        val firefox = "org.mozilla.firefox"
        val installed = setOf(chrome, firefox, "example.other")
        val browsers = browserSelection(setOf(firefox), installed)
        assertEquals(setOf(chrome, firefox), browsers)
        assertEquals(browsers, browserSelection(setOf(chrome), installed))
        assertEquals(browsers, browserSelection(emptySet(), installed))
        assertTrue(browserSelection(setOf(chrome), setOf("example.other")).isEmpty())
        fun plan(mode: AlinkTrafficMode, overrides: List<String> = emptyList()) =
            AlinkTrafficPlan.create(mode, emptySet(), browsers, setOf(chrome), overrides, installed)
        val auto = plan(AlinkTrafficMode.AUTO)
        assertEquals(browsers, auto.packages)
        val rules = RouteProfile().also(auto::applyBrowserRules).rules
        assertEquals(2, rules.size)
        assertEquals(OutboundIds.DIRECT, rules.first().outbound_id)
        val reject = rules.last().toConfigJson(null)
        assertEquals("reject", reject.string("action"))
        assertEquals("udp", reject.string("network"))
        assertEquals(443, (reject.array("port").single() as Number).toInt())
        assertTrue(reject.bool("no_drop"))
        assertEquals(listOf(chrome), reject.array("package_name").strings())
        assertFalse(reject.contains("outbound"))
        val excluded = plan(AlinkTrafficMode.AUTO, listOf("-$chrome"))
        assertEquals(setOf(firefox), excluded.packages)
        for (other in listOf(excluded, plan(AlinkTrafficMode.FULL), plan(AlinkTrafficMode.MANUAL), plan(AlinkTrafficMode.DOMAIN))) {
            assertFalse(RouteProfile().also(other::applyBrowserRules).rules.any { it.action == "reject" })
        }
    }

    @Test
    fun automaticSplitIncludesOtherWebHandlersAndRespectsExclusions() {
        val known = setOf("com.android.chrome", "com.chrome.beta", "org.mozilla.firefox",
            "com.yandex.browser", "com.sec.android.app.sbrowser", "com.microsoft.emmx",
            "com.brave.browser", "com.opera.browser", "com.vivaldi.browser", "com.duckduckgo.mobile.android")
        val installed = known + setOf("test.unknown.browser", "test.app.link")
        assertEquals(known, browserSelection(setOf("org.mozilla.firefox"), installed))
        val found = browserSelection(setOf("test.unknown.browser", "test.removed"), installed)
        assertEquals(known + "test.unknown.browser", found)
        val plan = AlinkTrafficPlan.create(AlinkTrafficMode.AUTO, emptySet(), found, emptySet(),
            listOf("-com.android.chrome", "-com.opera.browser"), installed)
        val rules = RouteProfile().also(plan::applyBrowserRules).rules
        assertEquals(found - "com.android.chrome" - "com.opera.browser", plan.packages)
        assertEquals(setOf("com.chrome.beta", "org.mozilla.firefox"), rules.first().package_name.toSet())
        assertEquals(OutboundIds.DIRECT, rules.first().outbound_id)
        assertEquals(setOf("com.chrome.beta"), rules.last().package_name.toSet())
        assertEquals("reject", rules.last().action)
        assertEquals("udp", rules.last().network)
        assertEquals(listOf("443"), rules.last().port.toList())
    }

    @Test
    fun siteBoundariesAndScopedQuic() {
        val sites = io.nekohasekai.sagernet.route.BrowserSites
        for (domain in listOf("ESIA.GOSUSLUGI.RU.", "vk.com", "ozon.ru","i.yastatic.net","kinopoisk.ru","cdn.wbstatic.net"))
            assertEquals("RU", sites.expected(domain))
        for (domain in listOf("web.telegram.org","i.ytimg.com","r1.googlevideo.com","cdninstagram.com","api.openai.com","chatgpt.com","media.discordapp.net"))
            assertEquals("GLOBAL", sites.expected(domain))
        for (domain in listOf("notvk.com","ozon.ru.example","fakechatgpt.com","unknown.test"))
            assertNull(sites.expected(domain))
        val profile = RouteProfile()
        AlinkTrafficPlan(AlinkTrafficMode.AUTO, browsers = setOf("com.android.chrome")).applyBrowserRules(profile)
        assertEquals(sites.global, profile.rules.last().domain_suffix.toList())
    }

    @Test
    fun smartIncludesInstalledApprovedAppsAndBrowsers() {
        val plan = AlinkTrafficPlan.create(AlinkTrafficMode.AUTO, AlinkGlobalApps.packages + "example.browser",
            setOf("example.browser"), emptySet(), emptyList(),
            setOf("com.google.android.youtube", "example.browser", "example.ordinary", "com.google.android.gms"))
        assertEquals(setOf("com.google.android.youtube", "example.browser"), plan.packages)
        assertEquals(setOf("example.browser"), plan.browsers)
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
        assertTrue(plan(AlinkTrafficMode.AUTO, installed - "example.extra").canStart)
        assertEquals(setOf("example.extra"), AlinkTrafficPlan.create(AlinkTrafficMode.AUTO, approved, browsers,
            manual, AlinkSmartOverrides.set(overrides, "example.browser", false), installed).packages)
        assertEquals(manual, plan(AlinkTrafficMode.MANUAL).packages)
        assertEquals(browsers, plan(AlinkTrafficMode.DOMAIN).packages)
        val explicit = AlinkSmartOverrides.set(overrides, "example.browser", true)
        assertEquals(setOf("example.browser", "example.extra"),
            AlinkTrafficPlan.create(AlinkTrafficMode.AUTO, approved, browsers, manual, explicit, installed).packages)
        assertEquals(setOf("example.browser", "example.extra"), plan(AlinkTrafficMode.AUTO).packages)
        assertFalse(plan(AlinkTrafficMode.AUTO, setOf("example.target")).canStart)
    }

    @Test
    fun autoProtectsDnsAndLimitsDirectToRecognisedLocalServices() {
        val plan = AlinkTrafficPlan.create(AlinkTrafficMode.AUTO, setOf("example.approved"),
            setOf("com.android.chrome"), emptySet(), emptyList(), setOf("example.approved", "com.android.chrome"))
        val route = RouteProfile().also(plan::applyBrowserRules)
        val direct = setOf(".ru", ".su", ".xn--p1ai", "yastatic.net", "yandex.net", "ozonusercontent.com")
        assertTrue(plan.browserDirectSuffixes.isEmpty())
        assertEquals(direct, plan.copy(mode = AlinkTrafficMode.DOMAIN).browserDirectSuffixes.toSet())
        assertTrue(route.directSites().isEmpty())
        assertTrue(RouteProfile().also(AlinkTrafficPlan(AlinkTrafficMode.MANUAL, plan.packages)::applyBrowserRules).rules.isEmpty())
        val profile = Socks().apply {
            server = "192.0.2.25"
            serverPort = 1080
        }
        val config = ConfigGenerator(
            ProfileProvider { profile },
            GeneratorSettings(vpnMode = true, perAppEnabled = true, perAppBypass = false,
                perAppPackages = plan.packages.toList(), dnsFinalOut = "remote", dnsQueryTimeout = "5s"),
            routing = RoutingInput(route, RuleSetCatalog(emptyList()), directDnsSuffixes = plan.browserDirectSuffixes),
        ).build(1)
        assertTrue(config.error.orEmpty(), config.ok)
        val json = requireNotNull(JsonInput.parseObjectOrNull(config.coreConfig))
        val tun = json.array("inbounds").filterIsInstance<JsonObject>().single { it.string("type") == "tun" }
        assertEquals(plan.packages, tun.array("include_package").strings().toSet())
        assertEquals(OutboundIds.PROXY, route.default_outbound_id)
        assertEquals("proxy", json.obj("route").string("final"))
        val dns = json.obj("dns").array("rules").filterIsInstance<JsonObject>()
        assertEquals("dns-remote", dns.last().string("server"))
        assertFalse(dns.any { it.string("server") == "dns-direct" && it.array("domain_suffix").strings().any { s -> s in direct } })
        val rules = json.obj("route").array("rules").filterIsInstance<JsonObject>()
        val split = rules.single { it.string("outbound") == "direct" && it.contains("package_name") }
        val exceptions = split.array("domain_suffix").strings()
        assertTrue(exceptions.containsAll(listOf("kinopoisk.ru", "gosuslugi.ru", "ozon.ru", "vk.com")))
        assertFalse(exceptions.any { it in setOf("ru", "su", "xn--p1ai", "yandexcloud.net") })
        assertFalse(dns.any { it.string("server") == "dns-direct" &&
            it.array("domain_suffix").strings().any { s -> s in exceptions } })
        for (host in io.nekohasekai.sagernet.route.BrowserSites.global) {
            assertFalse(exceptions.any { host == it || host.endsWith(".$it") || it.endsWith(".$host") })
        }
        assertEquals(listOf("com.android.chrome"), split.array("package_name").strings())
        val chromeReject = rules.single { it.string("action") == "reject" &&
            it.array("package_name").strings() == listOf("com.android.chrome") }
        assertTrue(rules.indexOf(chromeReject) > rules.indexOf(split))
        assertEquals("udp", chromeReject.string("network"))
        assertTrue(chromeReject.bool("no_drop"))
    }

    @Test
    fun adFilterExemptsYoutubeWithoutAddingARoute() {
        val profile = Socks().apply {
            server = "192.0.2.25"
            serverPort = 1080
        }
        val config = ConfigGenerator(ProfileProvider { profile },
            GeneratorSettings(adblockEnable = true, dnsQueryTimeout = "5s")).build(1)
        assertTrue(config.error.orEmpty(), config.ok)
        val route = requireNotNull(JsonInput.parseObjectOrNull(config.coreConfig)).obj("route")
        assertEquals("proxy", route.string("final"))
        val reject = route.array("rules").filterIsInstance<JsonObject>().single { it.string("type") == "logical" && it.string("action") == "reject" }
        assertEquals("logical", reject.string("type"))
        assertEquals("and", reject.string("mode"))
        assertFalse(reject.contains("outbound"))
        val rules = reject.array("rules").filterIsInstance<JsonObject>()
        assertEquals(RuleSets.ADBLOCK_TAG, rules[0].array("rule_set").strings().single())
        val exceptions = rules[1]
        assertEquals("logical", exceptions.string("type"))
        assertEquals("or", exceptions.string("mode"))
        assertTrue(exceptions.bool("invert"))
        val matches = exceptions.array("rules").filterIsInstance<JsonObject>()
        assertTrue(matches[0].array("package_name").strings().contains("com.google.android.youtube"))
        assertTrue(matches[1].array("domain_suffix").strings().containsAll(listOf("googlevideo.com", "youtube.com", "ytimg.com")))
        assertTrue(matches[1].array("domain").strings().contains("youtubei.googleapis.com"))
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
