package io.nekohasekai.sagernet.alink

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.PersistableBundle
import android.graphics.Typeface
import android.widget.LinearLayout
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.aidl.ISagerNetService
import io.nekohasekai.sagernet.ui.LogTail
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import moe.matsuri.nb4a.utils.CoreLog
import moe.matsuri.nb4a.utils.LogRedactor
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

internal class AlinkJournal(private val context: Context) {
    private val tail = LogTail(CoreLog.file, 96 * 1024)
    private val lines = ArrayDeque<String>()
    private val responses = LinkedHashMap<String, String>()
    private val labels = HashMap<String, String>()
    private val stampedLine = Regex("""^\d{4}/\d{2}/\d{2} \d{2}:\d{2}:\d{2} """)
    private val redactor = LogRedactor(hideDestinations = false, keepAddresses = true)
    private val timestamp = DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm:ss", Locale.US).withZone(ZoneId.systemDefault())
    private var snapshot: String? = null
    private var logView: android.widget.TextView? = null
    private var summary: android.widget.TextView? = null
    private var connections: LinearLayout? = null

    fun attach(ui: AlinkSurface, body: LinearLayout, copy: () -> Unit) = with(ui) {
        body.add(text(context.getString(R.string.alink_journal_scope), 12, AlinkPalette.muted), 8)
        body.add(button(context.getString(R.string.alink_journal_copy), primary = true, click = copy), 10)
        summary = label(context.getString(R.string.alink_journal_connections)).also { body.add(it, 16) }
        connections = column().also { body.add(it, 8) }
        body.add(label(context.getString(R.string.alink_journal_events)), 15)
        logView = text("", 11, AlinkPalette.ink).apply {
            typeface = Typeface.MONOSPACE
            setTextIsSelectable(true)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = glass(LiquidShape.PANEL)
        }.also { body.add(it, 8) }
        renderConnections(ui)
        renderLog()
    }

    fun detach() {
        snapshot = null
        logView = null
        summary = null
        connections = null
    }

    suspend fun follow(ui: AlinkSurface, service: () -> ISagerNetService?) {
        while (true) {
            val binder = service()
            val batch = withContext(Dispatchers.IO) { tail.poll() }
            if (batch != null) {
                tail.commit(batch)
                if (batch.lines.isNotEmpty()) {
                    for (line in batch.lines) {
                        if (lines.size >= 65) lines.removeFirst()
                        lines.addLast(line.take(1200))
                    }
                    renderLog()
                }
            }
            val latest = withContext(Dispatchers.IO) {
                runCatching { binder?.connectionJournal() }.getOrNull()
            }
            if (latest != snapshot) {
                snapshot = latest
                renderConnections(ui)
            }
            delay(1_000)
        }
    }

    private fun renderLog() {
        logView?.text = if (lines.isEmpty()) context.getString(R.string.alink_journal_empty)
        else lines.asReversed().joinToString("\n") { redactor.redact(it) }
    }

    private fun renderConnections(ui: AlinkSurface) = with(ui) {
        val target = connections ?: return@with
        val data = snapshot?.let { runCatching { JSONObject(it) }.getOrNull() }
        val rows = data?.optJSONArray("rows")
        val visible = minOf(20, rows?.length() ?: 0)
        summary?.text = context.getString(R.string.alink_journal_total, visible, data?.optInt("count") ?: 0)
        for (index in 0 until visible) {
            val row = rows?.optJSONObject(index) ?: continue
            val process = row.optString("processPath")
            val packages = process.substringBefore(" (").ifBlank { process }
            val appLabel = packages.takeIf { '.' in it && ',' !in it }?.let { pkg ->
                labels.getOrPut(pkg) {
                    val manager = context.packageManager
                    runCatching { manager.getApplicationLabel(manager.getApplicationInfo(pkg, 0)).toString() }
                        .getOrDefault(pkg)
                }
            } ?: process.ifBlank { context.getString(R.string.alink_journal_owner_unknown) }
            val ip = endpoint(row.optString("destinationIP"), row.optString("destinationPort"))
            val host = endpoint(row.optString("host"), row.optString("destinationPort"))
            val destination = listOf(host, ip).filter(String::isNotBlank).distinct().joinToString(" · ")
            val source = endpoint(row.optString("sourceIP"), row.optString("sourcePort"))
            val rx = row.optLong("rx")
            val ready = context.getString(if (rx > 0) R.string.alink_journal_received else R.string.alink_journal_no_response)
            val transfer = context.getString(R.string.alink_journal_bytes, rx, row.optLong("tx"))
            val route = row.optString("route")
            val detail = listOf(
                process.takeIf { it != appLabel }.orEmpty(),
                "${row.optString("network").uppercase(Locale.ROOT)}  $source → $destination",
                listOf(row.optString("type"), route, row.optString("rule")).filter(String::isNotBlank).joinToString(" · "),
                "$ready · $transfer",
            ).filter(String::isNotBlank).joinToString("\n")
            val title = "$appLabel · $destination"
            val value = "$title\n$detail"
            val existing = target.getChildAt(index) as? android.widget.TextView
            if (existing == null) target.add(text(value, 12, AlinkPalette.ink).apply {
                setPadding(dp(12), dp(9), dp(12), dp(9))
                background = glass(LiquidShape.PANEL)
                setTextIsSelectable(true)
            }, 6) else if (existing.text != value) existing.text = value
            if (rx > 0) {
                val id = row.optString("id")
                if (id !in responses) {
                    if (responses.size >= 500) responses.remove(responses.keys.first())
                    responses[id] = "${timestamp.format(Instant.now())} $title · ${detail.replace('\n', ' ')}"
                }
            }
        }
        if (target.childCount > visible) target.removeViews(visible, target.childCount - visible)
    }

    private fun endpoint(address: String, port: String): String {
        if (address.isBlank() || address == "<nil>") return ""
        if (port.isBlank() || port == "0") return address
        return if (':' in address) "[$address]:$port" else "$address:$port"
    }

    suspend fun copy(minutes: Int): Int {
        val observed = responses.values.toList()
        val text = withContext(Dispatchers.IO) {
            val cutoff = timestamp.format(Instant.now().minusSeconds(minutes * 60L))
            val previous = if (CoreLog.previousFile.exists()) String(CoreLog.readPrevious()) else ""
            val logs = sequenceOf(previous, String(CoreLog.read(0))).flatMap { it.lineSequence() }
            val events = (logs + observed.asSequence())
                .filter { stampedLine.containsMatchIn(it) && it.substring(0, 19) >= cutoff }
                .toList().sorted()
            if (events.isEmpty()) return@withContext "" to false
            val newest = ArrayDeque<String>()
            var length = 0
            for (event in events.asReversed()) {
                val line = redactor.redact(event.take(2400))
                if (length + line.length + 1 > 110_000) break
                newest.addFirst(line)
                length += line.length + 1
            }
            newest.joinToString("\n") to (newest.size < events.size)
        }
        if (text.first.isEmpty()) return R.string.alink_journal_empty_period
        val clip = ClipData.newPlainText(context.getString(R.string.alink_journal), text.first)
        clip.description.extras = PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
        return runCatching {
            context.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
            if (text.second) R.string.alink_journal_copied_partial else R.string.alink_journal_copied
        }.getOrDefault(R.string.alink_journal_copy_failed)
    }
}
