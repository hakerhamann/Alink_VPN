package io.nekohasekai.sagernet.alink

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import java.time.LocalDate

internal fun winterSeason(date: LocalDate): Boolean =
    (date.monthValue == 12 && date.dayOfMonth >= 15) ||
        (date.monthValue == 1 && date.dayOfMonth <= 14)

/** Static ink and snow on the same 1000 × 311 artboard as the Fuji landscape. */
internal class ZenWinter {
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG)
    private val flakes = FloatArray(64 * 3).also { points ->
        val random = java.util.Random(1225)
        for (i in points.indices step 3) {
            points[i] = random.nextFloat() * 1000
            points[i + 1] = 28 + random.nextFloat() * 244
            points[i + 2] = 1.6f + random.nextFloat() * 3.2f
        }
    }

    fun draw(canvas: Canvas, bounds: RectF) {
        val save = canvas.save()
        canvas.translate(bounds.left, bounds.top)
        canvas.scale(bounds.width() / 1000, bounds.height() / 311)
        for (i in flakes.indices step 3) {
            val x = flakes[i]
            val y = flakes[i + 1]
            val r = flakes[i + 2]
            ink.color = 0x20614537
            canvas.drawCircle(x, y + 1, r + .7f, ink)
            ink.color = 0xe6fffefa.toInt()
            canvas.drawCircle(x, y, r, ink)
        }
        canvas.translate(842f, 0f)
        ink.color = 0x9b563c2b.toInt()
        ink.strokeWidth = 2.4f
        canvas.drawLine(0f, 0f, 0f, 48f, ink)
        ink.color = 0xff993429.toInt()
        canvas.drawLine(0f, 101f, 0f, 134f, ink)
        canvas.drawRoundRect(-3f, 117f, 3f, 139f, 2f, 2f, ink)
        canvas.drawOval(-23f, 46f, 23f, 106f, ink)
        ink.color = 0xffc34b37.toInt()
        canvas.drawOval(-19f, 47f, 19f, 104f, ink)
        ink.color = 0xffde6747.toInt()
        canvas.drawOval(-10f, 48f, 10f, 103f, ink)
        ink.color = 0x70873122
        for (y in 58..94 step 9) {
            val edge = if (y == 58 || y == 94) 18f else 22f
            canvas.drawLine(-edge, y.toFloat(), edge, y.toFloat(), ink)
        }
        ink.color = 0xff55392d.toInt()
        canvas.drawRoundRect(-12f, 43f, 12f, 50f, 2f, 2f, ink)
        canvas.drawRoundRect(-12f, 102f, 12f, 109f, 2f, 2f, ink)
        ink.color = 0xffe6ad58.toInt()
        canvas.drawCircle(0f, 114f, 4f, ink)
        canvas.restoreToCount(save)
    }
}
