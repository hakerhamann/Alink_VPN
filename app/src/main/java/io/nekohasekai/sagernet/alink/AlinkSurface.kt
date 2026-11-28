package io.nekohasekai.sagernet.alink

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.PathParser
import io.nekohasekai.sagernet.R
import java.util.WeakHashMap
import kotlin.math.roundToInt

internal object AlinkPalette {
    val base = rgb(0xff090a0e)
    val panel = rgb(0xff161b25)
    val raised = rgb(0xff1c2636)
    val edge = rgb(0xff56697c)
    val ink = rgb(0xfff5f2f3)
    val muted = rgb(0xffb5bcc8)
    val dim = rgb(0xff8193ab)
    val titanium = rgb(0xffbecce6)
    val copper = rgb(0xfff1ac84)
    val cyan = rgb(0xff74e5ff)
    val mint = rgb(0xff77f0ae)
    val amber = rgb(0xffffc375)
    val error = rgb(0xffff7e87)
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

    private val glassSurfaces = WeakHashMap<LiquidGlass, Unit>()
    private var lightFrame = LiquidFrame()

    fun light(frame: LiquidFrame) {
        lightFrame = frame
        glassSurfaces.keys.forEach { surface ->
            if ((surface.callback as? View)?.isShown == true) surface.light(frame)
        }
    }

    fun glass(shape: LiquidShape = LiquidShape.PANEL, tint: Int = AlinkPalette.titanium,
              strong: Boolean = false, press: Boolean = false) = LiquidGlass(context, shape, tint, strong, press).apply {
        glassSurfaces[this] = Unit
        light(lightFrame)
    }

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
            background = glass(LiquidShape.DROP, press = true)
            isFocusable = true
            setOnClickListener { performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY); click() }
        }

    fun button(value: CharSequence, primary: Boolean = false, click: () -> Unit): TextView =
        text(value, 15, AlinkPalette.ink, true).apply {
            gravity = Gravity.CENTER
            minimumHeight = dp(54)
            setPadding(dp(14), dp(10), dp(14), dp(10))
            background = glass(LiquidShape.CHIP, if (primary) AlinkPalette.cyan else AlinkPalette.titanium,
                strong = primary, press = true).apply { intensity = if (primary) .7f else .13f }
            isFocusable = true
            accessibilityDelegate = object : View.AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: android.view.accessibility.AccessibilityNodeInfo) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.className = android.widget.Button::class.java.name
                }
            }
            setOnClickListener { performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY); click() }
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
        val silhouette = when (glyph) {
            AlinkIcon.SPARK, AlinkIcon.BOLT, AlinkIcon.REFRESH -> LiquidShape.CHIP
            AlinkIcon.ROUTE, AlinkIcon.GLOBE, AlinkIcon.ACTIVITY -> LiquidShape.SHELL
            AlinkIcon.SERVER, AlinkIcon.SETTINGS, AlinkIcon.TUNE -> LiquidShape.TRACK
            else -> LiquidShape.PANEL
        }
        background = glass(silhouette, tint = if (highlighted || selected == true) edge else AlinkPalette.titanium,
            strong = highlighted || selected == true, press = click != null && enabled)
        val badge = FrameLayout(context).apply {
            background = glass(LiquidShape.DROP, accent)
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
        val switch = toggle?.let { AlinkToggle(context, it) }
        when {
            switch != null -> addView(switch, LinearLayout.LayoutParams(dp(44), dp(24)))
            selected != null -> addView(AlinkRadio(context, selected), LinearLayout.LayoutParams(dp(24), dp(24)))
            click != null -> addView(icon(AlinkIcon.CHEVRON), LinearLayout.LayoutParams(dp(18), dp(18)))
        }
        if (click != null && enabled) {
            isFocusable = true
            setOnClickListener {
                performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                switch?.react()
                click()
            }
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
            shader = LinearGradient(2f, 3f, 16f, 22f,
                intArrayOf(AlinkPalette.titanium, AlinkPalette.ink, AlinkPalette.edge, AlinkPalette.copper),
                floatArrayOf(0f, .40f, .62f, 1f), Shader.TileMode.CLAMP)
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
    private var progress = if (checked) 1f else 0f
    private var transition: ValueAnimator? = null
    private var pearl: Shader? = null
    private val matrix = android.graphics.Matrix()
    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    fun react() {
        transition?.cancel()
        val target = if (checked) 0f else 1f
        if (!ValueAnimator.areAnimatorsEnabled()) { progress = target; invalidate(); return }
        transition = ValueAnimator.ofFloat(progress, target).also { animation ->
            animation.duration = 200L
            animation.interpolator = android.view.animation.OvershootInterpolator(.72f)
            animation.addUpdateListener { progress = it.animatedValue as Float; invalidate() }
            animation.start()
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        pearl = android.graphics.RadialGradient(0f, h * .37f, h * .71f,
            intArrayOf(AlinkPalette.ink, AlinkPalette.titanium, AlinkPalette.edge), null, Shader.TileMode.CLAMP)
    }

    override fun onDraw(canvas: Canvas) {
        val r = height / 2f
        paint.shader = null
        paint.color = if (progress > .5f) rgb(0xff205440) else AlinkPalette.raised
        canvas.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), r, r, paint)
        paint.style = Paint.Style.STROKE; paint.strokeWidth = 1f
        paint.color = if (progress > .5f) AlinkPalette.mint else AlinkPalette.edge
        canvas.drawRoundRect(.5f, .5f, width - .5f, height - .5f, r, r, paint)
        paint.style = Paint.Style.FILL
        val cx = r + (width - 2 * r) * progress.coerceIn(0f, 1f)
        matrix.setTranslate(cx - r * .13f, 0f)
        pearl?.setLocalMatrix(matrix)
        paint.shader = pearl
        canvas.drawCircle(cx, r, r * .79f, paint)
    }

    override fun onDetachedFromWindow() { transition?.cancel(); super.onDetachedFromWindow() }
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
