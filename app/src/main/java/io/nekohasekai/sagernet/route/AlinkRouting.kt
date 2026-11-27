package io.nekohasekai.sagernet.route

import io.nekohasekai.sagernet.outbound.Outbound
import io.nekohasekai.sagernet.outbound.types.WireGuard
import io.nekohasekai.sagernet.outbound.config.DnsServers

/** Traffic policy for the managed full-tunnel workflow. */
object AlinkRouting {
    val dns = RouteDns(remoteDns = "udp://8.8.8.8")

    fun profile(outbound: Outbound) = RouteProfile().apply {
        custom_dns = true
        val supplied = (outbound as? WireGuard)?.profileDns
            ?.joinToString(",") { address -> "udp://${if (':' in address) "[$address]" else address}" }
            ?.takeIf { it.isNotEmpty() && DnsServers.dnsAddressListProblem(it).isEmpty() }
        dns = if (supplied == null) AlinkRouting.dns else AlinkRouting.dns.copy(remoteDns = supplied)
    }

    fun canTunnel(outbound: Outbound): Boolean =
        !outbound.invalid && (outbound.type == "autoselector" ||
            (outbound.type !in excludedTypes && outbound.hasServerEndpoint() && !outbound.security().isInsecure))

    private val excludedTypes = setOf("direct", "custom", "chain", "extracore")
}
