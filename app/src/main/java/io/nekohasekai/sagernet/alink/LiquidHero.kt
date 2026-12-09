package io.nekohasekai.sagernet.alink

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.view.MotionEvent
import android.view.View
import android.view.Gravity
import android.widget.FrameLayout
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import io.nekohasekai.sagernet.R
import kotlin.math.PI
import kotlin.math.sin

internal enum class LinkScene(val light: Float) {
    OFF(0f), CONNECTING(.57f), VERIFYING(.32f), ACTIVE(1f), SWITCHING(.64f), DEGRADED(.91f), RECOVERING(.42f), ERROR(.19f), STOPPING(.08f);

    companion object {
        fun resolve(stopping: Boolean, waiting: Boolean, serviceUp: Boolean, verified: Boolean,
                    switching: Boolean, exhausted: Boolean, recovering: Boolean, failed: Boolean,
                    directionFailed: Boolean): LinkScene = when {
            stopping -> STOPPING
            exhausted -> if (recovering) RECOVERING else ERROR
            switching && serviceUp -> SWITCHING
            serviceUp && verified -> if (directionFailed) DEGRADED else ACTIVE
            serviceUp && failed -> if (recovering) RECOVERING else ERROR
            serviceUp -> VERIFYING
            waiting -> CONNECTING
            failed -> ERROR
            else -> OFF
        }
    }
}

internal enum class DirectionHealth { UNKNOWN, CHECKING, AVAILABLE, UNAVAILABLE }

/** Native interactive button containing the 3D scene. */
internal class LivingCore(context: Context) : FrameLayout(context) {
    private val placeholder = AlinkGlyph(context, AlinkIcon.BRAND, AlinkPalette.titanium)
    private val gpu = LiquidCoreSurface(context) { fallback -> placeholder.visibility = if (fallback) VISIBLE else INVISIBLE }
    private var t = 0f
    private var x = 0f
    private var y = 0f
    private var surfaceLight = 0f
    private var quality = LiquidQuality.BALANCED
    private var animated = false
    private var touchX = 0f
    private var touchY = 0f
    private var touchAt = -3f
    var signal = LinkScene.OFF
        set(value) {
            if (field == value) return
            field = value
            if (!animated) surfaceLight = value.light
            drawPose()
        }

    init {
        isFocusable = true
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        placeholder.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        val size = (64f * resources.displayMetrics.density).toInt()
        addView(placeholder, LayoutParams(size, size, Gravity.CENTER))
        addView(gpu, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    fun light(frame: LiquidFrame) {
        x = frame.x
        y = frame.y
        t = frame.time
        quality = frame.quality
        animated = frame.animated
        if (!animated) touchAt = -3f
        surfaceLight = if (animated) surfaceLight + (signal.light - surfaceLight) * .11f else signal.light
        drawPose()
    }

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.className = Button::class.java.name
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (isEnabled && event.actionMasked == MotionEvent.ACTION_DOWN && animated && ValueAnimator.areAnimatorsEnabled()) {
            touchX = event.x / width.coerceAtLeast(1) * 2f - 1f
            touchY = 1f - event.y / height.coerceAtLeast(1) * 2f
            touchAt = t
            drawPose()
        }
        return super.onTouchEvent(event)
    }

    private fun drawPose() {
        val age = t - touchAt
        val pulse = if (animated && age in 0f..1.25f) (1f - age / 1.25f) * (1f - age / 1.25f) else 0f
        gpu.submit(CorePose(x, y, if (animated) t else 0f, surfaceLight, touchX, touchY,
            pulse, age.coerceIn(0f, 1.25f), quality))
    }
}

/** Both ribbons use aggregate VPN activity. Per-direction results affect only their own ribbon. */
internal class LiquidTraffic(context: Context) : View(context) {
    private val optics by lazy { LiquidOptics.flow(context) }
    private var frame = LiquidFrame()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val strand = Path()
    private val band = Path()
    private val left = RadialGradient(0f, 0f, 1f, rgb(0x88f58c3f), Color.TRANSPARENT, Shader.TileMode.CLAMP)
    private val right = RadialGradient(0f, 0f, 1f, rgb(0x7358e4ff), Color.TRANSPARENT, Shader.TileMode.CLAMP)
    private val lightTransform = Matrix()
    private val edgeTransform = Matrix()
    private val leftEdge = LinearGradient(-.02f, 0f, .56f, 0f,
        intArrayOf(0x66ed8d52, 0xffffc499.toInt(), 0x66ffcb9c, 0x00000000), null, Shader.TileMode.CLAMP)
    private val rightEdge = LinearGradient(.44f, 0f, 1.03f, 0f,
        intArrayOf(0x00000000, 0x6652d6ff, 0xffb6faff.toInt(), 0xaa3cdaf2.toInt()), null, Shader.TileMode.CLAMP)
    private var phase = 0f
    private var animated = false
    private var quality = LiquidQuality.BALANCED
    private var tiltX = 0f; private var tiltY = 0f
    private var ru = 0f; private var global = 0f
    var signal = LinkScene.OFF
        set(value) { if (field != value) { field = value; invalidate() } }
    var ruHealth = DirectionHealth.UNKNOWN
    var globalHealth = DirectionHealth.UNKNOWN
    var activity = 0f

    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    fun light(frame: LiquidFrame) {
        this.frame = frame
        phase = frame.time; animated = frame.animated; quality = frame.quality
        tiltX = frame.x; tiltY = frame.y
        val a = target(ruHealth); val b = target(globalHealth)
        ru = if (animated) ru + (a - ru) * .14f else a
        global = if (animated) global + (b - global) * .14f else b
        invalidate()
    }

