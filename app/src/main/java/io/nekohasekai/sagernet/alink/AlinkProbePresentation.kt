package io.nekohasekai.sagernet.alink

import io.nekohasekai.sagernet.ui.test.RowPhase
import io.nekohasekai.sagernet.ui.test.RowState

internal enum class ProbeStatus { MEASURED, PENDING, TIMEOUT, UNAVAILABLE }

internal fun probeStatus(result: RowState?): ProbeStatus = when {
    result == null || result.phase != RowPhase.DONE -> ProbeStatus.PENDING
    result.ok && result.latency > 0 -> ProbeStatus.MEASURED
    result.inconclusive -> ProbeStatus.PENDING
    result.error.contains("timeout", true) || result.error.contains("timed out", true) ||
        result.error.contains("deadline exceeded", true) -> ProbeStatus.TIMEOUT
    result.ok || result.failed -> ProbeStatus.UNAVAILABLE
    else -> ProbeStatus.PENDING
}
