package io.nekohasekai.sagernet.ui

/** Cadence and hysteresis for comparing healthy candidates. The current member's outage watch is independent. */
internal enum class AlinkAutoPolicy(val intervalSec: Int, val toleranceMs: Int) {
    BALANCED(60, 70),
    FAST(30, 30),
    ECONOMY(300, 200);

    companion object {
        fun fromStored(value: String): AlinkAutoPolicy = entries.firstOrNull { it.name == value } ?: BALANCED
    }
}
