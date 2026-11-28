package io.nekohasekai.sagernet.route

import io.nekohasekai.sagernet.outbound.json.JsonArray
import io.nekohasekai.sagernet.outbound.json.JsonInput
import java.net.IDN
import java.util.Locale

enum class AlinkTrafficMode { FULL, AUTO, MANUAL, DOMAIN }

data class AlinkAllowlist(val apps: Set<String>, val browsers: Set<String>, val domains: Set<String>) {
    companion object {
        val EMPTY = AlinkAllowlist(emptySet(), emptySet(), emptySet())
        private val packageId = Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+")
        private val domain = Regex("[a-z0-9-]+(\\.[a-z0-9-]+)+")
        const val MAX_CHARS = 256 * 1024

        fun parse(text: String): AlinkAllowlist {
            if (text.isBlank()) return EMPTY
            require(text.length <= MAX_CHARS)
            val root = requireNotNull(JsonInput.parseObjectOrNull(text))
            require(root["schema"] == 1L)
            fun items(key: String): Set<String> {
                val array = root[key] as? JsonArray ?: error("Missing list")
                return array.map { requireNotNull(it as? String).trim().also { value -> require(value.isNotEmpty()) } }.toSet()
            }
            val apps = items("apps").onEach { require(packageId.matches(it)) }
            val browsers = items("browsers").onEach { require(packageId.matches(it)) }
            val domains = items("domains").mapTo(linkedSetOf()) {
                val host = IDN.toASCII(it.trimEnd('.'), IDN.USE_STD3_ASCII_RULES).lowercase(Locale.ROOT)
                require(host.length <= 253 && domain.matches(host) && host.any(Char::isLetter))
                host
            }
            require(domains.isEmpty() || browsers.isNotEmpty())
            return AlinkAllowlist(apps, browsers, domains)
        }
    }
}

data class AlinkTrafficPlan(
    val mode: AlinkTrafficMode,
    val apps: Set<String> = emptySet(),
    val browsers: Set<String> = emptySet(),
    val domains: Set<String> = emptySet(),
) {
    val restricted: Boolean get() = mode != AlinkTrafficMode.FULL
    val packages: Set<String> get() = apps + browsers
    val canStart: Boolean get() = !restricted || packages.isNotEmpty()
    val automatic: Boolean get() = mode == AlinkTrafficMode.AUTO || mode == AlinkTrafficMode.DOMAIN

    fun applyTo(profile: RouteProfile) {
        if (!automatic) return
        profile.default_outbound_id = OutboundIds.DIRECT
        if (apps.isNotEmpty()) profile.rules.add(RouteRule().apply {
            package_name = apps.toMutableList()
            outbound_id = OutboundIds.PROXY
        })
        if (browsers.isNotEmpty() && domains.isNotEmpty()) profile.rules.add(RouteRule().apply {
            package_name = browsers.toMutableList()
            domain_suffix = domains.toMutableList()
            outbound_id = OutboundIds.PROXY
        })
    }

    companion object {
        fun create(mode: AlinkTrafficMode, rules: AlinkAllowlist, manual: Set<String>, installed: Set<String>) =
            when (mode) {
                AlinkTrafficMode.FULL -> AlinkTrafficPlan(mode)
                AlinkTrafficMode.MANUAL -> AlinkTrafficPlan(mode, manual.intersect(installed))
                AlinkTrafficMode.AUTO -> AlinkTrafficPlan(
                    mode, (rules.apps - rules.browsers).intersect(installed),
                    if (rules.domains.isEmpty()) emptySet() else rules.browsers.intersect(installed), rules.domains,
                )
                AlinkTrafficMode.DOMAIN -> AlinkTrafficPlan(
                    mode, browsers = if (rules.domains.isEmpty()) emptySet() else rules.browsers.intersect(installed),
                    domains = rules.domains,
                )
            }
    }
}
