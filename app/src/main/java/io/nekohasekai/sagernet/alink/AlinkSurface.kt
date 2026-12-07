package io.nekohasekai.sagernet.alink

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.view.View
import androidx.core.graphics.PathParser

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
