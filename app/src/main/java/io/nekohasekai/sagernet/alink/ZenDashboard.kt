package io.nekohasekai.sagernet.alink

import android.animation.ValueAnimator
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.format.Formatter
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.ViewCompat
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.database.ProxyEntity
import io.nekohasekai.sagernet.route.AlinkTrafficMode
import io.nekohasekai.sagernet.route.AlinkTrafficPlan
import io.nekohasekai.sagernet.widget.LiveChartView
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.ceil

internal enum class LiquidDirection {
    RU, GLOBAL;

    fun flag(country: String?) = (if (this == RU) "RU" else country)?.let { ProxyEntity.countryFlag(it) }
    fun label(country: String?) = flag(country)?.let { "$it $name" } ?: name
}

internal data class LinkDashboardState(
    val scene: LinkScene,
    val subtitle: String,
    val buttonText: String,
    val actionEnabled: Boolean,
    val automaticServer: Boolean,
    val protocol: String?,
    val serverName: String?,
    val serverGroup: String?,
    val traffic: AlinkTrafficPlan,
    val appIcons: List<ZenRoutingIcon>,
    val animateActive: Boolean,
    val receiving: Long,
    val sending: Long,
    val ping: Int?,
    val pingIncludesSetup: Boolean,
    val seconds: Long,
    val ru: DirectionHealth,
    val global: DirectionHealth,
    val ruExit: String? = null,
    val globalExit: String? = null,
    val globalCountry: String? = null,
    val localIp: String? = null,
    val sessionActive: Boolean = false,
)

