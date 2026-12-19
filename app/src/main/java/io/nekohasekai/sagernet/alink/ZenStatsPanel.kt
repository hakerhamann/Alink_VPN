package io.nekohasekai.sagernet.alink

import android.content.Context
import android.text.format.Formatter
import android.view.View
import android.widget.LinearLayout
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.bg.Usage
import io.nekohasekai.sagernet.outbound.OutboundFactory

internal class ZenStatsPanel(
    private val context: Context,
    private val zen: ZenSurface,
    body: LinearLayout,
    private val traffic: ZenSessionTraffic,
) {
    private val chart = zenTrafficChart(context, traffic)
    private val totals = zen.text("", 15, strong = true)
    private val empty = zen.text(context.getString(R.string.zen_home_no_session), 14, ZenPalette.secondary)
    private var renderedTime = 0L
    private val history = zen.column()
    private var previous: Map<String, Usage>? = null
    private val cards = mutableMapOf<String, UsageCard>()

    private inner class UsageCard(title: String) {
        private val amount = zen.text("", 18, strong = true)
        private val elapsed = zen.text("", 16, strong = true)
        private val down = zen.text("", 15, ZenPalette.success, true)
        private val up = zen.text("", 15, ZenPalette.accent, true)
        val view = with(zen) {
            cardContainer().apply {
                add(label(title))
                add(text(context.getString(R.string.usage_total), 12, ZenPalette.secondary), 10)
                add(amount, 2)
                add(paired(
                    column().apply {
                        add(text("↓ " + context.getString(R.string.zen_home_received), 12, ZenPalette.secondary))
                        add(down, 3)
                    },
                    column().apply {
                        add(text("↑ " + context.getString(R.string.zen_home_sent), 12, ZenPalette.secondary))
                        add(up, 3)
                    },
                ), 12)
                add(View(context).apply { setBackgroundColor(ZenPalette.edge) }, 12, 1)
                add(text(context.getString(R.string.usage_time), 12, ZenPalette.secondary), 10)
                add(elapsed, 2)
            }
        }

        fun bind(usage: Usage) {
            amount.text = Formatter.formatShortFileSize(context, usage.rx + usage.tx)
            down.text = Formatter.formatShortFileSize(context, usage.rx)
            up.text = Formatter.formatShortFileSize(context, usage.tx)
            elapsed.text = ZenDashboard.formatDuration(usage.millis / 1000)
        }
    }

    fun renderHistory(rows: Map<String, Usage>) = with(zen) {
        if (previous == rows) return@with
        if (previous?.keys != rows.keys) {
            history.removeAllViews()
            cards.clear()
            fun insert(key: String, title: String) {
                val card = UsageCard(title)
                cards[key] = card
                history.add(card.view, 10)
            }
            insert("", context.getString(R.string.usage_all))
            history.add(text(context.getString(R.string.usage_note), 12, ZenPalette.secondary), 10)
            history.add(label(context.getString(R.string.usage_protocols)), 18)
            if (rows.isEmpty()) history.add(text(context.getString(R.string.usage_missing), 14, ZenPalette.secondary), 10)
            for (type in rows.keys.sorted()) {
                val title = if (type == "autoselector") context.getString(R.string.usage_auto)
                    else OutboundFactory.newByType(type).displayType().ifBlank { type.uppercase() }
                insert(type, title)
            }
        }
        cards.getValue("").bind(rows.values.fold(Usage(), Usage::plus))
        rows.forEach { (type, usage) ->
            if (previous?.get(type) != usage) cards.getValue(type).bind(usage)
        }
        previous = rows
    }

    init {
        with(zen) {
            body.add(cardContainer().apply {
                add(label(context.getString(R.string.zen_stage_session)))
                add(empty, 10)
                add(totals, 10)
                add(chart, 12, 180)
            }, 18)
            history.add(text(context.getString(R.string.usage_wait), 13, ZenPalette.secondary), 12)
            body.add(history, 6)
        }
    }

    fun render(active: Boolean, seconds: Long) {
        empty.visibility = if (active) View.GONE else View.VISIBLE
        totals.visibility = if (active) View.VISIBLE else View.GONE
        chart.visibility = if (active && traffic.history.size >= 2) View.VISIBLE else View.GONE
        if (!active) {
            renderedTime = 0L
            return
        }
        val value = context.getString(
            R.string.zen_stats_totals,
            traffic.received?.let { Formatter.formatShortFileSize(context, it) } ?: "—",
            traffic.sent?.let { Formatter.formatShortFileSize(context, it) } ?: "—",
            ZenDashboard.formatDuration(seconds),
        )
        if (totals.text != value) totals.text = value
        if (chart.visibility == View.VISIBLE && traffic.history.latestTime != renderedTime) {
            renderedTime = traffic.history.latestTime
            chart.invalidate()
        }
    }
}
