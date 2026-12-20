package io.nekohasekai.sagernet.bg.proto

import io.nekohasekai.sagernet.alink.JournalOwner
import io.nekohasekai.sagernet.bg.ProtocolTotals
import io.nekohasekai.sagernet.bg.Usage
import org.json.JSONArray

/** Cumulative counters for active connections. Keep only the previous successful poll in memory. */
internal class AppTraffic(private val exits: Set<String>, private val totals: ProtocolTotals) {
    private var previous = emptyMap<String, Usage>()

    fun sample(connections: JSONArray) {
        val current = mutableMapOf<String, Usage>()
        for (i in 0 until connections.length()) {
            val row = connections.optJSONObject(i) ?: continue
            val id = row.optString("id")
            if (id.isBlank() || id == "null" || id in current) continue
            // A tracker can report a partial row. Preserve its high-water mark until it closes.
            val before = previous[id]
            if (before != null) current[id] = before
            val meta = row.optJSONObject("metadata") ?: continue
            if (meta.optString("type").substringBefore('/') != "tun") continue
            val chain = row.optJSONArray("chains") ?: continue
            if ((0 until chain.length()).none { chain.optString(it) in exits }) continue
            val owner = JournalOwner.fromTracker(meta.optString("processPath")).packageName ?: continue
            val last = before ?: Usage()
            val now = Usage(maxOf(last.rx, row.optLong("download")), maxOf(last.tx, row.optLong("upload")))
            current[id] = now
            totals.add(PREFIX + owner, Usage(now.rx - last.rx, now.tx - last.tx))
        }
        previous = current
    }

    companion object {
        // Namespace distinct from outbound type names in the existing private usage file.
        const val PREFIX = "app:"
    }
}
