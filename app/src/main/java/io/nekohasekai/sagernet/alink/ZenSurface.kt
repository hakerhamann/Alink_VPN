package io.nekohasekai.sagernet.alink

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.ComposeShader
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.StateListDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.PathParser
import androidx.core.view.ViewCompat
import io.nekohasekai.sagernet.R
import kotlin.math.roundToInt

internal object ZenPalette {
    val base = 0xfff6ede0.toInt()
    val panel = 0xfffbf4e9.toInt()
    val raised = 0xfff1e5d6.toInt()
    val ink = 0xff252420.toInt()
    val secondary = 0xff5c5248.toInt()
    val muted = 0xff796e63.toInt()
    val edge = 0xffcbbbad.toInt()
    val accent = 0xffa72b26.toInt()
    val accentDark = 0xff86211e.toInt()
    val accentSoft = 0xfff3d9d0.toInt()
    val success = 0xff276342.toInt()
    val successSoft = 0xffe0e9d8.toInt()
    val warning = 0xff95631f.toInt()
    val warningSoft = 0xfff5e6ca.toInt()
    val neutral = 0xff9f9282.toInt()
    val charcoal = 0xff232220.toInt()
    val navInk = 0xffeee0d0.toInt()
    val onAccent = 0xfffff7ea.toInt()
    val input = 0xfffaf3ea.toInt()


}

internal enum class ZenTone(val foreground: Int, val background: Int, val outline: Int) {
    NEUTRAL(ZenPalette.secondary, ZenPalette.raised, ZenPalette.edge),
    ACCENT(ZenPalette.accent, ZenPalette.accentSoft, 0xffd2a39b.toInt()),
    SUCCESS(ZenPalette.success, ZenPalette.successSoft, 0xff9bb39b.toInt()),
    WARNING(ZenPalette.warning, ZenPalette.warningSoft, 0xffd7b783.toInt()),
    ERROR(ZenPalette.accentDark, ZenPalette.accentSoft, 0xffd2a39b.toInt()),
}

internal class ZenSurface(private val context: Context) {
    private val density = context.resources.displayMetrics.density
    private val regular by lazy { ResourcesCompat.getFont(context, R.font.alink_noto_regular) }
    private val bold by lazy { ResourcesCompat.getFont(context, R.font.alink_noto_bold) }
    private val serif = Typeface.create("serif", Typeface.BOLD)
    private val washi by lazy { BitmapFactory.decodeResource(context.resources, R.drawable.zen_washi) }
    private val sumi by lazy { BitmapFactory.decodeResource(context.resources, R.drawable.zen_sumi) }

    fun dp(value: Int) = (value * density).roundToInt()

