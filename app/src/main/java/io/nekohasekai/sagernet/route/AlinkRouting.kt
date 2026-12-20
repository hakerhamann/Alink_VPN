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
        // No host: verified app links to individual sites must not make an app a browser.
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https:")).addCategory(Intent.CATEGORY_BROWSABLE)
        val resolved = app.packageManager.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
            .mapTo(linkedSetOf()) { it.activityInfo.packageName }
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
        custom_dns = true
        val supplied = (outbound as? WireGuard)?.profileDns
            ?.joinToString(",") { address -> "udp://${if (':' in address) "[$address]" else address}" }
            ?.takeIf { it.isNotEmpty() && DnsServers.dnsAddressListProblem(it).isEmpty() }
        dns = AlinkRouting.dns.copy(
            remoteDns = DataStore.alinkRemoteDns.ifBlank { supplied ?: AlinkRouting.dns.remoteDns },
            dnsFinalOut = "remote",
        )
    }

    fun canTunnel(outbound: Outbound): Boolean =
        !outbound.invalid && (outbound.type == "autoselector" ||
            (outbound.type !in excludedTypes && outbound.hasServerEndpoint() && !outbound.security().isInsecure))

    private val excludedTypes = setOf("direct", "custom", "chain", "extracore")
}
