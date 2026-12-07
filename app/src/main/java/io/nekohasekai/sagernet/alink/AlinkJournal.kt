package io.nekohasekai.sagernet.alink

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.os.PersistableBundle
import android.text.Layout
import android.util.LruCache
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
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
    private data class AppIdentity(val label: String, val icon: Drawable?)
    private data class AppCard(val container: LinearLayout, val rows: LinearLayout)
    private data class OwnerConnections(val owner: JournalOwner, val identity: AppIdentity, val rows: List<JSONObject>)
    private data class Connections(val payload: String, val shown: Int, val count: Int, val groups: List<OwnerConnections>)

    private val identities = LruCache<JournalOwner, AppIdentity>(96)
    private val cards = LinkedHashMap<JournalOwner, AppCard>()
    private val stampedLine = Regex("""^\d{4}/\d{2}/\d{2} \d{2}:\d{2}:\d{2} """)
    private val redactor = LogRedactor(hideDestinations = false, keepAddresses = true)
    private val timestamp = DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm:ss", Locale.US).withZone(ZoneId.systemDefault())
    private var snapshot: Connections? = null
    private var logView: TextView? = null
    private var summary: TextView? = null
    private var connections: LinearLayout? = null

    fun attach(ui: ZenSurface, body: LinearLayout, copy: () -> Unit) = with(ui) {
        body.add(text(context.getString(R.string.alink_journal_scope), 12, ZenPalette.secondary), 8)
        body.add(button(context.getString(R.string.alink_journal_copy), primary = true, click = copy), 10)
        summary = label(context.getString(R.string.alink_journal_connections)).also { body.add(it, 16) }
        cards.clear()
        connections = column().also { body.add(it, 8) }
        body.add(label(context.getString(R.string.alink_journal_events)), 15)
        logView = text("", 11, ZenPalette.ink).apply {
            typeface = Typeface.MONOSPACE
            setTextIsSelectable(true)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = cardBackground()
        }.also { body.add(it, 8) }
        renderConnections(ui)
        renderLog()
    }

    fun detach() {
        snapshot = null
        logView = null
        summary = null
        connections = null
        cards.clear()
    }

    suspend fun follow(ui: ZenSurface, service: () -> ISagerNetService?) {
        while (true) {
            val binder = service()
            val previous = snapshot
            val (log, latest) = withContext(Dispatchers.IO) {
                val batch = tail.poll()?.let {
                    it to it.lines.takeLast(MAX_RECENT_LINES).map { line -> redactor.redact(line.take(1200)) }
                }
                val payload = runCatching { binder?.connectionJournal() }.getOrNull()
                batch to if (payload == previous?.payload) previous else payload?.let(::parseConnections)
            }
            if (log != null) {
                val (batch, newLines) = log
                tail.commit(batch)
                if (newLines.isNotEmpty()) {
                    for (line in newLines) {
                        if (lines.size >= MAX_RECENT_LINES) lines.removeFirst()
                        lines.addLast(line)
                    }
                    renderLog()
                }
            }
            if (latest !== snapshot) {
                snapshot = latest
                renderConnections(ui)
            }
            delay(1_000)
        }
    }

    private fun renderLog() {
        logView?.text = if (lines.isEmpty()) context.getString(R.string.alink_journal_empty)
        else lines.asReversed().joinToString("\n")
    }

    private fun parseConnections(payload: String): Connections? {
        val data = runCatching { JSONObject(payload) }.getOrNull() ?: return null
        val rows = data.optJSONArray("rows")
        val active = (0 until (rows?.length() ?: 0)).mapNotNull { rows?.optJSONObject(it) }
        val groups = active.groupBy { JournalOwner.fromTracker(it.optString("processPath")) }
            .map { (owner, connections) -> OwnerConnections(owner, identity(owner), connections) }
        return Connections(payload, active.size, data.optInt("count"), groups)
    }

    private fun renderConnections(ui: ZenSurface) = with(ui) {
        val target = connections ?: return@with
        val current = snapshot
        val groups = current?.groups.orEmpty()
        val owners = groups.mapTo(HashSet()) { it.owner }
        summary?.text = context.getString(R.string.alink_journal_total, current?.shown ?: 0, current?.count ?: 0)

        val stopped = cards.keys.filterNot(owners::contains)
        stopped.forEach { owner -> target.removeView(cards.remove(owner)?.container) }
        for ((owner, identity, group) in groups) {
            val card = cards.getOrPut(owner) {
                appCard(ui, identity, owner.packageName).also { target.add(it.container, 9) }
            }
            for ((index, row) in group.withIndex()) {
                val value = connectionText(row, identity.label)
                val existing = card.rows.getChildAt(index) as? TextView
                if (existing == null) {
                    card.rows.add(text(value, 12).apply {
                        wrapJournalText()
                        setPadding(dp(11), dp(8), dp(11), dp(8))
                        background = box(ZenPalette.raised, 12, ZenPalette.edge)
                        setTextIsSelectable(true)
                    }, 7)
                } else if (existing.text != value) {
                    existing.text = value
                }
            }
            if (card.rows.childCount > group.size) {
                card.rows.removeViews(group.size, card.rows.childCount - group.size)
            }
        }
    }

    private fun identity(owner: JournalOwner): AppIdentity {
        identities.get(owner)?.let { return it }
        val manager = context.packageManager
        val pkg = owner.packageName
        val identity = if (pkg != null) runCatching {
            val info = manager.getApplicationInfo(pkg, 0)
            AppIdentity(manager.getApplicationLabel(info).toString().ifBlank { pkg }, manager.getApplicationIcon(info))
        }.getOrElse { AppIdentity(pkg, null) } else {
            AppIdentity(owner.process.ifBlank { context.getString(R.string.alink_journal_owner_unknown) }, null)
        }
        identities.put(owner, identity)
        return identity
    }

    private fun appCard(ui: ZenSurface, identity: AppIdentity, pkg: String?): AppCard = with(ui) {
        val details = column()
        val card = column().apply {
            setPadding(dp(13), dp(12), dp(13), dp(12))
            background = cardBackground()
            add(row().apply {
                gravity = Gravity.TOP
                addView(FrameLayout(context).apply {
                    background = box(ZenPalette.raised, 11, ZenPalette.edge)
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                    val artwork = identity.icon?.let { drawable ->
                        ImageView(context).apply {
                            scaleType = ImageView.ScaleType.FIT_CENTER
                            setImageDrawable(drawable.constantState?.newDrawable(context.resources) ?: drawable)
                        }
                    } ?: icon(AlinkIcon.SMARTPHONE)
                    val size = dp(if (identity.icon == null) 20 else 32)
                    addView(artwork, FrameLayout.LayoutParams(size, size, Gravity.CENTER))
                }, LinearLayout.LayoutParams(dp(40), dp(40)))
                addView(column().apply {
                    add(text(identity.label, 15, strong = true).apply { wrapJournalText() })
                    if (pkg != null && pkg != identity.label) {
                        add(text(pkg, 11, ZenPalette.secondary).apply { wrapJournalText() }, 3)
                    }
                }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(10) })
            })
            add(details, 3)
        }
        AppCard(card, details)
    }

    private fun TextView.wrapJournalText() {
        setHorizontallyScrolling(false)
        includeFontPadding = true
        breakStrategy = Layout.BREAK_STRATEGY_SIMPLE
        hyphenationFrequency = Layout.HYPHENATION_FREQUENCY_NONE
    }

    private fun connectionText(row: JSONObject, appLabel: String): String {
        val port = row.optString("destinationPort")
        val ip = endpoint(row.optString("destinationIP"), port)
        val host = endpoint(row.optString("host"), port)
        val destination = listOf(host, ip).filter(String::isNotBlank).distinct().joinToString(" · ")
        val source = endpoint(row.optString("sourceIP"), row.optString("sourcePort"))
        val rx = row.optLong("rx")
        val ready = context.getString(if (rx > 0) R.string.alink_journal_received else R.string.alink_journal_no_response)
        val transfer = context.getString(R.string.alink_journal_bytes, rx, row.optLong("tx"))
        val route = listOf(row.optString("type"), row.optString("route"), row.optString("rule"))
            .filter(String::isNotBlank).joinToString(" · ")
        val network = row.optString("network").uppercase(Locale.ROOT)
        val detail = listOf(
            listOf(network, source).filter(String::isNotBlank).joinToString("  "),
            route,
            "$ready · $transfer",
        ).filter(String::isNotBlank).joinToString("\n")
        val id = row.optString("id")
        if (rx > 0 && id.isNotBlank() && id !in responses) {
            if (responses.size >= 500) responses.remove(responses.keys.first())
            val process = row.optString("processPath").takeUnless { it == appLabel }.orEmpty()
            val event = listOf(appLabel, process, destination, detail.replace('\n', ' '))
                .filter(String::isNotBlank).joinToString(" · ")
            responses[id] = "${timestamp.format(Instant.now())} $event"
        }
        return listOf(destination, detail).filter(String::isNotBlank).joinToString("\n")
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
    private companion object {
        const val MAX_RECENT_LINES = 65
    }
}
