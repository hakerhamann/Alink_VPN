package io.nekohasekai.sagernet.alink

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.text.SpannableString
import android.text.style.RelativeSizeSpan
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.ViewCompat
import io.nekohasekai.sagernet.R
import kotlin.math.ln

internal enum class LiquidDirection { RU, GLOBAL }

internal data class LinkDashboardState(
    val scene: LinkScene,
    val subtitle: String,
    val buttonText: String,
    val actionEnabled: Boolean,
    val profileTitle: String,
    val profileDetail: String,
    val protocol: String,
    val profileCount: Int,
    val receiving: Long,
    val sending: Long,
    val ping: Int,
    val seconds: Long,
    val leakText: String,
    val leakActive: Boolean,
    val lockdownText: String,
    val lockdownActive: Boolean,
    val ru: DirectionHealth,
    val global: DirectionHealth,
)

internal class LiquidDashboard(
    private val context: Context,
    private val ui: AlinkSurface,
    body: LinearLayout,
    toggle: () -> Unit,
    profiles: () -> Unit,
    protocols: () -> Unit,
    diagnostics: () -> Unit,
    lockdown: () -> Unit,
    direction: (LiquidDirection) -> Unit,
) {
    private val core = LivingCore(context).apply {
        setOnClickListener { performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY); toggle() }
    }
    private val traffic = LiquidTraffic(context)
    private val status = ui.text("", 24, strong = true)
    private val subtitle = ui.text("", 12, AlinkPalette.muted)
    private val signalDot = View(context)
    private val ru = ui.text("", 10, AlinkPalette.muted)
    private val global = ui.text("", 10, AlinkPalette.muted)
    private val ruDot = View(context)
    private val globalDot = View(context)
    private val profileTitle = ui.text("", 14, strong = true)
    private val profileDetail = ui.text("", 11, AlinkPalette.muted)
    private val profileGlass = ui.glass(tint = AlinkPalette.cyan, strong = true, press = true)
    private val protocol = ui.text("", 12, strong = true)
    private val protocolGlass = ui.glass(LiquidShape.CHIP, AlinkPalette.cyan, press = true)
    private val count = ui.text("", 12, AlinkPalette.muted)
    private val rx = ui.text("", 16, strong = true)
    private val tx = ui.text("", 16, strong = true)
    private val ping = ui.text("", 16, strong = true)
    private val time = ui.text("", 17, strong = true)
    private val leak = ui.text("", 11)
    private val block = ui.text("", 11)
    private val metricsGlass = ui.glass(LiquidShape.SHELL, AlinkPalette.cyan, strong = true)
    private var previous: LinkDashboardState? = null

    init {
        val statusBand = ui.column().apply {
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(ui.dp(12), 0, ui.dp(12), 0)
            addView(ui.row().apply {
                gravity = Gravity.CENTER
                addView(signalDot, LinearLayout.LayoutParams(ui.dp(10), ui.dp(10)).apply { marginEnd = ui.dp(13) })
                addView(status)
            })
            addView(subtitle.apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = ui.dp(2) })
            addView(View(context).apply {
                background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                    intArrayOf(0x00000000, AlinkPalette.copper, AlinkPalette.cyan, 0x00000000))
            }, LinearLayout.LayoutParams(ui.dp(116), ui.dp(2)).apply { topMargin = ui.dp(13) })
        }
        val hero = object : FrameLayout(context) {
            override fun onMeasure(w: Int, h: Int) {
                val width = View.MeasureSpec.getSize(w)
                val height = (width * .60f).toInt().coerceIn(ui.dp(188), ui.dp(288))
                val side = minOf(height + ui.dp(8), (width * .62f).toInt())
                core.layoutParams.width = side; core.layoutParams.height = side
                super.onMeasure(w, View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
            }
        }.apply {
            clipChildren = false
            addView(traffic, FrameLayout.LayoutParams(-1, -1))
            addView(core, FrameLayout.LayoutParams(ui.dp(240), ui.dp(240), Gravity.CENTER))
            fun addDirection(side: LiquidDirection, label: TextView, mark: View, right: Boolean) {
                addView(ui.column().apply {
                    setPadding(ui.dp(8), ui.dp(6), ui.dp(8), ui.dp(6))
                    gravity = if (right) Gravity.END else Gravity.START
                    val name = ui.text(side.name, 17, strong = true)
                    addView(name)
                    addView(ui.row().apply {
                        addView(mark, LinearLayout.LayoutParams(ui.dp(6), ui.dp(6)).apply { marginEnd = ui.dp(5) })
                        addView(label)
                    })
                    minimumHeight = ui.dp(50)
                    action { direction(side) }
                }, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or if (right) Gravity.END else Gravity.START).apply {
                    topMargin = ui.dp(13); marginStart = ui.dp(8); marginEnd = ui.dp(8)
                })
            }
            addDirection(LiquidDirection.RU, ru, ruDot, false)
            addDirection(LiquidDirection.GLOBAL, global, globalDot, true)
        }
        val profile = ui.row().apply {
            background = profileGlass
            minimumHeight = ui.dp(66)
            setPadding(ui.dp(26), ui.dp(9), ui.dp(20), ui.dp(9))
            addView(ui.icon(AlinkIcon.LAYERS, AlinkPalette.ink), LinearLayout.LayoutParams(ui.dp(26), ui.dp(26)))
            addView(ui.column().apply {
                addView(profileTitle)
                addView(profileDetail, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.dp(2) })
            }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ui.dp(15) })
            addView(ui.icon(AlinkIcon.CHEVRON, AlinkPalette.titanium).apply { rotation = 90f },
                LinearLayout.LayoutParams(ui.dp(16), ui.dp(16)))
            action(profiles)
        }
        val protocolChip = ui.row().apply {
            gravity = Gravity.CENTER
            background = protocolGlass
            minimumHeight = ui.dp(39)
            setPadding(ui.dp(18), ui.dp(6), ui.dp(18), ui.dp(6))
            addView(ui.icon(AlinkIcon.ACTIVITY, AlinkPalette.titanium), LinearLayout.LayoutParams(ui.dp(20), ui.dp(20)))
            addView(protocol.apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ui.dp(8) })
            action(protocols)
        }
        val totals = ui.row().apply {
            gravity = Gravity.CENTER
            fun bar(): View = View(context).apply {
                background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                    intArrayOf(0x00000000, AlinkPalette.edge, 0x00000000))
            }
            addView(bar(), LinearLayout.LayoutParams(ui.dp(44), ui.dp(1)).apply { marginEnd = ui.dp(9) })
            addView(count)
            addView(bar(), LinearLayout.LayoutParams(ui.dp(44), ui.dp(1)).apply { marginStart = ui.dp(9) })
        }
        val metrics = ui.row().apply {
            background = metricsGlass
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = ui.dp(104)
            setPadding(ui.dp(13), ui.dp(22), ui.dp(13), ui.dp(18))
            fun metric(label: Int, icon: AlinkIcon, value: TextView, tint: Int) {
                if (childCount > 0) addView(View(context).apply { setBackgroundColor(alpha(AlinkPalette.edge, 135)) },
                    LinearLayout.LayoutParams(ui.dp(1), ui.dp(29)))
                addView(ui.column().apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                    addView(ui.row().apply {
                        gravity = Gravity.CENTER
                        addView(ui.icon(icon, tint), LinearLayout.LayoutParams(ui.dp(15), ui.dp(15)).apply { marginEnd = ui.dp(5) })
                        addView(ui.text(context.getString(label), 10, AlinkPalette.muted))
                    })
                    addView(value.apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.dp(4) })
                }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ui.dp(4); marginEnd = ui.dp(4) })
            }
            metric(R.string.liquid_download, AlinkIcon.DOWNLOAD, rx, AlinkPalette.copper)
            metric(R.string.liquid_upload, AlinkIcon.ARROW_UP, tx, AlinkPalette.copper)
            metric(R.string.alink_ref_latency, AlinkIcon.SIGNAL, ping, AlinkPalette.titanium)
        }
        val duration = ui.column().apply {
            gravity = Gravity.CENTER_HORIZONTAL
            background = ui.glass(LiquidShape.TIME, AlinkPalette.titanium)
            minimumHeight = ui.dp(57)
            setPadding(0, ui.dp(4), 0, ui.dp(12))
            addView(ui.row().apply {
                gravity = Gravity.CENTER
                addView(ui.icon(AlinkIcon.CLOCK), LinearLayout.LayoutParams(ui.dp(14), ui.dp(14)).apply { marginEnd = ui.dp(6) })
                addView(ui.text(context.getString(R.string.liquid_duration), 10, AlinkPalette.muted))
            })
            addView(time, LinearLayout.LayoutParams(-2, -2).apply { topMargin = ui.dp(2) })
        }
        val security = ui.row().apply {
            setPadding(ui.dp(13), 0, ui.dp(13), 0)
            fun securityItem(title: Int, value: TextView, icon: AlinkIcon, click: () -> Unit) {
                addView(ui.row().apply {
                    minimumHeight = ui.dp(59)
                    addView(FrameLayout(context).apply {
                        background = ui.glass(LiquidShape.DROP, press = true)
                        addView(ui.icon(icon, AlinkPalette.ink), FrameLayout.LayoutParams(ui.dp(22), ui.dp(22), Gravity.CENTER))
                    }, LinearLayout.LayoutParams(ui.dp(52), ui.dp(48)).apply { marginEnd = ui.dp(6) })
                    addView(ui.column().apply {
                        addView(ui.text(context.getString(title), 11))
                        addView(value)
                    }, LinearLayout.LayoutParams(0, -2, 1f))
                    action(click)
                }, LinearLayout.LayoutParams(0, -2, 1f))
            }
            securityItem(R.string.liquid_leak, leak, AlinkIcon.ACTIVITY, diagnostics)
            addView(View(context).apply { setBackgroundColor(alpha(AlinkPalette.edge, 123)) },
                LinearLayout.LayoutParams(ui.dp(1), ui.dp(35)).apply { marginEnd = ui.dp(9); marginStart = ui.dp(4) })
            securityItem(R.string.liquid_lockdown, block, AlinkIcon.INFINITY, lockdown)
        }
        body.addView(statusBand)
        body.addView(hero, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.dp(9) })
        body.addView(profile, LinearLayout.LayoutParams(-1, -2).apply { marginStart = ui.dp(43); marginEnd = ui.dp(43) })
        body.addView(protocolChip, LinearLayout.LayoutParams(-2, -2).apply { gravity = Gravity.CENTER; topMargin = ui.dp(4) })
        body.addView(totals, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.dp(5) })
        body.addView(metrics, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.dp(3) })
        body.addView(duration, LinearLayout.LayoutParams(ui.dp(198), -2).apply { gravity = Gravity.CENTER; topMargin = -ui.dp(8) })
        body.addView(security, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.dp(9) })
        status.accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }

    fun light(frame: LiquidFrame) { core.light(frame); traffic.light(frame) }

    fun render(model: LinkDashboardState) {
        val current = previous
        if (current == model) return
        previous = model
        val scene = model.scene
        if (current?.scene != scene) {
            val tint = when (scene) {
                LinkScene.ACTIVE -> AlinkPalette.mint
                LinkScene.DEGRADED, LinkScene.RECOVERING -> AlinkPalette.amber
                LinkScene.ERROR -> AlinkPalette.error
                LinkScene.OFF -> AlinkPalette.muted
                else -> AlinkPalette.cyan
            }
            status.setText(when (scene) {
                LinkScene.OFF -> R.string.liquid_off
                LinkScene.ACTIVE -> R.string.liquid_on
                LinkScene.CONNECTING -> R.string.alink_ref_status_connecting
                LinkScene.DEGRADED -> R.string.liquid_degraded
                LinkScene.SWITCHING -> R.string.alink_switching
                LinkScene.RECOVERING -> R.string.alink_ref_status_recovery
                LinkScene.ERROR -> R.string.alink_ref_status_failed
                LinkScene.STOPPING -> R.string.alink_tunnel_stopping
            })
            signalDot.dot(tint)
            ViewCompat.setStateDescription(core, status.text)
            val modern = android.os.Build.VERSION.SDK_INT >= 30
            if (current != null) when (scene) {
                LinkScene.ACTIVE, LinkScene.OFF -> core.performHapticFeedback(if (modern) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.VIRTUAL_KEY)
                LinkScene.ERROR -> core.performHapticFeedback(if (modern) HapticFeedbackConstants.REJECT else HapticFeedbackConstants.LONG_PRESS)
                LinkScene.SWITCHING -> core.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                else -> Unit
            }
            core.signal = scene; traffic.signal = scene
            metricsGlass.intensity = scene.light
            profileGlass.intensity = scene.light
            protocolGlass.intensity = scene.light * .7f
        }
        subtitle.change(model.subtitle)
        if (current?.actionEnabled != model.actionEnabled) core.isEnabled = model.actionEnabled
        if (current?.buttonText != model.buttonText) core.contentDescription = model.buttonText
        profileTitle.change(model.profileTitle)
        profileDetail.change(model.profileDetail)
        protocol.change(model.protocol)
        if (current?.profileCount != model.profileCount) count.change(context.resources.getQuantityString(R.plurals.liquid_profiles, model.profileCount, model.profileCount))
        if (current?.receiving != model.receiving) rx.change(speed(model.receiving))
        if (current?.sending != model.sending) tx.change(speed(model.sending))
        if (current?.ping != model.ping) ping.change(if (model.ping > 0) metricUnits(context.getString(R.string.alink_probe_ms, model.ping)) else "—")
        if (current?.seconds != model.seconds) time.change(formatDuration(model.seconds))
        leak.change(model.leakText); leak.setTextColor(if (model.leakActive) AlinkPalette.mint else AlinkPalette.titanium)
        block.change(model.lockdownText); block.setTextColor(if (model.lockdownActive) AlinkPalette.mint else AlinkPalette.titanium)
        if (current?.ru != model.ru || current.scene != scene) direction(ru, ruDot, model.ru, scene)
        if (current?.global != model.global || current.scene != scene) direction(global, globalDot, model.global, scene)
        traffic.ruHealth = model.ru; traffic.globalHealth = model.global
        traffic.activity = (ln(1.0 + model.receiving.coerceAtLeast(0) + model.sending.coerceAtLeast(0)) / 16).toFloat().coerceIn(0f, 1f)
    }

    private fun direction(text: TextView, dot: View, health: DirectionHealth, scene: LinkScene) {
        val off = scene in setOf(LinkScene.OFF, LinkScene.STOPPING)
        text.setText(when {
            off -> R.string.liquid_direction_off
            health == DirectionHealth.AVAILABLE -> R.string.liquid_direction_available
            health == DirectionHealth.UNAVAILABLE -> R.string.liquid_direction_failed
            health == DirectionHealth.CHECKING -> R.string.alink_probe_wait
            else -> R.string.liquid_direction_unknown
        })
        dot.dot(when {
            off -> AlinkPalette.muted
            health == DirectionHealth.AVAILABLE -> AlinkPalette.mint
            health == DirectionHealth.UNAVAILABLE -> AlinkPalette.amber
            health == DirectionHealth.CHECKING -> AlinkPalette.cyan
            else -> AlinkPalette.titanium
        })
    }

    private fun speed(value: Long) = if (value < 0) "—"
        else metricUnits(context.getString(R.string.alink_ref_speed_value, value * 8.0 / 1_000_000))

    private fun metricUnits(value: String) = SpannableString(value).apply {
        val separator = indexOf(' ')
        if (separator >= 0) setSpan(RelativeSizeSpan(.72f), separator + 1, length, 0)
    }
    private fun TextView.change(value: CharSequence) { if (text != value) text = value }
    private fun View.dot(tint: Int) {
        background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(tint) }
    }
    private fun View.action(click: () -> Unit) {
        isFocusable = true
        setOnClickListener { performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY); click() }
    }

    companion object {
        fun formatDuration(seconds: Long): String = "%02d:%02d:%02d".format(java.util.Locale.ROOT,
            seconds.coerceAtLeast(0) / 3600, seconds.coerceAtLeast(0) / 60 % 60, seconds.coerceAtLeast(0) % 60)
    }
}
