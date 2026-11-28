package io.nekohasekai.sagernet.alink

import android.animation.ValueAnimator
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.PathParser
import io.nekohasekai.sagernet.R
import kotlin.math.roundToInt

internal object AlinkPalette {
    val base = 0xff07111d.toInt()
    val backdrop = 0xff0c1c2a.toInt()
    val navigation = 0xff091825.toInt()
    val panel = 0xff112435.toInt()
    val raised = 0xff162c3d.toInt()
    val edge = 0xff274154.toInt()
    val ink = 0xfff3f8fc.toInt()
    val muted = 0xff90a8b8.toInt()
    val dim = 0xff627c8c.toInt()
    val cyan = 0xff00e2ee.toInt()
    val mint = 0xff12d78e.toInt()
    val amber = 0xffffbe4b.toInt()
    val error = 0xffff6775.toInt()
    val darkInk = base
}

internal class AlinkSurface(private val context: Context) {
    private val regular by lazy { ResourcesCompat.getFont(context, R.font.alink_noto_regular) }
    private val bold by lazy { ResourcesCompat.getFont(context, R.font.alink_noto_bold) }

    fun dp(value: Int) = (value * context.resources.displayMetrics.density).roundToInt()

    fun box(color: Int, radius: Int, border: Int? = null) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
        if (border != null) setStroke(dp(1), border)
    }

    fun backdrop() = GradientDrawable(
        GradientDrawable.Orientation.TL_BR, intArrayOf(AlinkPalette.base, AlinkPalette.backdrop),
    )

    fun actionBackground(color: Int, radius: Int, border: Int? = null) = RippleDrawable(
        ColorStateList.valueOf(0x3000e2ee), box(color, radius, border), box(Color.WHITE, radius),
    )

    fun column() = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    fun row() = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }

    fun text(value: CharSequence, size: Int, color: Int = AlinkPalette.ink, strong: Boolean = false) =
        TextView(context).apply {
            text = value
            setTextSize(TypedValue.COMPLEX_UNIT_SP, size.toFloat())
            setTextColor(color)
            includeFontPadding = false
            setLineSpacing(dp(2).toFloat(), 1f)
            typeface = if (strong) bold else regular
        }

    fun label(value: CharSequence, color: Int = AlinkPalette.ink) = text(value, 15, color, true)

    fun icon(image: AlinkIcon, color: Int = AlinkPalette.muted) = AlinkGlyph(context, image, color)

    fun iconButton(image: AlinkIcon, label: CharSequence, click: () -> Unit) =
        FrameLayout(context).apply {
            addView(icon(image, AlinkPalette.ink), FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER))
            contentDescription = label
            minimumWidth = dp(48)
            minimumHeight = dp(48)
            background = actionBackground(Color.TRANSPARENT, 24)
            isFocusable = true
            setOnClickListener { click() }
        }

    fun button(value: CharSequence, primary: Boolean = false, click: () -> Unit): TextView =
        text(value, 15, if (primary) AlinkPalette.darkInk else AlinkPalette.ink, true).apply {
            gravity = Gravity.CENTER
            minimumHeight = dp(54)
            setPadding(dp(14), dp(10), dp(14), dp(10))
            background = if (primary) RippleDrawable(
                ColorStateList.valueOf(0x3007111d),
                GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(
                    0xff31f4ef.toInt(), 0xff00b6e1.toInt(),
                )).apply { cornerRadius = dp(15).toFloat() },
                box(Color.WHITE, 15),
            ) else actionBackground(AlinkPalette.panel, 14, AlinkPalette.edge)
            isFocusable = true
            accessibilityDelegate = object : View.AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: android.view.accessibility.AccessibilityNodeInfo) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.className = android.widget.Button::class.java.name
                }
            }
            setOnClickListener { click() }
        }

    fun card(
        title: CharSequence,
        subtitle: CharSequence,
        glyph: AlinkIcon,
        selected: Boolean? = null,
        enabled: Boolean = true,
        toggle: Boolean? = null,
        highlighted: Boolean = false,
        accent: Int = if (selected == true) AlinkPalette.cyan else AlinkPalette.muted,
        click: (() -> Unit)? = null,
    ) = row().apply {
        minimumHeight = dp(76)
        setPadding(dp(12), dp(10), dp(13), dp(10))
        val edge = if (selected == true || highlighted) AlinkPalette.cyan else AlinkPalette.edge
        background = if (click != null && enabled) actionBackground(AlinkPalette.panel, 14, edge)
            else box(AlinkPalette.panel, 14, edge)
        val badge = FrameLayout(context).apply {
            background = box(AlinkPalette.raised, 11)
            addView(icon(glyph, accent), FrameLayout.LayoutParams(dp(21), dp(21), Gravity.CENTER))
        }
        addView(badge, LinearLayout.LayoutParams(dp(38), dp(38)))
        val labels = column()
        labels.add(text(title, 14, strong = true))
        if (subtitle.isNotEmpty()) labels.add(text(subtitle, 11, AlinkPalette.muted), 6)
        addView(labels, LinearLayout.LayoutParams(0, -2, 1f).apply {
            marginStart = dp(12)
            marginEnd = dp(8)
        })
        when {
            toggle != null -> addView(AlinkToggle(context, toggle), LinearLayout.LayoutParams(dp(44), dp(24)))
            selected != null -> addView(AlinkRadio(context, selected), LinearLayout.LayoutParams(dp(24), dp(24)))
            click != null -> addView(icon(AlinkIcon.CHEVRON), LinearLayout.LayoutParams(dp(18), dp(18)))
        }
        if (click != null && enabled) {
            isFocusable = true
            setOnClickListener { click() }
            if (toggle != null || selected != null) accessibilityDelegate = object : View.AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: android.view.accessibility.AccessibilityNodeInfo) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.className = if (toggle != null) "android.widget.Switch" else "android.widget.RadioButton"
                    info.isCheckable = true
                    info.isChecked = toggle ?: (selected == true)
                }
            }
        }
        if (!enabled) alpha = .65f
    }

    fun LinearLayout.add(view: View, top: Int = 0, height: Int = -2) {
        addView(view, LinearLayout.LayoutParams(-1, if (height < 0) height else dp(height)).apply {
            topMargin = dp(top)
        })
    }
}

