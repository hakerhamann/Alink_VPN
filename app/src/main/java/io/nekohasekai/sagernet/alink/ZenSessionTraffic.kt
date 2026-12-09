package io.nekohasekai.sagernet.alink

import io.nekohasekai.sagernet.aidl.LiveStatsBatch
import io.nekohasekai.sagernet.aidl.SpeedDisplayData
import io.nekohasekai.sagernet.bg.LiveSeries

/** Graph points come from the service, which continues recording when the launcher is in the background. */
internal class ZenSessionTraffic {
    val history = LiveSeries(capacity = 120, fields = 2)
    private val point = FloatArray(2)
    var sourceSession = 0L
        private set
    var serial = 0L
        private set
    var received: Long? = null
        private set
    var sent: Long? = null
        private set

    fun setTotals(stats: SpeedDisplayData) {
        received = stats.rxTotal
        sent = stats.txTotal
    }

    fun merge(batch: LiveStatsBatch, connectedSince: Long) {
        if (connectedSince <= 0 || batch.values.size != batch.times.size * LiveStatsBatch.FIELDS) return
        if (sourceSession != batch.session) {
            history.clear()
            sourceSession = batch.session
            serial = 0L
        }
        if (batch.serial <= serial) return
        val skip = (serial - (batch.serial - batch.times.size)).coerceIn(0L, batch.times.size.toLong()).toInt()
        for (i in skip until batch.times.size) {
            val time = batch.times[i]
            if (time < connectedSince || time <= history.latestTime) continue
            val offset = i * LiveStatsBatch.FIELDS
            point[0] = batch.values[offset + LiveStatsBatch.PROXY_DOWN] * .008f
            point[1] = batch.values[offset + LiveStatsBatch.PROXY_UP] * .008f
            history.push(time, point)
        }
        serial = batch.serial
    }

    fun clear() {
        sourceSession = 0L
        serial = 0L
        received = null
        sent = null
        history.clear()
    }

    companion object {
        fun kbit(bytesPerSecond: Long) = bytesPerSecond * 8.0 / 1_000
    }
}
