package io.nekohasekai.sagernet.update

/** At most one alert per phase. A later hourly poll cannot downgrade a ready notice. */
internal fun nextUpdateNotice(enabled: Boolean, version: Long, ready: Boolean, previous: String): String? {
    if (!enabled || version <= 0) return null
    val phase = if (ready) "ready" else "available"
    val candidate = "$version:$phase"
    return candidate.takeUnless { previous == it || previous == "$version:ready" }
}
