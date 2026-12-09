package io.nekohasekai.sagernet.alink

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.view.View
import androidx.core.graphics.PathParser
import kotlin.math.sin

internal fun rgb(hex: Long) = hex.toInt()
internal fun alpha(color: Int, opacity: Int) = (color and 0xffffff) or (opacity.coerceIn(0, 255) shl 24)

internal enum class LiquidShape(val outline: String) {
    PANEL("M12 8C17 2 29 5 43 8C63 12 81 2 92 8C102 15 101 55 96 77C92 98 84 98 74 94C51 87 38 93 19 96C8 99 0 87 1 60C1 38 3 16 12 8Z"),
    SHELL("M9 4C24 -1 28 21 49 22C75 23 87 2 96 9C103 17 98 40 97 55C95 79 93 98 86 96C72 91 60 81 42 80C26 80 19 96 10 96C3 96 1 81 1 56C0 33 1 9 9 4Z"),
    DROP("M8 81C-3 70 15 33 28 15C39 0 48 -2 60 8C75 20 91 42 97 65C104 90 89 96 72 95C44 94 24 103 8 81Z"),
    LEFT_DROP("M7 73C10 54 29 16 53 5C70 -3 91 18 96 40C100 58 91 88 75 94C60 99 30 102 14 91C8 87 5 81 7 73Z"),
    RIGHT_DROP("M5 55C8 32 27 5 40 4C56 0 80 22 92 48C104 76 96 92 72 96C51 100 20 93 11 83C5 76 2 65 5 55Z"),
    CHIP("M13 11C20 2 34 7 51 6L88 6C101 9 101 25 96 54C90 85 91 94 78 94L16 94C3 94 -2 73 4 48C7 30 7 21 13 11Z"),
    TIME("M1 3C25 7 26 50 36 79C43 102 58 95 66 81C76 48 80 11 99 3C84 3 72 2 50 2Z"),
    TRACK("M6 5L92 4Q99 4 99 50Q99 96 92 96L8 96Q1 96 1 50Q1 8 6 5Z"),
}