internal class AlinkGlyph(context: Context, image: AlinkIcon, color: Int) : View(context) {
    private val path = PathParser.createPathFromPathData(image.pathData)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color
        style = Paint.Style.STROKE
        strokeWidth = 1.75f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        if (image == AlinkIcon.BRAND) {
            style = Paint.Style.FILL
            shader = LinearGradient(0f, 3f, 0f, 20f, 0xff31f4ef.toInt(), 0xff00b6e1.toInt(), Shader.TileMode.CLAMP)
        }
    }

    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    override fun onDraw(canvas: Canvas) {
        val scale = minOf(width, height) / 24f
        canvas.save()
        canvas.translate((width - 24 * scale) / 2, (height - 24 * scale) / 2)
        canvas.scale(scale, scale)
        canvas.drawPath(path, paint)
        canvas.restore()
    }
}

private class AlinkToggle(context: Context, private val checked: Boolean) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    override fun onDraw(canvas: Canvas) {
        val radius = height / 2f
        paint.color = if (checked) AlinkPalette.mint else AlinkPalette.raised
        canvas.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), radius, radius, paint)
        paint.color = AlinkPalette.ink
        val padding = width * (13f / 44)
        canvas.drawCircle(if (checked) width - padding else padding, radius, radius * .75f, paint)
    }
}

