package io.nekohasekai.sagernet.route

import io.nekohasekai.sagernet.outbound.Outbound
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.ktx.app
import io.nekohasekai.sagernet.outbound.types.WireGuard
import io.nekohasekai.sagernet.outbound.config.DnsServers

/** Traffic policy for the managed full-tunnel workflow. */
object AlinkRouting {
    val dns = RouteDns(remoteDns = "udp://8.8.8.8")

    @Suppress("DEPRECATION")
    fun installedPackages(): Set<String> = app.packageManager.getInstalledApplications(0)
        .asSequence().filter { it.enabled && it.packageName != app.packageName }
        .map { it.packageName }.toSet()

    fun trafficMode(): AlinkTrafficMode = AlinkTrafficMode.entries.firstOrNull {
        it.name == DataStore.alinkTrafficMode
    } ?: AlinkTrafficMode.FULL

    fun trafficPlan(): AlinkTrafficPlan {
        val mode = trafficMode()
        if (mode == AlinkTrafficMode.FULL) return AlinkTrafficPlan(mode)
        val rules = if (mode == AlinkTrafficMode.AUTO || mode == AlinkTrafficMode.DOMAIN) AlinkAllowlist.parse(DataStore.alinkAllowlist)
            else AlinkAllowlist.EMPTY
        return AlinkTrafficPlan.create(mode, rules, DataStore.alinkManualPackages.toSet(), installedPackages())
    }

    fun profile(outbound: Outbound, plan: AlinkTrafficPlan = trafficPlan()) = RouteProfile().apply {
        custom_dns = true
        val supplied = (outbound as? WireGuard)?.profileDns
            ?.joinToString(",") { address -> "udp://${if (':' in address) "[$address]" else address}" }
            ?.takeIf { it.isNotEmpty() && DnsServers.dnsAddressListProblem(it).isEmpty() }
        dns = AlinkRouting.dns.copy(
            remoteDns = DataStore.alinkRemoteDns.ifBlank { supplied ?: AlinkRouting.dns.remoteDns },
            dnsFinalOut = if (plan.automatic) "direct" else "remote",
        )
        plan.applyTo(this)
    }

    fun canTunnel(outbound: Outbound): Boolean =
        !outbound.invalid && (outbound.type == "autoselector" ||
            (outbound.type !in excludedTypes && outbound.hasServerEndpoint() && !outbound.security().isInsecure))

    private val excludedTypes = setOf("direct", "custom", "chain", "extracore")
}
