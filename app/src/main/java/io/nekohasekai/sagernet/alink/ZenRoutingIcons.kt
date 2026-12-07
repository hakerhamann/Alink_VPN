package io.nekohasekai.sagernet.alink

import android.content.pm.PackageManager
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.util.LruCache
import androidx.core.graphics.ColorUtils

internal data class ZenRoutingIcon(val label: String, val drawable: Drawable?, val tint: Int? = null)

internal class ZenRoutingIcons(private val manager: PackageManager) {
    private data class Cached(val updatedAt: Long, val icon: ZenRoutingIcon)
    private val cache = LruCache<String, Cached>(48)

    @Suppress("DEPRECATION")
    fun load(packages: Set<String>): List<ZenRoutingIcon> = packages.sorted().map { id ->
        try {
            val info = manager.getPackageInfo(id, 0)
            val app = info.applicationInfo
            if (app == null) ZenRoutingIcon(id, null)
            else cache.get(id)?.takeIf { it.updatedAt == info.lastUpdateTime }?.icon ?: run {
                // The declared resource bypasses launcher/OEM icon trays, which can also wrap legacy icons.
                val raw = if (app.icon == 0) null else try {
                    manager.getResourcesForApplication(app).getDrawable(app.icon, null)
                } catch (_: Resources.NotFoundException) {
                    null
                }
                val foreground = if (raw is AdaptiveIconDrawable) raw.foreground else raw
                val label = app.loadLabel(manager).toString()
                val backLayer = (raw as? AdaptiveIconDrawable)?.background
                readableIcon(label, foreground, backLayer).also {
                    cache.put(id, Cached(info.lastUpdateTime, it))
                }
            }
        } catch (_: PackageManager.NameNotFoundException) {
            ZenRoutingIcon(id, null)
        }
    }

    private fun readableIcon(label: String, foreground: Drawable?, background: Drawable?): ZenRoutingIcon {
        if (foreground == null) return ZenRoutingIcon(label, null)
        val pixels = sample(foreground) ?: return ZenRoutingIcon(label, foreground)
        val visible = pixels.count { Color.alpha(it) >= 128 }
        if (visible == 0) return ZenRoutingIcon(label, null)
        val pale = pixels.count {
            if (Color.alpha(it) < 128) false else {
                val darkest = minOf(Color.red(it), Color.green(it), Color.blue(it))
                val lightest = maxOf(Color.red(it), Color.green(it), Color.blue(it))
                darkest >= 207 && lightest - darkest <= 38
            }
        }
        if (pale * 100 < visible * 94) return ZenRoutingIcon(label, foreground)
        // A white glyph relies on its launcher background. Bring its brand color to the glyph instead.
        if (visible * 100 >= pixels.size * 98 && pale == visible) return ZenRoutingIcon(label, null)
        val brand = when (background) {
            is ColorDrawable -> background.color
            null -> Color.TRANSPARENT
            else -> sample(background)?.get(SAMPLE_SIZE * (SAMPLE_SIZE / 2) + SAMPLE_SIZE / 2) ?: Color.TRANSPARENT
        }
        val tint = if (Color.alpha(brand) >= 128 &&
            ColorUtils.calculateContrast(ColorUtils.setAlphaComponent(brand, 255), ZenPalette.panel) >= 3.0) {
            ColorUtils.setAlphaComponent(brand, 255)
        } else ZenPalette.ink
        return ZenRoutingIcon(label, foreground, tint)
    }

    private fun sample(drawable: Drawable): IntArray? {
        val bitmap = Bitmap.createBitmap(SAMPLE_SIZE, SAMPLE_SIZE, Bitmap.Config.ARGB_8888)
        val bounds = Rect(drawable.bounds)
        return try {
            drawable.setBounds(0, 0, SAMPLE_SIZE, SAMPLE_SIZE)
            drawable.draw(Canvas(bitmap))
            IntArray(SAMPLE_SIZE * SAMPLE_SIZE).also {
                bitmap.getPixels(it, 0, SAMPLE_SIZE, 0, 0, SAMPLE_SIZE, SAMPLE_SIZE)
            }
        } catch (_: IllegalArgumentException) {
            null
        } finally {
            drawable.bounds = bounds
            bitmap.recycle()
        }
    }

    private companion object {
        const val SAMPLE_SIZE = 24
    }
}