private class AlinkRadio(context: Context, private val selected: Boolean) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }
    override fun onDraw(canvas: Canvas) {
        val unit = minOf(width, height) / 24f
        paint.color = if (selected) AlinkPalette.cyan else AlinkPalette.dim
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = unit * 1.55f
        canvas.drawCircle(width / 2f, height / 2f, 8 * unit, paint)
        if (selected) {
            paint.style = Paint.Style.FILL
            canvas.drawCircle(width / 2f, height / 2f, 4.4f * unit, paint)
        }
    }
}

internal class AlinkOrbit(context: Context) : View(context) {
    enum class Signal { OFF, WAITING, ACTIVE, RECOVERING, ERROR }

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
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val arc = RectF()
    private var cx = 0f
    private var cy = 0f
    private var radius = 0f
    private var glow: Shader? = null
    private var fill: Shader? = null
    private val accent: Int get() = when (signal) {
        Signal.OFF, Signal.WAITING -> AlinkPalette.cyan
        Signal.ACTIVE -> AlinkPalette.mint
        Signal.RECOVERING -> AlinkPalette.amber
        Signal.ERROR -> AlinkPalette.error
    }

    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    private fun updateAnimation() {
        val active = moving && signal == Signal.ACTIVE && isAttachedToWindow &&
            windowVisibility == VISIBLE && ValueAnimator.areAnimatorsEnabled()
        if (active && motion == null) {
            motion = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 4200L
                repeatCount = ValueAnimator.INFINITE
                interpolator = android.view.animation.LinearInterpolator()
                addUpdateListener {
                    phase = it.animatedFraction
                    invalidate()
                }
                start()
            }
        } else if (!active) stopAnimation()
    }

    private fun stopAnimation() {
        if (motion == null) return
        motion?.cancel()
        motion = null
        phase = 0f
        invalidate()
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
        stopAnimation()
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) = rebuildGeometry()

    private fun rebuildGeometry() {
        cx = width * .5f
        cy = height * .5f
        radius = minOf(width, height) * .401f
        if (radius == 0f) return
        glow = RadialGradient(cx, cy, radius * 1.70f, tint(50), Color.TRANSPARENT, Shader.TileMode.CLAMP)
        fill = if (signal == Signal.ACTIVE) RadialGradient(cx, cy, radius,
            intArrayOf(0xff157c5e.toInt(), 0xff0b5945.toInt(), 0xff0a2e2d.toInt()),
            floatArrayOf(0f, .55f, 1f), Shader.TileMode.CLAMP)
        else LinearGradient(cx, cy - radius, cx, cy + radius,
            intArrayOf(0xff1a3b4d.toInt(), 0xff0e2634.toInt(), 0xff071724.toInt()),
            floatArrayOf(0f, .55f, 1f), Shader.TileMode.CLAMP)
        arc.set(cx - radius * .71f, cy - radius * .66f, cx + radius * .71f, cy + radius * .64f)
    }

    private fun tint(alpha: Int) = (accent and 0xffffff) or (alpha shl 24)

    override fun onDraw(canvas: Canvas) {
        if (radius == 0f) return
        paint.style = Paint.Style.FILL
        paint.color = Color.WHITE
        paint.shader = glow
        canvas.drawCircle(cx, cy, radius * 1.7f, paint)
        paint.shader = fill
        canvas.drawCircle(cx, cy, radius, paint)
        paint.shader = null
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = radius * .055f
        paint.color = tint(69)
        canvas.drawCircle(cx, cy, radius * 1.036f, paint)
        paint.strokeWidth = radius * .026f
        paint.color = accent
        canvas.drawCircle(cx, cy, radius, paint)
        paint.strokeWidth = radius * .014f
        paint.color = 0x2790a8b8
        canvas.drawArc(arc, 223f, 94f, false, paint)
        if (motion != null) {
            paint.color = tint(200)
            paint.strokeWidth = radius * .032f
            val outer = radius * 1.044f
            canvas.drawArc(cx - outer, cy - outer, cx + outer, cy + outer, phase * 360, 65f, false, paint)
        }
    }
}