    private fun target(health: DirectionHealth): Float = when (signal) {
        LinkScene.OFF, LinkScene.STOPPING, LinkScene.ERROR -> 0f
        LinkScene.ACTIVE, LinkScene.DEGRADED -> when (health) {
            DirectionHealth.AVAILABLE -> 1f
            DirectionHealth.UNAVAILABLE -> .13f
            DirectionHealth.CHECKING -> .51f
            DirectionHealth.UNKNOWN -> .69f
        }
        else -> .24f
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        edgeTransform.setScale(w.toFloat(), h.toFloat())
        leftEdge.setLocalMatrix(edgeTransform)
        rightEdge.setLocalMatrix(edgeTransform)
    }

    override fun onDraw(canvas: Canvas) {
        canvas.save()
        if (width == 0 || height == 0) { canvas.restore(); return }
        val gpu = if (canvas.isHardwareAccelerated && quality != LiquidQuality.ECO) optics else null
        if (gpu != null) {
            gpu.draw(canvas, width.toFloat(), height.toFloat(), frame, ru, global, activity)
        } else {
            canvas.save()
            canvas.translate(tiltX * .013f * width, tiltY * .033f * height)
            flow(canvas, false, ru, leftEdge, left, AlinkPalette.copper)
            flow(canvas, true, global, rightEdge, right, AlinkPalette.cyan)
            canvas.restore()
        }
        paint.shader = null; paint.style = Paint.Style.STROKE; paint.strokeWidth = maxOf(1f, width * .0019f)
        paint.color = rgb(0xaab8bec9)
        strand.reset(); strand.moveTo(.05f * width, .255f * height); strand.lineTo(.174f * width, .255f * height)
        strand.quadTo(.194f * width, .255f * height, .208f * width, .285f * height); strand.lineTo(.241f * width, .36f * height)
        strand.moveTo(.951f * width, .255f * height); strand.lineTo(.826f * width, .255f * height)
        strand.quadTo(.807f * width, .255f * height, .793f * width, .285f * height); strand.lineTo(.762f * width, .36f * height)
        canvas.drawPath(strand, paint)
        canvas.restore()
    }

    private fun height(u: Float, side: Boolean): Float = .57f + .074f * sin(u * 6.4f + if (side) .77f else -.5f) +
        if (animated) .023f * sin(u * 9f - phase * (1.05f + activity)) else 0f

    private fun flow(canvas: Canvas, side: Boolean, strength: Float, edge: Shader, glow: Shader, color: Int) {
        val step = if (quality == LiquidQuality.ECO) 12 else 24
        fun xpos(u: Float) = (if (side) 1.035f - u * .58f else -.035f + u * .58f) * width
        fun wave(u: Float) = (.019f + .048f * sin(PI.toFloat() * u)) * (.83f + .23f * strength)
        band.reset()
        for (i in 0..step) {
            val u = i.toFloat() / step
            val x = xpos(u); val y = (height(u, side) - wave(u)) * height
            if (i == 0) band.moveTo(x, y) else band.lineTo(x, y)
        }
        for (i in step downTo 0) {
            val u = i.toFloat() / step
            band.lineTo(xpos(u), (height(u, side) + wave(u)) * height)
        }
        band.close()
        if (strength > .025f) {
            lightTransform.setScale(.34f * width, .29f * height)
            lightTransform.postTranslate((if (side) .84f else .16f) * width, .60f * height)
            glow.setLocalMatrix(lightTransform)
            paint.shader = glow; paint.style = Paint.Style.FILL; paint.alpha = (strength * 120).toInt()
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
        }
        paint.shader = if (strength > .035f) edge else null
        paint.color = if (strength > .035f) Color.WHITE else rgb(0xff52697e)
        paint.style = Paint.Style.FILL; paint.alpha = (7 + 99 * strength).toInt()
        canvas.drawPath(band, paint)
        paint.style = Paint.Style.STROKE
        for (line in 0..(if (quality == LiquidQuality.ECO) 2 else 6)) {
            strand.reset()
            for (i in 0..step) {
                val u = i.toFloat() / step
                val d = (line - 1.7f) * .29f * wave(u)
                val v = (height(u, side) + d + .011f * sin(u * 15 + line * .52f)) * height
                if (i == 0) strand.moveTo(xpos(u), v) else strand.lineTo(xpos(u), v)
            }
            if (line == 2 && strength > .12f) {
                paint.strokeWidth = width * .017f
                paint.alpha = (strength * 84).toInt()
                canvas.drawPath(strand, paint)
            }
            paint.strokeWidth = width * if (line == 2) .0065f else .00165f
            paint.alpha = (if (line == 2) 23 + 232 * strength else 12 + strength * 162).toInt()
            canvas.drawPath(strand, paint)
        }
        if (!animated || strength < .25f) return
        paint.shader = null; paint.style = Paint.Style.FILL
        val count = (quality.particles * strength * (.65f + activity * .35f)).toInt()
        for (i in 0 until count) {
            val u = (i * .618034f + phase * (.095f + activity * .14f) * (if (side) 1.1f else 1f)) % 1f
            val offset = (((i * .3567f) % 1f) - .5f) * wave(u) * 2.6f
            paint.color = alpha(if (i % 4 == 0) Color.WHITE else color, (strength * (120 + i % 7 * 17)).toInt())
            canvas.drawCircle(xpos(u), (height(u, side) + offset) * height,
                width * if (i % 5 == 0) .0038f else .0020f, paint)
        }
    }
}