/** Polished bevel, smoky volume and three reflecting lights. Geometry is shared by every screen. */
internal class LiquidGlass(
    context: Context,
    shape: LiquidShape,
    private val tint: Int = AlinkPalette.titanium,
    private val strong: Boolean = false,
    private val pressedFeedback: Boolean = false,
) : Drawable() {
    private val optics by lazy { LiquidOptics.panel(context, shape, tint, strong) }
    private val idleFrame = LiquidFrame()
    private var frame = idleFrame
    private var pressX = 0f
    private var pressY = 0f
    private var pressAt = -4f
    private val outline = PathParser.createPathFromPathData(shape.outline)
    private val path = Path()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val geometry = Matrix()
    private val lighting = Matrix()
    private var fill: Shader? = null
    private var rim: Shader? = null
    private var bright: Shader? = null
    private var amber: Shader? = null
    private var ice: Shader? = null
    private var pressed = false
    private var edgePx = 1f
    private var viewX = 0f
    private var viewY = 0f
    private var wave = 0f
    private var opacity = 255
    var intensity = 0f
        set(value) { if (field != value) { field = value; invalidateSelf() } }

    override fun onBoundsChange(bounds: Rect) {
        val w = bounds.width().toFloat()
        val h = bounds.height().toFloat()
        if (w <= 0f || h <= 0f) return
        geometry.setScale(w / 100f, h / 100f)
        outline.transform(geometry, path)
        val s = if (strong) 1 else 0
        edgePx = (h * .014f).coerceIn(1f, 2.7f)
        fill = LinearGradient(0f, 0f, w * .07f, h, intArrayOf(
            rgb(0xed233044), rgb(0xf00b0f16), rgb(0xee090b10), rgb(0xe6172632), rgb(0xf5080b11),
        ), floatArrayOf(0f, .28f, .53f, .83f, 1f), Shader.TileMode.CLAMP)
        rim = LinearGradient(0f, h * .09f, w * .84f, h * .92f, intArrayOf(
            alpha(AlinkPalette.titanium, 179 + s * 27), rgb(0x66595c76), rgb(0x14374e69),
            rgb(0x775392b5), alpha(tint, 132 + s * 43), rgb(0xeff0baa0),
        ), floatArrayOf(0f, .12f, .32f, .69f, .88f, 1f), Shader.TileMode.CLAMP)
        val size = maxOf(w * .48f, h * .77f)
        bright = RadialGradient(w * .20f, h * .04f, size, intArrayOf(rgb(0xaaa7bafa), rgb(0x34485a7e), Color.TRANSPARENT),
            floatArrayOf(0f, .34f, 1f), Shader.TileMode.CLAMP)
        amber = RadialGradient(w * .06f, h * .93f, size * .76f, intArrayOf(rgb(0xfff4b28d), rgb(0x95714732), Color.TRANSPARENT),
            floatArrayOf(0f, .30f, 1f), Shader.TileMode.CLAMP)
        ice = RadialGradient(w * .96f, h * .39f, size * .81f, intArrayOf(alpha(tint, 224), alpha(tint, 65), Color.TRANSPARENT),
            floatArrayOf(0f, .38f, 1f), Shader.TileMode.CLAMP)
    }

    fun light(frame: LiquidFrame) {
        this.frame = frame
        val ripple = frame.animated && frame.time - pressAt in 0f..1.1f
        val phase = if (frame.animated && strong && frame.quality != LiquidQuality.ECO) sin(frame.time * .52f) else 0f
        if (!ripple && viewX == frame.x && viewY == frame.y && wave == phase) return
        viewX = frame.x; viewY = frame.y; wave = phase
        invalidateSelf()
    }

    override fun setHotspot(x: Float, y: Float) {
        if (!pressedFeedback) return
        pressX = x - bounds.left
        pressY = y - bounds.top
    }

    override fun isStateful() = pressedFeedback
    override fun onStateChange(state: IntArray): Boolean {
        if (!pressedFeedback) return false
        val value = android.R.attr.state_pressed in state || android.R.attr.state_focused in state
        if (value == pressed) return false
        pressed = value
        if (value) pressAt = frame.time
        invalidateSelf()
        return true
    }

    override fun draw(canvas: Canvas) {
        if (bounds.isEmpty) return
        val w = bounds.width().toFloat()
        val h = bounds.height().toFloat()
        canvas.save()
        canvas.translate(bounds.left.toFloat(), bounds.top.toFloat())
        val age = (frame.time - pressAt).coerceAtLeast(0f)
        val pulse = if (frame.animated && age <= 1.1f) 1f - age / 1.1f else if (pressed) .36f else 0f
        val gpu = if (canvas.isHardwareAccelerated && frame.quality != LiquidQuality.ECO) optics else null
        if (gpu != null) {
            gpu.draw(canvas, path, w, h, callback as? View, frame, intensity, opacity/255f, pressX, pressY, pulse, age)
            canvas.restore()
            return
        }
        if (pressed) canvas.scale(.991f, .965f, w / 2f, h / 2f)
        paint.style = Paint.Style.FILL
        layer(canvas, fill, if (pressed) 232 else opacity)
        lighting.setTranslate(w * (.17f * viewX + .08f * wave), h * (.36f * viewY))
        bright?.setLocalMatrix(lighting)
        layer(canvas, bright, 140 + if (pressed) 72 else 0)
        lighting.setTranslate(w * (.12f * viewX + .07f * wave), h * (.25f * viewY))
        amber?.setLocalMatrix(lighting)
        layer(canvas, amber, (48 + intensity * 75f + if (strong) 35 else 0).toInt())
        ice?.setLocalMatrix(lighting)
        layer(canvas, ice, (54 + intensity * 99 + if (pressed) 70 else 0).toInt())
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = edgePx * 3.4f
        layer(canvas, rim, if (strong) 45 else 30)
        paint.strokeWidth = edgePx
        layer(canvas, rim, 224)
        canvas.restore()
    }

    private fun layer(canvas: Canvas, shader: Shader?, a: Int) {
        paint.shader = shader
        paint.color = Color.WHITE
        paint.alpha = a.coerceIn(0, 255)
        canvas.drawPath(path, paint)
    }

    override fun setAlpha(alpha: Int) { opacity = alpha; invalidateSelf() }
    override fun setColorFilter(filter: ColorFilter?) { paint.colorFilter = filter; invalidateSelf() }
    @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT
}

