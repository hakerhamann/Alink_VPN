package io.nekohasekai.sagernet.route

import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import io.nekohasekai.sagernet.outbound.Outbound
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.ktx.app
import io.nekohasekai.sagernet.outbound.types.WireGuard
import io.nekohasekai.sagernet.outbound.config.DnsServers

/** App selection on Android. The VPN profile and its server own the routing within the tunnel. */
object AlinkRouting {
    val dns = RouteDns(remoteDns = "udp://8.8.8.8")

    @Suppress("DEPRECATION")
    fun installedPackages(): Set<String> = app.packageManager.getInstalledApplications(0)
        .asSequence().filter { it.enabled && it.packageName != app.packageName }
        .map { it.packageName }.toSet()

    fun trafficMode(): AlinkTrafficMode = AlinkTrafficMode.entries.firstOrNull {
        it.name == DataStore.alinkTrafficMode
    } ?: AlinkTrafficMode.FULL

    @Suppress("DEPRECATION")
    fun installedBrowsers(installed: Set<String> = installedPackages()): Set<String> {
        // A default browser can hide the other handlers. Ask for all web handlers,
        // without a host so that a verified link for just one site cannot match.
        val manager = app.packageManager
        val resolved = linkedSetOf<String>()
        fun collect(intent: Intent) {
            for (match in manager.queryIntentActivities(intent, PackageManager.MATCH_ALL)) {
                val activity = match.activityInfo ?: continue
                if (activity.exported && activity.enabled) resolved.add(activity.packageName)
            }
        }
        for (scheme in listOf("https:", "http:")) {
            collect(Intent(Intent.ACTION_VIEW, Uri.parse(scheme)).addCategory(Intent.CATEGORY_BROWSABLE))
        }
        collect(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_BROWSER))
        return browserSelection(resolved, installed)
    }

    fun smartSelection(browsers: Set<String>, overrides: List<String>): Set<String> =
        AlinkSmartOverrides.apply(AlinkGlobalApps.packages + browsers, overrides)

    fun trafficPlan(): AlinkTrafficPlan {
        val mode = trafficMode()
        if (mode == AlinkTrafficMode.FULL) return AlinkTrafficPlan(mode)
        val installed = installedPackages()
        val browsers = if (mode == AlinkTrafficMode.MANUAL) emptySet() else installedBrowsers(installed)
        return AlinkTrafficPlan.create(
            mode, AlinkGlobalApps.packages, browsers, DataStore.alinkManualPackages.toSet(),
            DataStore.alinkSmartOverrides, installed,
        )
    }

    fun profile(outbound: Outbound, plan: AlinkTrafficPlan) = RouteProfile().apply {
        plan.applyBrowserRules(this)
        youtubeFallback(outbound.type, plan.mode, plan.packages.toSet())?.let { rules.add(it) }
        custom_dns = true
        val supplied = (outbound as? WireGuard)?.profileDns
            ?.joinToString(",") { address -> "udp://${if (':' in address) "[$address]" else address}" }
            ?.takeIf { it.isNotEmpty() && DnsServers.dnsAddressListProblem(it).isEmpty() }
        dns = AlinkRouting.dns.copy(
            remoteDns = DataStore.alinkRemoteDns.ifBlank { supplied ?: AlinkRouting.dns.remoteDns },
            dnsFinalOut = "remote",
        )
    }

    internal fun youtubeFallback(type: String, mode: AlinkTrafficMode, packages: Set<String>): RouteRule? {
        val youtube = "com.google.android.youtube"
        if (type == "vless" && mode == AlinkTrafficMode.AUTO && youtube in packages) {
            return RouteRule().apply {
                action = "reject"
                no_drop = true
                package_name.add(youtube)
                domain_suffix.addAll(listOf("googlevideo.com", "youtube.com", "youtubei.googleapis.com"))
                network = "udp"
                port.add("443")
            }
        }
        return null
    }

    fun canTunnel(outbound: Outbound): Boolean =
        !outbound.invalid && (outbound.type == "autoselector" ||
            (outbound.type !in excludedTypes && outbound.hasServerEndpoint() && !outbound.security().isInsecure))

    private val excludedTypes = setOf("direct", "custom", "chain", "extracore")
}
