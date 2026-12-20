package io.nekohasekai.sagernet.bg

import android.os.SystemClock
import android.util.AtomicFile
import io.nekohasekai.sagernet.database.SagerDatabase
import io.nekohasekai.sagernet.ktx.app
import org.json.JSONObject
import java.io.File

/** Only protocol identifiers, app package names and counters cross the process boundary. */
internal data class Usage(val rx: Long = 0, val tx: Long = 0, val millis: Long = 0) {
    operator fun plus(other: Usage) = Usage(rx + other.rx, tx + other.tx, millis + other.millis)
}

internal class ProtocolTotals {
    private val rows = mutableMapOf<String, Usage>()

    @Synchronized
    fun add(type: String, delta: Usage) {
        if (delta == Usage()) return
        rows[type] = (rows[type] ?: Usage()) + delta
    }

    @Synchronized
    fun encode(): String = JSONObject().apply {
        rows.forEach { (type, usage) ->
            put(type, JSONObject().put("rx", usage.rx).put("tx", usage.tx).put("ms", usage.millis))
        }
    }.toString()

    companion object {
        fun decode(raw: String): Map<String, Usage> {
            val root = JSONObject(raw)
            return root.keys().asSequence().associateWith { key ->
                val row = root.getJSONObject(key)
                Usage(row.getLong("rx"), row.getLong("tx"), row.getLong("ms"))
            }
        }
    }
}

/** Parallel streams each earn their bytes. Only the selected route earns elapsed connection time. */
internal class ProtocolSession(
    private val protocols: Map<String, String>,
    private val totals: ProtocolTotals,
) {
    private var selected = protocols.values.distinct().singleOrNull() ?: "autoselector"
    private var since: Long? = null

    @Synchronized
    fun connected(now: Long) {
        if (since == null) since = now
    }

    @Synchronized
    fun select(tag: String, now: Long) {
        val next = protocols[tag] ?: return
        tick(now)
        selected = next
    }

    @Synchronized
    fun tick(now: Long) {
        val start = since ?: return
        if (now <= start) return
        totals.add(selected, Usage(millis = now - start))
        since = now
    }

    @Synchronized
    fun stop(now: Long) {
        tick(now)
        since = null
    }

    fun traffic(tag: String, rx: Long, tx: Long) {
        val type = protocols[tag] ?: return
        totals.add(type, Usage(rx.coerceAtLeast(0), tx.coerceAtLeast(0)))
    }
}

/** The VPN process is the only writer. Disk I/O never runs under the selector or clock lock. */
internal object UsageHistory {
    val totals = ProtocolTotals()
    private val file by lazy { AtomicFile(File(app.noBackupFilesDir, "protocol-usage-v1.json")) }
    private var loaded = false
    private var lastSaved: Long? = null

    private fun load() {
        if (loaded) return
        if (file.baseFile.exists() || File(file.baseFile.path + ".bak").exists()) {
            ProtocolTotals.decode(file.readFully().decodeToString()).forEach(totals::add)
        } else {
            // Previous releases credited both the pool member and the selector. Never sum both.
            SagerDatabase.proxyDao.trafficByProtocol().forEach { totals.add(it.type, Usage(it.rx, it.tx)) }
        }
        loaded = true
    }

    @Synchronized
    fun snapshot(): String = try {
        load()
        totals.encode()
    } catch (_: Exception) {
        ""
    }

    @Synchronized
    fun checkpoint(force: Boolean = false) {
        val now = SystemClock.elapsedRealtime()
        if (!force && lastSaved?.let { now - it < 30_000 } == true) return
        try {
            load()
            val out = file.startWrite()
            try {
                out.write(totals.encode().encodeToByteArray())
                file.finishWrite(out)
                lastSaved = now
            } catch (e: Exception) {
                file.failWrite(out)
                throw e
            }
        } catch (_: Exception) {
            // A storage error must not stop forwarding. Keep counters in memory for the next checkpoint.
        }
    }
}