    fun box(color: Int, radius: Int, border: Int? = null) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
        if (border != null) setStroke(dp(1), border)
    }

    fun ripple(surface: Drawable, tint: Int = 0x26a72b26) =
        RippleDrawable(ColorStateList.valueOf(tint), surface, null)

    fun paper() = ZenTexture(washi, ZenPalette.base, density, true)

    fun navigationSurface() = ZenTexture(sumi, ZenPalette.charcoal, density, false)

    fun artwork(home: () -> Boolean): View = ZenLandscape(context, dp(620), dp(24), home)

    fun column() = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    fun row() = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }

    fun text(value: CharSequence, size: Int, color: Int = ZenPalette.ink, strong: Boolean = false) =
        TextView(context).apply {
            text = value
            setTextSize(TypedValue.COMPLEX_UNIT_SP, size.toFloat())
            setTextColor(color)
            includeFontPadding = false
            setLineSpacing(dp(2).toFloat(), 1f)
            typeface = if (strong) bold else regular
        }

    fun display(value: CharSequence, size: Int = 27, color: Int = ZenPalette.ink) = text(value, size, color).apply {
        typeface = serif
        letterSpacing = -.025f
    }

    fun label(value: CharSequence) = display(value, 19).apply {
        ViewCompat.setAccessibilityHeading(this, true)
    }

    fun icon(image: AlinkIcon, color: Int = ZenPalette.secondary): View = ZenGlyph(context, image, color)

    fun iconButton(image: AlinkIcon, label: CharSequence, click: () -> Unit) = FrameLayout(context).apply {
        minimumWidth = dp(48)
        minimumHeight = dp(48)
        addView(icon(image, ZenPalette.ink), FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER))
        background = ripple(box(0xeefbf4e9.toInt(), 24, ZenPalette.edge))
        contentDescription = label
        accessibilityDelegate = ButtonAccessibility()
        action(click)
    }

    fun navItem(title: CharSequence, glyph: AlinkIcon, selected: Boolean, click: () -> Unit) =
        column().apply {
            gravity = Gravity.CENTER
            minimumHeight = dp(49)
            isSelected = selected
            setPadding(dp(3), dp(4), dp(3), dp(4))
            val labelColor = if (selected) ZenPalette.ink else ZenPalette.navInk
            background = ripple(box(if (selected) 0xfff3e7d8.toInt() else android.graphics.Color.TRANSPARENT, 10),
                if (selected) 0x26a72b26 else 0x26fff7ea)
            addView(icon(glyph, if (selected) ZenPalette.accent else labelColor), LinearLayout.LayoutParams(dp(22), dp(22)))
            add(text(title, 11, labelColor, true).apply { gravity = Gravity.CENTER }, 4)
            accessibilityDelegate = ButtonAccessibility()
            action(click)
        }

    fun button(value: CharSequence, primary: Boolean = false, enabled: Boolean = true,
               click: () -> Unit): TextView = text(value, 14,
        if (primary && enabled) ZenPalette.onAccent else ZenPalette.ink, true).apply {
        gravity = Gravity.CENTER
        minimumHeight = dp(48)
        setPadding(dp(13), dp(10), dp(13), dp(10))
        val radius = 12
        fun primaryBackground() = GradientDrawable(
            GradientDrawable.Orientation.TL_BR, intArrayOf(0xffa32924.toInt(), 0xffb53b31.toInt(), 0xff982621.toInt()),
        ).apply {
            cornerRadius = dp(radius).toFloat()
            setStroke(dp(1), 0xff952821.toInt())
        }
        background = StateListDrawable().apply {
            addState(intArrayOf(-android.R.attr.state_enabled), box(ZenPalette.raised, radius, ZenPalette.edge))
            addState(intArrayOf(), if (primary) ripple(primaryBackground(), 0x36fff7ea)
                else ripple(box(0xfffaf1e6.toInt(), radius, 0xffbaa897.toInt())))
        }
        isEnabled = enabled
        if (enabled) action(click) else setTextColor(ZenPalette.muted)
        accessibilityDelegate = ButtonAccessibility()
    }

    fun cardContainer() = column().apply {
        setPadding(dp(13), dp(13), dp(13), dp(13))
        background = cardBackground()
    }

    fun cardBackground() = box(ZenPalette.panel, 14, ZenPalette.edge)

    fun dialogBackground() = box(ZenPalette.panel, 18, ZenPalette.edge)

    fun statusBadge(value: CharSequence, tone: ZenTone = ZenTone.NEUTRAL) =
        text(value, 11, tone.foreground, true).apply {
            gravity = Gravity.CENTER
            setPadding(dp(7), dp(3), dp(7), dp(3))
            background = box(tone.background, 6, tone.outline)
        }

    fun card(
        title: CharSequence,
        subtitle: CharSequence,
        glyph: AlinkIcon,
        selected: Boolean? = null,
        enabled: Boolean = true,
        toggle: Boolean? = null,
        expanded: Boolean = false,
        highlighted: Boolean = false,
        accent: Int = if (selected == true) ZenPalette.accent else ZenPalette.secondary,
        bindSubtitle: ((TextView) -> Unit)? = null,
        click: (() -> Unit)? = null,
    ) = row().apply {
        minimumHeight = dp(54)
        setPadding(dp(13), dp(10), dp(13), dp(10))
        val surface = when {
            selected == true -> box(ZenPalette.accentSoft, 14, ZenTone.ACCENT.outline)
            highlighted -> box(ZenPalette.raised, 14, ZenPalette.edge)
            else -> cardBackground()
        }
        background = if (click != null && enabled) ripple(surface) else surface
        addView(icon(glyph, accent), LinearLayout.LayoutParams(dp(23), dp(23)))
        addView(column().apply {
            add(text(title, 14, strong = true))
            if (subtitle.isNotEmpty()) add(text(subtitle, 12, ZenPalette.secondary).also {
                bindSubtitle?.invoke(it)
            }, 3)
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(10); marginEnd = dp(8) })
        when {
            toggle != null -> addView(choice(toggle, isSwitch = true), LinearLayout.LayoutParams(dp(38), dp(21)))
            selected != null -> addView(choice(selected, isSwitch = false), LinearLayout.LayoutParams(dp(20), dp(20)))
            click != null -> addView(icon(AlinkIcon.CHEVRON).apply {
                if (expanded) rotation = 90f
            }, LinearLayout.LayoutParams(dp(17), dp(17)))
        }
        isEnabled = enabled
        if (!enabled) alpha = .7f
        if (click != null && enabled) {
            accessibilityDelegate = ButtonAccessibility(toggle ?: selected, toggle != null)
            action(click)
        }
    }

    private fun choice(checked: Boolean, isSwitch: Boolean) = FrameLayout(context).apply {
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        val fill = if (checked) ZenPalette.accent else ZenPalette.raised
        val stroke = if (checked) ZenPalette.accentDark else ZenPalette.edge
        background = box(if (isSwitch) fill else ZenPalette.panel, 20, stroke)
        val dot = if (isSwitch) 15 else 9
        if (isSwitch || checked) {
            addView(View(context).apply {
                background = box(if (isSwitch) ZenPalette.onAccent else ZenPalette.accent, dot)
            }, FrameLayout.LayoutParams(dp(dot), dp(dot),
                if (!isSwitch) Gravity.CENTER else Gravity.CENTER_VERTICAL or (if (checked) Gravity.END else Gravity.START),
            ).apply { marginStart = dp(3); marginEnd = dp(3) })
        }
    }

    fun paired(first: View, second: View) = row().apply {
        gravity = Gravity.TOP
        addView(first, LinearLayout.LayoutParams(0, -2, 1f))
        addView(second, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(8) })
    }

    fun LinearLayout.add(view: View, top: Int = 0, height: Int = -2) {
        addView(view, LinearLayout.LayoutParams(-1, if (height < 0) height else dp(height)).apply {
            topMargin = dp(top)
        })
    }

    private fun View.action(click: () -> Unit) {
        isFocusable = true
        setOnClickListener {
            performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            click()
        }
    }
}

