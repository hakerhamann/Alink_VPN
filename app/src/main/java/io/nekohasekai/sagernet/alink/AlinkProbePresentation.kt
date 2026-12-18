package io.nekohasekai.sagernet.alink

import io.nekohasekai.sagernet.bg.test.TestSpec
import io.nekohasekai.sagernet.ui.test.TestFailure
import io.nekohasekai.sagernet.ui.test.TestUiState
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

/** Keep the previous complete round visible while results of the next one arrive. */
internal class ProbeSummary {
    private var replies = emptyMap<Long, Boolean>()

    fun accept(state: TestUiState) {
        if (state.kind != TestSpec.KIND_URL ||
            state.running || state.cancelled || state.total == 0 || state.done != state.total ||
            state.failure != TestFailure.NONE) return
        replies = state.rows.mapValues { probeStatus(it.value) == ProbeStatus.MEASURED }
    }

    fun count(ids: Collection<Long>): Int? =
        if (ids.all { it in replies }) ids.count { replies[it] == true } else null
}
