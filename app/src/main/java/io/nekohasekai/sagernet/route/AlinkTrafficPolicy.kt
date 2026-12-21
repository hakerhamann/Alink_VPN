package io.nekohasekai.sagernet.route

enum class AlinkTrafficMode { FULL, AUTO, MANUAL, DOMAIN }

/** Android app counterparts of services approved for GLOBAL on 2026-11-28. The VPS owns domain rules. */
internal object AlinkGlobalApps {
    val packages = setOf(
        "com.google.android.youtube", "com.google.android.apps.youtube.music", // YouTube
        "org.telegram.messenger", "org.telegram.messenger.web", "org.thunderdog.challegram", // Telegram
        "com.whatsapp", "com.whatsapp.w4b",
        "com.instagram.android", "com.instagram.lite",
        "com.facebook.katana", "com.facebook.lite", "com.facebook.orca",
        "com.instagram.barcelona", // Threads
        "com.twitter.android", "com.discord", "com.viber.voip", "org.thoughtcrime.securesms",
        "com.snapchat.android", "com.linkedin.android", "xyz.blueskyweb.app",
        "com.openai.chatgpt", "com.anthropic.claude", "com.google.android.apps.bard", "com.microsoft.copilot",
        "com.suno.android", "com.grammarly.android.keyboard",
        "com.spotify.music", "com.spotify.lite", "com.netflix.mediaclient", "com.soundcloud.android",
        "com.patreon.android", "com.supercell.brawlstars", "com.strava", "com.ticketmaster.mobile.android.na",
        "com.realtimeboard", // Miro
        "com.canva.editor", "notion.id", "com.quora.android", "com.chess",
        "com.google.android.apps.magazines", // Google News
        "com.pixabay.pixabayapp", "com.pexels.app",
    )
}

// Android may return only the default browser for a generic web intent.
internal val chromePackages = setOf(
    "com.android.chrome", "com.chrome.beta", "com.chrome.dev", "com.chrome.canary",
)

// Fallback for OEM resolvers that still restrict generic queries. An explicit
// exclusion is applied later, before building either the VPN or its domain rules.
private val splitPackages = chromePackages + setOf(
    "org.mozilla.firefox", "org.mozilla.firefox_beta", "org.mozilla.fenix", "org.mozilla.focus",
)

private val browserFallbacks = splitPackages + setOf(
    "com.android.browser", "org.chromium.chrome", "com.sec.android.app.sbrowser",
    "com.yandex.browser", "com.microsoft.emmx", "com.brave.browser", "com.opera.browser",
    "com.vivaldi.browser", "com.duckduckgo.mobile.android",
)

internal fun browserSelection(resolved: Set<String>, installed: Set<String>) =
    (resolved + browserFallbacks).intersect(installed)

/** A delta from the built-in selection. Keep explicit choices even if an app is removed or defaults change. */
internal object AlinkSmartOverrides {
    fun apply(defaults: Set<String>, overrides: List<String>): Set<String> = defaults.toMutableSet().apply {
        for (entry in overrides) {
            if (entry.startsWith("-")) remove(entry.drop(1)) else add(entry)
        }
    }

    fun set(overrides: List<String>, packageId: String, included: Boolean): List<String> =
        overrides.filterNot { it == packageId || it == "-$packageId" } +
            if (included) packageId else "-$packageId"
}

data class AlinkTrafficPlan(
    val mode: AlinkTrafficMode,
    val packages: Set<String> = emptySet(),
    val browsers: Set<String> = emptySet(),
) {
    val restricted: Boolean get() = mode != AlinkTrafficMode.FULL
    val canStart: Boolean get() = !restricted || packages.isNotEmpty()

    internal val browserDirectSuffixes: List<String>
        get() = if (mode != AlinkTrafficMode.DOMAIN || browsers.isEmpty()) emptyList() else listOf(
            ".ru", ".su", ".xn--p1ai", "yastatic.net", "yandex.net", "ozonusercontent.com",
        )

    internal fun applyBrowserRules(route: RouteProfile) {
        if (browsers.isEmpty()) return
        // A per-package DIRECT rule must not become an unconditional DNS exception.
        if (mode == AlinkTrafficMode.AUTO) {
            val split = browsers.intersect(splitPackages)
            if (split.isNotEmpty()) route.rules.add(RouteRule().apply {
                outbound_id = OutboundIds.DIRECT
                package_name.addAll(split.sorted())
                domain_suffix.addAll(BrowserSites.localServices)
            })
        } else if (mode == AlinkTrafficMode.DOMAIN) {
            route.rules.add(RouteRule().apply {
                outbound_id = OutboundIds.DIRECT
                package_name.addAll(browsers.sorted())
                domain_suffix.addAll(browserDirectSuffixes)
            })
        }
        // Everything else uses the dual-exit profile. The VPS has the complete GLOBAL list.
        val chrome = browsers.intersect(chromePackages)
        if (mode == AlinkTrafficMode.AUTO && chrome.isNotEmpty()) {
            route.rules.add(RouteRule().apply {
                action = "reject"
                no_drop = true
                package_name.addAll(chrome.sorted())
                domain_suffix.addAll(BrowserSites.global)
                network = "udp"
                port.add("443")
            })
        }
    }

    companion object {
        fun create(
            mode: AlinkTrafficMode,
            approved: Set<String>,
            browsers: Set<String>,
            manual: Set<String>,
            overrides: List<String>,
            installed: Set<String>,
        ): AlinkTrafficPlan {
            val selected = when (mode) {
                AlinkTrafficMode.FULL -> emptySet()
                AlinkTrafficMode.MANUAL -> manual
                AlinkTrafficMode.AUTO -> AlinkSmartOverrides.apply(approved + browsers, overrides)
                AlinkTrafficMode.DOMAIN -> browsers
            }
            val packages = selected.intersect(installed)
            val splitBrowsers = if (mode == AlinkTrafficMode.AUTO || mode == AlinkTrafficMode.DOMAIN) {
                browsers.intersect(packages)
            } else emptySet()
            return AlinkTrafficPlan(mode, packages, splitBrowsers)
        }
    }
}