internal class ZenDashboard(
    private val context: Context,
    private val ui: ZenSurface,
    body: LinearLayout,
    toggle: () -> Unit,
    servers: () -> Unit,
    direction: (LiquidDirection) -> Unit,
    routing: () -> Unit,
    analytics: () -> Unit,
    private val traffic: ZenSessionTraffic,
) {
    private val emptyValue = "—"
    private val enso = ZenEnso(context, ui, toggle)
    private val status = ui.display("", 25).apply {
        gravity = Gravity.CENTER
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }
    private val subtitle = ui.text("", 13, ZenPalette.secondary).apply { gravity = Gravity.CENTER }
    private val ruBadge = FrameLayout(context)
    private val globalBadge = FrameLayout(context)
    private val ruLabel = ui.text(LiquidDirection.RU.label(null), 14, strong = true)
    private val globalLabel = ui.text(LiquidDirection.GLOBAL.name, 14, strong = true)
    private val serverTitle = ui.text("", 14, strong = true)
    private val protocolLabel = ui.text("", 12, ZenPalette.secondary)
    private val routingTitle = ui.text("", 14, strong = true)
    private val routingSummary = ui.column()
    private val received = metricValue(ZenPalette.success)
    private val sent = metricValue(ZenPalette.accent)
    private val latency = metricValue()
    private val duration = metricValue()
    private val receiveSpeed = metricValue(ZenPalette.success)
    private val sendSpeed = metricValue(ZenPalette.accent)
    private val localIp = ui.text(emptyValue, 12, ZenPalette.secondary)
    private val exits = ui.text(emptyValue, 12, ZenPalette.secondary)
    private val noSession = ui.text(context.getString(R.string.zen_home_no_session), 13, ZenPalette.secondary).apply {
        minimumHeight = ui.dp(76)
        gravity = Gravity.CENTER
        setPadding(ui.dp(12), ui.dp(10), ui.dp(12), ui.dp(10))
        background = GradientDrawable().apply {
            cornerRadius = ui.dp(11).toFloat()
            setStroke(ui.dp(1), ZenPalette.edge, ui.dp(3).toFloat(), ui.dp(2).toFloat())
        }
    }
    private val chart = zenTrafficChart(context, traffic)
    private val chartContainer = ui.column().apply {
        addView(chart, LinearLayout.LayoutParams(-1, ui.dp(105)))
        val legend = ui.row().apply {
            gravity = Gravity.CENTER
            addView(legendKey(R.string.liquid_download, ZenPalette.success), weight())
            addView(legendKey(R.string.liquid_upload, ZenPalette.accent), weight())
        }
        addView(legend)
    }
    private val rateMetrics = paired(
        metric(R.string.zen_home_speed_down, AlinkIcon.DOWNLOAD, receiveSpeed),
        metric(R.string.zen_home_speed_up, AlinkIcon.ARROW_UP, sendSpeed),
    )
    private var previous: LinkDashboardState? = null
    private var previousSampleMs = -1L

    init {
        with(ui) {
            body.addView(enso, LinearLayout.LayoutParams(dp(148), dp(148)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                topMargin = dp(55)
            })
            body.add(status, 4)
            body.add(subtitle, 6)
            body.add(cardContainer().apply {
                add(paired(
                    directionTile(ruLabel, ruBadge) { direction(LiquidDirection.RU) },
                    directionTile(globalLabel, globalBadge) { direction(LiquidDirection.GLOBAL) },
                    divider = true,
                ))
            }, 18)

            body.add(cardContainer().apply {
                add(navigableRow(serverTitle, protocolLabel, AlinkIcon.GLOBE, servers))
                add(rule(), height = 1)
                add(navigableRow(routingTitle, routingSummary, AlinkIcon.TUNE, routing))
            }, 12)
            body.add(cardContainer().apply {
                add(heading(R.string.zen_home_session_stats, AlinkIcon.SIGNAL))
                add(rule(), 8, 1)
                add(noSession, 10)
                add(chartContainer, 10)
                add(navigableRow(text(context.getString(R.string.zen_home_local_ip), 14, strong = true),
                    localIp, AlinkIcon.SMARTPHONE))
                add(rule(), height = 1)
                add(navigableRow(text(context.getString(R.string.zen_home_exit), 14, strong = true),
                    exits, AlinkIcon.SHIELD))
            }, 12)
            body.add(cardContainer().apply {
                add(heading(R.string.zen_home_traffic, AlinkIcon.SIGNAL, analytics))
                add(rule(), 8, 1)
                add(paired(
                    metric(R.string.zen_home_received, AlinkIcon.DOWNLOAD, received),
                    metric(R.string.zen_home_sent, AlinkIcon.ARROW_UP, sent),
                ), 8)
                add(paired(
                    metric(R.string.liquid_latency, AlinkIcon.SIGNAL, latency),
                    metric(R.string.zen_home_session, AlinkIcon.CLOCK, duration),
                ), 9)
                add(rateMetrics, 9)
            }, 12)
        }
    }

    fun render(model: LinkDashboardState) {
        val current = previous
        val sampleMs = traffic.history.latestTime
        if (current == model && previousSampleMs == sampleMs) return
        val sampleChanged = previousSampleMs != sampleMs
        previousSampleMs = sampleMs
        previous = model

        val scene = model.scene
        if (current?.scene != scene) {
            status.setText(when (scene) {
                LinkScene.OFF -> R.string.zen_home_off
                LinkScene.ACTIVE -> R.string.zen_home_on
                LinkScene.VERIFYING -> R.string.zen_home_tunnel_established
                LinkScene.CONNECTING -> R.string.alink_connecting
                LinkScene.DEGRADED -> R.string.liquid_degraded
                LinkScene.SWITCHING -> R.string.alink_switching
                LinkScene.RECOVERING -> R.string.zen_home_recovery
                LinkScene.ERROR -> R.string.alink_ref_status_failed
                LinkScene.STOPPING -> R.string.alink_tunnel_stopping
            })
            enso.scene(scene, model.animateActive)
            ViewCompat.setStateDescription(enso, status.text)
        }
        subtitle.change(when {
            scene == LinkScene.OFF -> context.getString(R.string.zen_home_not_protected)
            scene == LinkScene.ACTIVE && model.ru == DirectionHealth.AVAILABLE && model.global == DirectionHealth.AVAILABLE ->
                context.getString(R.string.zen_home_verified)
            else -> model.subtitle
        })

        val buttonLabel = when (scene) {
            LinkScene.OFF -> context.getString(R.string.zen_home_connect)
            LinkScene.ACTIVE, LinkScene.DEGRADED -> context.getString(R.string.zen_home_disconnect)
            LinkScene.SWITCHING, LinkScene.RECOVERING -> context.getString(R.string.zen_home_stop)
            LinkScene.STOPPING -> context.getString(R.string.zen_home_stopping)
            else -> model.buttonText
        }
        enso.isEnabled = model.actionEnabled
        enso.contentDescription = buttonLabel

        val serverMode = context.getString(if (model.automaticServer) R.string.zen_home_auto else R.string.zen_home_manual)
        serverTitle.change(context.getString(R.string.zen_home_server_mode, serverMode))
        protocolLabel.change(listOfNotNull(
            model.serverName, context.getString(R.string.zen_home_protocol, model.protocol ?: emptyValue),
            model.serverGroup?.let { context.getString(R.string.zen_active_group, it) },
        ).joinToString("\n"))
        if (current?.traffic != model.traffic || current.appIcons != model.appIcons) {
            renderRouting(model.traffic, model.appIcons)
        }
        globalLabel.change(LiquidDirection.GLOBAL.label(model.globalCountry))
        if (current?.ru != model.ru || current.scene != scene) directionBadge(ruBadge, model.ru, scene)
        if (current?.global != model.global || current.scene != scene) directionBadge(globalBadge, model.global, scene)

        val active = model.sessionActive
        rateMetrics.visibility = if (active) View.VISIBLE else View.GONE
        received.change(if (active) amount(traffic.received) else emptyValue)
        sent.change(if (active) amount(traffic.sent) else emptyValue)
        latency.change(model.ping?.let { context.getString(R.string.alink_probe_ms, it) } ?: emptyValue)
        if (current?.pingIncludesSetup != model.pingIncludesSetup) {
            latency.tooltipText = if (model.pingIncludesSetup) context.getString(R.string.zen_latency_with_https_setup) else null
        }
        duration.change(if (active) formatDuration(model.seconds) else emptyValue)
        receiveSpeed.change(speed(model.receiving))
        sendSpeed.change(speed(model.sending))
        localIp.change(model.localIp ?: emptyValue)
        val ruExit = listOfNotNull(LiquidDirection.RU.flag(null), model.ruExit ?: emptyValue).joinToString(" ")
        val globalFlag = LiquidDirection.GLOBAL.flag(model.globalCountry)
        val globalExit = listOfNotNull(globalFlag, model.globalExit ?: emptyValue).joinToString(" ")
        exits.change(context.getString(R.string.zen_home_exit_values, ruExit, globalExit))

        val chartVisible = active && traffic.history.size >= 2
        chartContainer.visibility = if (chartVisible) View.VISIBLE else View.GONE
        noSession.visibility = if (chartVisible) View.GONE else View.VISIBLE
        if (chartVisible && (sampleChanged || current?.sessionActive != true)) {
            chart.contentDescription = context.getString(R.string.zen_home_graph_description, receiveSpeed.text, sendSpeed.text)
            if (ValueAnimator.areAnimatorsEnabled()) chart.invalidate() else chart.resetView()
        }
    }

    fun settleConnectionAnimation() = enso.settleAnimation()

    private fun renderRouting(traffic: AlinkTrafficPlan, apps: List<ZenRoutingIcon>) = with(ui) {
        val mode = traffic.mode
        val smart = mode == AlinkTrafficMode.AUTO
        val title = context.getString(if (smart) R.string.zen_home_auto else R.string.zen_home_manual)
        routingTitle.change(context.getString(R.string.zen_home_routing_mode, title))
        routingSummary.removeAllViews()
        if (smart && apps.isNotEmpty()) {
            routingSummary.add(row().apply {
                val appIcons = HorizontalScrollView(context).apply {
                    isHorizontalScrollBarEnabled = false
                    addView(row().apply {
                        for (app in apps) {
                            val image = app.drawable
                            val glyph = if (image == null) icon(AlinkIcon.SMARTPHONE) else ImageView(context).apply {
                                setImageDrawable(image.constantState?.newDrawable(resources)?.mutate() ?: image)
                                app.tint?.let { imageTintList = ColorStateList.valueOf(it) }
                            }
                            glyph.contentDescription = app.label
                            glyph.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
                            addView(glyph, LinearLayout.LayoutParams(dp(24), dp(24)).apply { marginEnd = -dp(3) })
                        }
                    })
                }
                addView(appIcons, weight())
                addView(text(context.getString(R.string.zen_home_via_vpn), 12, ZenPalette.secondary))
            })
            if (traffic.browsers.isEmpty()) {
                routingSummary.add(text(context.getString(R.string.zen_home_others_direct), 12, ZenPalette.secondary), 3)
            }
        } else {
            val summary = when (mode) {
                AlinkTrafficMode.AUTO -> R.string.zen_home_smart_empty
                AlinkTrafficMode.MANUAL -> R.string.zen_home_manual_apps
                AlinkTrafficMode.FULL -> R.string.alink_ref_full_info
                AlinkTrafficMode.DOMAIN -> R.string.zen_home_domains
            }
            if (!smart || traffic.browsers.isEmpty()) {
                routingSummary.add(text(context.getString(summary), 12, ZenPalette.secondary))
            }
        }
        if (smart && traffic.browsers.isNotEmpty()) {
            routingSummary.add(text(context.getString(R.string.alink_browser_split), 12, ZenPalette.secondary), 3)
        }
    }

    private fun metricValue(color: Int = ZenPalette.ink) = ui.text(emptyValue, 20, color, true).apply {
        fontFeatureSettings = "tnum"
    }

    private fun metric(label: Int, image: AlinkIcon, value: TextView) = ui.column().apply {
        minimumHeight = ui.dp(76)
        background = ui.box(ZenPalette.raised, 11, ZenPalette.edge)
        setPadding(ui.dp(10), ui.dp(10), ui.dp(10), ui.dp(10))
        with(ui) {
            add(row().apply {
                addView(text(context.getString(label), 12, ZenPalette.secondary), weight())
                addView(icon(image, ZenPalette.secondary), LinearLayout.LayoutParams(dp(16), dp(16)))
            })
            add(value, 5)
        }
    }

    private fun paired(first: View, second: View, divider: Boolean = false) = ui.row().apply {
        gravity = Gravity.TOP
        addView(first, weight())
        if (divider) {
            addView(rule(), LinearLayout.LayoutParams(ui.dp(1), -1))
        }
        addView(second, weight().apply { if (!divider) marginStart = ui.dp(9) })
    }

    private fun directionTile(label: TextView, badge: FrameLayout, click: () -> Unit) = ui.column().apply {
        gravity = Gravity.CENTER_HORIZONTAL
        minimumHeight = ui.dp(48)
        with(ui) {
            add(label.apply { gravity = Gravity.CENTER })
            add(badge, 6)
        }
        action(click)
    }

    private fun directionBadge(container: FrameLayout, health: DirectionHealth, scene: LinkScene) {
        val inactive = scene == LinkScene.OFF || scene == LinkScene.STOPPING
        val (label, tone) = when {
            inactive -> emptyValue to ZenTone.NEUTRAL
            health == DirectionHealth.AVAILABLE -> context.getString(R.string.liquid_direction_available) to ZenTone.SUCCESS
            health == DirectionHealth.UNAVAILABLE -> context.getString(R.string.zen_home_unavailable) to ZenTone.WARNING
            health == DirectionHealth.CHECKING || scene == LinkScene.CONNECTING || scene == LinkScene.SWITCHING ->
                context.getString(R.string.zen_home_checking) to ZenTone.NEUTRAL
            else -> context.getString(R.string.liquid_direction_unknown) to ZenTone.NEUTRAL
        }
        container.removeAllViews()
        container.addView(ui.statusBadge(label, tone), FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
    }

    private fun heading(title: Int, image: AlinkIcon, details: (() -> Unit)? = null) = ui.row().apply {
        with(ui) {
            addView(icon(image, ZenPalette.ink), LinearLayout.LayoutParams(dp(21), dp(21)).apply { marginEnd = dp(8) })
            addView(display(context.getString(title), 17), weight())
            if (details != null) {
                addView(text(context.getString(R.string.zen_home_details), 12, ZenPalette.accent, strong = true).apply {
                    minimumHeight = dp(48)
                    gravity = Gravity.CENTER
                    setPadding(dp(8), 0, 0, 0)
                    action(details)
                })
            }
        }
    }

    private fun navigableRow(title: TextView, value: View, image: AlinkIcon, click: (() -> Unit)? = null) = ui.row().apply {
        with(ui) {
            minimumHeight = dp(54)
            setPadding(0, dp(8), 0, dp(8))
            addView(icon(image, ZenPalette.secondary), LinearLayout.LayoutParams(dp(23), dp(23)).apply { marginEnd = dp(10) })
            addView(column().apply {
                add(title)
                add(value, 3)
            }, weight())
            if (click != null) {
                addView(icon(AlinkIcon.CHEVRON), LinearLayout.LayoutParams(dp(17), dp(17)).apply { marginStart = dp(6) })
                action(click)
            }
        }
    }

    private fun legendKey(label: Int, color: Int) = ui.row().apply {
        gravity = Gravity.CENTER
        addView(View(context).apply { background = ui.box(color, 8) },
            LinearLayout.LayoutParams(ui.dp(6), ui.dp(6)).apply { marginEnd = ui.dp(5) })
        addView(ui.text(context.getString(label), 12, ZenPalette.secondary))
    }

    private fun amount(bytes: Long?) = bytes?.let { Formatter.formatShortFileSize(context, it) } ?: emptyValue
    private fun speed(rate: Long) = if (rate < 0) emptyValue
        else context.getString(R.string.alink_ref_speed_value, ZenSessionTraffic.kbit(rate))
    private fun rule() = View(context).apply { setBackgroundColor(ZenPalette.edge) }
    private fun weight() = LinearLayout.LayoutParams(0, -2, 1f)

    private fun TextView.change(value: CharSequence) {
        if (text != value) text = value
    }

    private fun View.action(click: () -> Unit) {
        isFocusable = true
        foreground = RippleDrawable(ColorStateList.valueOf(0x16A72B26), null, ui.box(ZenPalette.ink, 10))
        setOnClickListener {
            performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            click()
        }
    }

    companion object {
        fun formatDuration(seconds: Long): String {
            val elapsed = seconds.coerceAtLeast(0)
            return "%02d:%02d:%02d".format(Locale.ROOT, elapsed / 3600, elapsed / 60 % 60, elapsed % 60)
        }
    }
}

private class ZenEnso(context: Context, private val ui: ZenSurface, toggle: () -> Unit) : FrameLayout(context) {
    private val brush = ImageView(context).apply {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        scaleType = ImageView.ScaleType.FIT_CENTER
    }
    private val power = FrameLayout(context)
    private val verified = FrameLayout(context).apply {
        addView(ui.icon(AlinkIcon.CHECK, ZenPalette.onAccent), LayoutParams(ui.dp(15), ui.dp(15), Gravity.CENTER))
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    init {
        isFocusable = true
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        addView(brush, LayoutParams(-1, -1))
        addView(power, LayoutParams(ui.dp(54), ui.dp(54), Gravity.CENTER))
        addView(verified, LayoutParams(ui.dp(24), ui.dp(24), Gravity.CENTER).apply {
            marginStart = ui.dp(54)
            topMargin = ui.dp(46)
        })
        foreground = RippleDrawable(ColorStateList.valueOf(0x16A72B26), null, ui.box(ZenPalette.ink, 74))
        setOnClickListener {
            performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            toggle()
        }
    }

    fun scene(scene: LinkScene, animate: Boolean) {
        val (asset, tint) = when (scene) {
            LinkScene.OFF, LinkScene.STOPPING, LinkScene.VERIFYING -> R.drawable.zen_enso_off to ZenPalette.secondary
            LinkScene.CONNECTING, LinkScene.SWITCHING -> R.drawable.zen_enso_busy to ZenPalette.accent
            LinkScene.ACTIVE -> R.drawable.zen_enso_on to ZenPalette.success
            LinkScene.DEGRADED, LinkScene.RECOVERING -> R.drawable.zen_enso_warn to ZenPalette.warning
            LinkScene.ERROR -> R.drawable.zen_enso_error to ZenPalette.accentDark
        }
        settleAnimation()
        brush.setImageResource(asset)
        if (scene == LinkScene.ACTIVE && animate && isShown && hasWindowFocus() && ValueAnimator.areAnimatorsEnabled()) {
            brush.alpha = .76f
            brush.animate().alpha(1f).setDuration(230L).start()
        }
        power.removeAllViews()
        power.addView(ui.icon(AlinkIcon.POWER, tint), LayoutParams(-1, -1))
        verified.background = ui.box(ZenPalette.success, 12)
        verified.visibility = if (scene == LinkScene.ACTIVE) VISIBLE else GONE
    }

    fun settleAnimation() {
        brush.animate().cancel()
        brush.alpha = 1f
    }

    override fun onDetachedFromWindow() {
        settleAnimation()
        super.onDetachedFromWindow()
    }

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.className = Button::class.java.name
    }
}

internal fun zenTrafficChart(context: Context, traffic: ZenSessionTraffic) = LiveChartView(
    context, appearance = LiveChartView.Appearance(ZenPalette.panel, ZenPalette.ink),
).apply {
    data = traffic.history
    windowMs = 60_000
    tickMs = 15_000
    setup(
        listOf(
            LiveChartView.Row("received", context.getString(R.string.liquid_download), ZenPalette.success, true, intArrayOf(0)),
            LiveChartView.Row("sent", context.getString(R.string.liquid_upload), ZenPalette.accent, true, intArrayOf(1)),
        ),
        listOf(LiveChartView.Column("rate", "", dashed = false, wash = true)),
        object : LiveChartView.Axis {
            private val labels = NumberFormat.getNumberInstance().apply { maximumFractionDigits = 1 }
            override fun format(value: Double) = "${labels.format(value)} ${context.getString(R.string.zen_home_kbit)}"
            override fun scale(peak: Double): LiveChartView.Scale {
                val step = ceil(peak / 4).coerceAtLeast(1.0)
                return LiveChartView.Scale(step * 4, step, labels::format)
            }
        },
    )
}
