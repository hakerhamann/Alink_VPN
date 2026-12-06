package io.nekohasekai.sagernet.alink

import android.content.Context
import android.text.format.Formatter
import android.view.View
import android.widget.LinearLayout
import io.nekohasekai.sagernet.R

internal class ZenStatsPanel(
    private val context: Context,
    zen: ZenSurface,
    body: LinearLayout,
    private val traffic: ZenSessionTraffic,
) {
    private val chart = zenTrafficChart(context, traffic)
    private val totals = zen.text("", 15, strong = true)
    private val empty = zen.text(context.getString(R.string.zen_home_no_session), 14, ZenPalette.secondary)
    private var renderedTime = 0L

    init {
        with(zen) {
            body.add(cardContainer().apply {
                add(label(context.getString(R.string.zen_stage_session)))
                add(empty, 10)
                add(totals, 10)
                add(chart, 12, 180)
            }, 18)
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