/** Deep graphite waves behind all app screens. A different depth for the highlights and main material. */
internal class LiquidBackdrop(context: Context) : Drawable() {
    private val optics by lazy { LiquidOptics.backdrop(context) }
    private var frame = LiquidFrame()
    private var light = 0f
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val lowerSeam = PathParser.createPathFromPathData("M-7 95C15 88 30 86 48 86C66 87 90 89 106 79")
    private val upperSeam = PathParser.createPathFromPathData("M38 -2C66 0 78 2 102 13")
    private val ribbons = listOf(
        "M-12 17C20 4 61 -4 115 14L115 30C76 9 44 -4 -12 17Z",
        "M-9 12C14 16 18 23 31 34C3 18 41 42 -9 24Z",
        "M111 24C70 34 30 60 -11 66C24 66 67 49 111 36Z",
        "M-12 42C18 45 -8 67 32 86C51 94 88 65 112 77C77 66 66 102 28 91C-13 77 20 51 -12 53Z",
        "M-14 95C16 78 39 88 60 86C78 86 94 81 113 62C102 91 85 92 59 90C40 90 13 90 -14 107Z",
        "M-14 111C30 83 40 97 64 98C76 98 91 97 117 83C92 108 66 112 43 103C24 97 14 104 -14 113Z",
    ).map(PathParser::createPathFromPathData)
    private val sheen = LinearGradient(0f, 97f, 99f, 15f, intArrayOf(
        rgb(0x22e47346), rgb(0x9bd5b9c1), rgb(0x595e90d4), rgb(0x08171e2b), rgb(0x7d4b658d), rgb(0x84b4876d),
    ), floatArrayOf(0f, .18f, .31f, .55f, .84f, 1f), Shader.TileMode.CLAMP)
    private val obsidian = RadialGradient(58f, 47f, 77f, intArrayOf(rgb(0xff0a1219), rgb(0xff07080c), rgb(0xff030304)),
        floatArrayOf(0f, .57f, 1f), Shader.TileMode.CLAMP)
    private val glow = RadialGradient(20f, 81f, 36f, rgb(0x36673823), Color.TRANSPARENT, Shader.TileMode.CLAMP)
    private val shimmer = RadialGradient(68f, 78f, 45f, rgb(0x273e637a), Color.TRANSPARENT, Shader.TileMode.CLAMP)
    private var x = 0f
    private var y = 0f
    private var t = 0f
    private var layers = ribbons.size
    var connected = false
        set(value) { if (field != value) { field = value; invalidateSelf() } }

    fun light(frame: LiquidFrame) {
        this.frame = frame
        val target = if (connected) 1f else 0f
        val previous = light
        light = if (frame.animated) light + (target-light)*.11f else target
        val wave = if (frame.animated) sin(frame.time * .31f) else 0f
        if (previous == light && x == frame.x && y == frame.y && t == wave) return
        x = frame.x; y = frame.y; t = wave
        layers = if (frame.quality == LiquidQuality.ECO) 4 else ribbons.size
        invalidateSelf()
    }

    override fun draw(canvas: Canvas) {
        if (bounds.isEmpty) return
        val gpu = if (canvas.isHardwareAccelerated && frame.quality != LiquidQuality.ECO) optics else null
        if (gpu != null) {
            gpu.draw(canvas, bounds.left.toFloat(), bounds.top.toFloat(), bounds.width().toFloat(),
                bounds.height().toFloat(), frame, if (frame.animated) light else if (connected) 1f else 0f)
            return
        }
        canvas.save()
        canvas.translate(bounds.left.toFloat(), bounds.top.toFloat())
        canvas.scale(bounds.width() / 100f, bounds.height() / 100f)
        paint.style = Paint.Style.FILL
        paint.shader = obsidian; paint.alpha = 255
        canvas.drawRect(0f, 0f, 100f, 100f, paint)
        paint.shader = glow; paint.alpha = if (connected) 213 else 146
        canvas.drawRect(0f, 0f, 100f, 100f, paint)
        paint.shader = shimmer
        canvas.drawRect(0f, 0f, 100f, 100f, paint)
        paint.shader = sheen
        ribbons.forEachIndexed { i, path ->
            if (layers != ribbons.size && i in 1..2) return@forEachIndexed
            canvas.save()
            canvas.translate(x * (1f + i * .39f), y * (.5f + i * .31f) + t * (.38f + i * .12f))
            paint.style = Paint.Style.FILL
            paint.alpha = if (i == 3) 42 else if (i >= 4) 85 else 53
            canvas.drawPath(path, paint)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = if (i >= 3) .16f else .095f
            paint.alpha = if (i >= 3) 223 else 150
            canvas.drawPath(path, paint)
            canvas.restore()
        }
        canvas.translate(x * 1.66f, y * .88f + t * .47f)
        paint.shader = sheen
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = .31f
        paint.alpha = 97
        canvas.drawPath(lowerSeam, paint)
        paint.strokeWidth = .105f
        paint.alpha = 250
        canvas.drawPath(lowerSeam, paint)
        canvas.drawPath(upperSeam, paint)
        canvas.restore()
    }

    override fun setAlpha(alpha: Int) = Unit
    override fun setColorFilter(filter: ColorFilter?) = Unit
    @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.OPAQUE
}
