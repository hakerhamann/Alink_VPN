package io.nekohasekai.sagernet.ui

import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.database.ProxyEntity

/** A view of the existing subscription rows. No credentials or profile copies are stored. */
internal enum class ServerGroup(val title: Int) {
    MAIN(R.string.server_main), YOUTUBE(R.string.server_youtube),
    RESERVE(R.string.server_reserve), DIRECT(R.string.server_direct);

    companion object {
        private val youtube = Regex("(?:запрет|zapret)[ _–—-]*2(?![0-9])|youtube|youtu[.]be|ют[ую]б|без[ _-]*реклам|ad[ _-]*free|no[ _-]*ads|(?<![а-яa-z])yt(?![а-яa-z])")
        private val cdn = Regex("cdn|cloud[ -]?flare|g[ -]?core|резерв|reserve|(?<![a-z])cf(?![a-z])")
        private val direct = Regex("direct|прям|напрямую|обход|мимо|без (рф|россии)|зарубеж")

        fun detect(label: String, host: String, globalIp: String, tlsName: String = ""): ServerGroup {
            val name = label.lowercase()
            return when {
                youtube.containsMatchIn(name) -> YOUTUBE
                cdn.containsMatchIn(name) || cdn.containsMatchIn(host.lowercase()) ||
                    cdn.containsMatchIn(tlsName.lowercase()) -> RESERVE
                direct.containsMatchIn(name) || (globalIp.isNotBlank() && host == globalIp) -> DIRECT
                else -> MAIN
            }
        }

        fun from(value: String) = entries.firstOrNull { it.name == value }
    }
}

internal class ServerGroups(globalIp: String, overrides: List<String>, profiles: List<ProxyEntity>) {
    private val assigned = overrides.mapNotNull {
        val id = it.substringBefore(':').toLongOrNull() ?: return@mapNotNull null
        id to (ServerGroup.from(it.substringAfter(':')) ?: return@mapNotNull null)
    }.toMap()
    private val groups = profiles.associate { profile ->
        profile.id to (assigned[profile.id] ?: ServerGroup.detect(
            profile.displayName(), profile.outbound.getAddress(), globalIp, profile.outbound.getTls().server_name,
        ))
    }

    operator fun get(profile: ProxyEntity) = groups.getValue(profile.id)
    fun members(group: ServerGroup) = groups.filterValues { it == group }.keys
}
