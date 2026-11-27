package io.nekohasekai.sagernet.alink

import android.animation.ValueAnimator
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

internal object AlinkPalette {
    val base = Color.rgb(8, 14, 25)
    val panel = Color.rgb(19, 31, 49)
    val edge = Color.rgb(48, 66, 91)
    val ink = Color.rgb(237, 245, 255)
    val muted = Color.rgb(166, 183, 207)
    val mint = Color.rgb(162, 248, 213)
    val blue = Color.rgb(174, 195, 255)
    val amber = Color.rgb(255, 189, 141)
    val darkInk = Color.rgb(5, 34, 26)
}

internal class AlinkSurface(private val context: Context) {
    fun dp(value: Int): Int = (value * context.resources.displayMetrics.density).roundToInt()

    fun box(color: Int, radius: Int, border: Int? = null) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
        if (border != null) setStroke(dp(1), border)
    }

    fun actionBackground(color: Int, radius: Int, border: Int? = null) = RippleDrawable(
        ColorStateList.valueOf(0x3089bafb), box(color, radius, border), box(Color.WHITE, radius),
    )

    fun column() = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    fun row() = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }

    fun text(value: CharSequence, size: Int, color: Int = AlinkPalette.ink, strong: Boolean = false) =
        TextView(context).apply {
            text = value
            setTextSize(TypedValue.COMPLEX_UNIT_SP, size.toFloat())
            setTextColor(color)
            includeFontPadding = false
            setLineSpacing(dp(3).toFloat(), 1f)
            typeface = Typeface.create("sans-serif", if (strong) Typeface.BOLD else Typeface.NORMAL)
        }

    fun label(value: CharSequence, color: Int = AlinkPalette.blue) =
        text(value, 12, color, true).apply {
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            letterSpacing = 0.10f
        }

    fun button(value: CharSequence, primary: Boolean = false, click: () -> Unit): TextView =
        text(value, 15, if (primary) AlinkPalette.darkInk else AlinkPalette.ink, true).apply {
            gravity = Gravity.CENTER
            minimumHeight = dp(52)
            setPadding(dp(14), dp(10), dp(14), dp(10))
            background = if (primary) actionBackground(AlinkPalette.mint, 18) else
                actionBackground(AlinkPalette.panel, 16, AlinkPalette.edge)
            isFocusable = true
            accessibilityDelegate = object : View.AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: android.view.accessibility.AccessibilityNodeInfo) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.className = android.widget.Button::class.java.name
                }
            }
            setOnClickListener { click() }
        }

    fun LinearLayout.add(view: View, top: Int = 0, height: Int = -2) {
        addView(view, LinearLayout.LayoutParams(-1, if (height < 0) height else dp(height)).apply {
            topMargin = dp(top)
        })
    }
}

internal class AlinkOrbit(context: Context) : View(context) {
    enum class Signal { OFF, WAITING, ACTIVE }

    var signal = Signal.OFF
        set(value) {
            if (field == value) return
            field = value
            rebuildGeometry()
            invalidate()
        }

    var moving = false
        set(value) {
            field = value
            updateAnimation()
        }

    private var phase = 0f
    private var motion: ValueAnimator? = null

    private fun updateAnimation() {
        val active = moving && isAttachedToWindow && windowVisibility == VISIBLE &&
            ValueAnimator.areAnimatorsEnabled()
        if (active && motion == null) {
            motion = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 4200L
                repeatCount = ValueAnimator.INFINITE
                interpolator = android.view.animation.LinearInterpolator()
                addUpdateListener {
                    phase = it.animatedValue as Float
                    invalidate()
                }
                start()
            }
        } else if (!active && motion != null) {
            motion?.cancel()
            motion = null
            phase = 0f
            invalidate()
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        updateAnimation()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        updateAnimation()
    }

    override fun onDetachedFromWindow() {
        motion?.cancel()
        motion = null
        phase = 0f
        super.onDetachedFromWindow()
    }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bounds = RectF()
    private val prism = Path()
    private val core = Path()
    private var glow: RadialGradient? = null
    private var centerX = 0f
    private var centerY = 0f
    private var unit = 0f
    private val accent: Int
        get() = when (signal) {
            Signal.OFF -> AlinkPalette.blue
            Signal.WAITING -> AlinkPalette.amber
            Signal.ACTIVE -> AlinkPalette.mint
        }

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) = rebuildGeometry()

    private fun rebuildGeometry() {
        centerX = width * 0.5f
        centerY = height * 0.5f
        unit = minOf(width, height) * 0.45f
        glow = if (unit > 0) RadialGradient(
            centerX, centerY, unit * 1.3f,
            intArrayOf(tint(if (signal == Signal.OFF) 42 else 90), tint(12), Color.TRANSPARENT),
            floatArrayOf(0f, 0.61f, 1f), Shader.TileMode.CLAMP,
        ) else null

        prism.reset()
        prism.moveTo(centerX, centerY - unit * .45f)
        prism.lineTo(centerX + unit * .37f, centerY)
        prism.lineTo(centerX, centerY + unit * .45f)
        prism.lineTo(centerX - unit * .37f, centerY)
        prism.close()
        core.reset()
        core.moveTo(centerX, centerY - unit * .21f)
        core.lineTo(centerX + unit * .16f, centerY)
        core.lineTo(centerX, centerY + unit * .21f)
        core.lineTo(centerX - unit * .16f, centerY)
        core.close()
    }

    private fun tint(alpha: Int) = (accent and 0xffffff) or (alpha shl 24)

    override fun onDraw(canvas: Canvas) {
        if (unit == 0f) return
        paint.style = Paint.Style.FILL
        paint.shader = glow
        canvas.drawCircle(centerX, centerY, unit * 1.3f, paint)
        paint.shader = null
        paint.strokeWidth = maxOf(1f, unit * .01f)

        for (index in 0..11) {
            val angle = index * Math.PI / 6
            val x = cos(angle).toFloat()
            val y = sin(angle).toFloat()
            paint.color = tint(if (index % 3 == 0) 100 else 39)
            canvas.drawLine(centerX + x * unit * .89f, centerY + y * unit * .89f,
                centerX + x * unit, centerY + y * unit, paint)
        }
        paint.style = Paint.Style.STROKE
        paint.color = tint(36)
        canvas.drawCircle(centerX, centerY, unit * .78f, paint)
        paint.color = tint(68)
        canvas.drawCircle(centerX, centerY, unit * .61f, paint)

        val radius = unit * .78f
        bounds.set(centerX - radius, centerY - radius, centerX + radius, centerY + radius)
        paint.strokeWidth = maxOf(2f, unit * .017f)
        paint.color = tint(if (signal == Signal.OFF) 115 else 220)
        val turn = phase * 360f
        canvas.drawArc(bounds, 207f + turn, 51f, false, paint)
        canvas.drawArc(bounds, 27f + turn, 51f, false, paint)
        canvas.drawPath(prism, paint)
        paint.style = Paint.Style.FILL
        paint.color = tint(if (signal == Signal.OFF) 90 else 225)
        val scale = 1f + .17f * sin(phase * 2 * Math.PI).toFloat()
        canvas.save()
        canvas.scale(scale, scale, centerX, centerY)
        canvas.drawPath(core, paint)
        canvas.restore()
    }
}