private class ZenLandscape(context: Context, private val maxWidth: Int, fadeHeight: Int, private val home: () -> Boolean) : View(context) {
    private val winter by lazy { ZenWinter() }
    private val bitmap = BitmapFactory.decodeResource(resources, R.drawable.zen_fuji_header)
    private val art = BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
    private val fade = LinearGradient(0f, 0f, 0f, fadeHeight.toFloat(), Color.TRANSPARENT, Color.WHITE, Shader.TileMode.CLAMP)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val destination = RectF()

    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        val scale = minOf(minOf(w, maxWidth).toFloat() / bitmap.width, h.toFloat() / bitmap.height)
        val artWidth = bitmap.width * scale
        val left = (w - artWidth) / 2f
        destination.set(left, 0f, left + artWidth, bitmap.height * scale)
        art.setLocalMatrix(Matrix().apply {
            setScale(scale, scale)
            postTranslate(left, 0f)
        })
        paint.shader = ComposeShader(art, fade, PorterDuff.Mode.DST_IN)
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawRect(destination, paint)
        if (home() && winterSeason(java.time.LocalDate.now())) winter.draw(canvas, destination)
    }
}

private class ButtonAccessibility(private val checked: Boolean? = null, private val switch: Boolean = false) : View.AccessibilityDelegate() {
    override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(host, info)
        info.className = when {
            switch -> android.widget.Switch::class.java.name
            checked != null -> android.widget.RadioButton::class.java.name
            else -> android.widget.Button::class.java.name
        }
        if (checked != null) {
            info.isCheckable = true
            info.isChecked = checked
        }
    }
}

private class ZenGlyph(context: Context, image: AlinkIcon, color: Int) : View(context) {
    private val brand = if (image == AlinkIcon.BRAND) context.getDrawable(R.drawable.zen_brand) else null
    private val path = PathParser.createPathFromPathData(image.pathData)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color
        style = Paint.Style.STROKE
        strokeWidth = 1.75f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        val size = minOf(w, h)
        brand?.setBounds((w - size) / 2, (h - size) / 2, (w + size) / 2, (h + size) / 2)
    }

    override fun onDraw(canvas: Canvas) {
        brand?.let { it.draw(canvas); return }
        val scale = minOf(width, height) / 24f
        canvas.save()
        canvas.translate((width - 24 * scale) / 2, (height - 24 * scale) / 2)
        canvas.scale(scale, scale)
        canvas.drawPath(path, paint)
        canvas.restore()
    }
}

internal class ZenTexture(
    texture: Bitmap,
    private val color: Int,
    private val density: Float,
    private val showWaves: Boolean,
) : Drawable() {
    private val finish = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
        shader = BitmapShader(texture, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT).apply {
            setLocalMatrix(Matrix().apply { setScale(density, density) })
        }
        alpha = 110
    }
    private val waves = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x25b39a7c
        style = Paint.Style.STROKE
        strokeWidth = .8f * density
    }
    private val base = Paint().apply { this.color = this@ZenTexture.color }

    override fun draw(canvas: Canvas) {
        canvas.drawRect(bounds, base)
        canvas.drawRect(bounds, finish)
        if (!showWaves) return
        canvas.save()
        canvas.clipRect(bounds)
        val cx = bounds.right - bounds.width() * .02f
        val cy = bounds.bottom + 12 * density
        repeat(7) { index ->
            val radius = bounds.width() * .42f + index * 25 * density
            canvas.drawOval(cx - radius, cy - radius * .55f, cx + radius, cy + radius * .55f, waves)
        }
        canvas.restore()
    }

    override fun setAlpha(alpha: Int) {
        base.alpha = alpha
        finish.alpha = alpha * 110 / 255
        waves.alpha = alpha * 0x25 / 255
        invalidateSelf()
    }

    override fun setColorFilter(filter: ColorFilter?) {
        base.colorFilter = filter
        finish.colorFilter = filter
        waves.colorFilter = filter
        invalidateSelf()
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}
