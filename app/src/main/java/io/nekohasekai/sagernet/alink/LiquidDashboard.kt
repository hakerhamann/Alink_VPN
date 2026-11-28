package io.nekohasekai.sagernet.alink

import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.text.SpannableString
import android.text.TextUtils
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
    val connectionName: String,
    val profileCount: Int,
    val receiving: Long,
    val sending: Long,
    val ping: Int?,
    val seconds: Long,
    val ru: DirectionHealth,
    val global: DirectionHealth,
)

internal class LiquidDashboard(
    private val context: Context,
    private val ui: AlinkSurface,
    body: LinearLayout,
    toggle: () -> Unit,
    profiles: () -> Unit,
    direction: (LiquidDirection) -> Unit,
) {
    private val core = LivingCore(context).apply {
        setOnClickListener { performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY); toggle() }
    }
    private val traffic = LiquidTraffic(context)
    private val status = ui.text("", 25, strong = true)
    private val subtitle = ui.text("", 12, AlinkPalette.muted)
    private val signalDot = View(context)
    private val ru = ui.text("", 10, AlinkPalette.muted)
    private val global = ui.text("", 10, AlinkPalette.muted)
    private val ruDot = View(context)
    private val globalDot = View(context)
    private val profileTitle = ui.text("", 14, strong = true)
    private val profileGlass = ui.glass(tint = AlinkPalette.cyan, strong = true, press = true)
    private val connectionName = ui.text("", 13, strong = true).apply {
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        gravity = Gravity.CENTER
    }
    private val connectionGlass = ui.glass(LiquidShape.CHIP, AlinkPalette.cyan)
    private val count = ui.text("", 12, AlinkPalette.muted)
    private val rx = ui.text("", 16, strong = true)
    private val tx = ui.text("", 16, strong = true)
    private val ping = ui.text("", 16, strong = true)
    private val time = ui.text("", 17, strong = true)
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
                val height = (width * .63f).toInt().coerceIn(ui.dp(190), ui.dp(304))
                val side = minOf(height + ui.dp(8), (width * .66f).toInt())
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
            addView(profileTitle, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ui.dp(15) })
            addView(ui.icon(AlinkIcon.CHEVRON, AlinkPalette.titanium).apply { rotation = 90f },
                LinearLayout.LayoutParams(ui.dp(16), ui.dp(16)))
            action(profiles)
        }
        val connectionLabel = ui.row().apply {
            gravity = Gravity.CENTER
            background = connectionGlass
            minimumHeight = ui.dp(39)
            setPadding(ui.dp(18), ui.dp(6), ui.dp(18), ui.dp(6))
            addView(ui.icon(AlinkIcon.ACTIVITY, AlinkPalette.titanium), LinearLayout.LayoutParams(ui.dp(20), ui.dp(20)))
            addView(connectionName, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ui.dp(8) })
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
            metric(R.string.liquid_latency, AlinkIcon.SIGNAL, ping, AlinkPalette.titanium)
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
        body.addView(statusBand)
        body.addView(hero, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.dp(9) })
        body.addView(profile, LinearLayout.LayoutParams(-1, -2).apply { marginStart = ui.dp(43); marginEnd = ui.dp(43) })
        body.addView(connectionLabel, LinearLayout.LayoutParams(-1, -2).apply {
            marginStart = ui.dp(50)
            marginEnd = ui.dp(50)
            topMargin = ui.dp(6)
        })
        body.addView(totals, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.dp(5) })
        body.addView(metrics, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.dp(3) })
        body.addView(duration, LinearLayout.LayoutParams(ui.dp(198), -2).apply { gravity = Gravity.CENTER; topMargin = -ui.dp(8) })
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
            connectionGlass.intensity = scene.light * .7f
        }
        subtitle.change(model.subtitle)
        if (current?.actionEnabled != model.actionEnabled) core.isEnabled = model.actionEnabled
        if (current?.buttonText != model.buttonText) core.contentDescription = model.buttonText
        profileTitle.change(model.profileTitle)
        connectionName.change(model.connectionName)
        if (current?.profileCount != model.profileCount) count.change(context.resources.getQuantityString(R.plurals.liquid_profiles, model.profileCount, model.profileCount))
        if (current?.receiving != model.receiving) rx.change(speed(model.receiving))
        if (current?.sending != model.sending) tx.change(speed(model.sending))
        if (current == null || current.ping != model.ping) {
            ping.change(model.ping?.let { metricUnits(context.getString(R.string.alink_probe_ms, it)) } ?: "—")
        }
        if (current?.seconds != model.seconds) time.change(formatDuration(model.seconds))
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
        else metricUnits(context.getString(R.string.alink_ref_speed_value, value * 8.0 / 1_000))

    private fun metricUnits(value: String) = SpannableString(value).apply {
        val separator = indexOf(' ')
        if (separator >= 0) setSpan(RelativeSizeSpan(.72f), separator + 1, length, 0)
    }
    private fun TextView.change(value: CharSequence) { if (text != value) text = value }
    private fun View.dot(tint: Int) {
        background = LiquidStatusLight(tint)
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


private class LiquidStatusLight(private val tint: Int) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var radius = 0f

    override fun onBoundsChange(bounds: Rect) {
        radius = minOf(bounds.width(), bounds.height()) * .60f
        if (radius <= 0f) return
        paint.shader = RadialGradient(bounds.exactCenterX(), bounds.exactCenterY(), radius,
            intArrayOf(0xffeef5ff.toInt(), tint, alpha(tint, 158), alpha(tint, 0)),
            floatArrayOf(0f, .43f, .69f, 1f), Shader.TileMode.CLAMP)
    }

    override fun draw(canvas: Canvas) {
        if (radius > 0f) canvas.drawCircle(bounds.exactCenterX(), bounds.exactCenterY(), radius, paint)
    }

    override fun setAlpha(alpha: Int) { paint.alpha = alpha }
    override fun setColorFilter(colorFilter: ColorFilter?) { paint.colorFilter = colorFilter }
    @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT
}
