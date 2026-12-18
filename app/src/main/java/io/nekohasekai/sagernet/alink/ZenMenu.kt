package io.nekohasekai.sagernet.alink

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.widget.LinearLayout
import androidx.core.view.ViewCompat
import io.nekohasekai.sagernet.R

internal class ZenMenu(private val context: Context, private val zen: ZenSurface) {
    fun header(
        body: LinearLayout,
        title: CharSequence,
        back: () -> Unit,
    ) = with(zen) {
        body.add(row().apply {
            minimumHeight = dp(54)
            addView(iconButton(AlinkIcon.BACK, context.getString(R.string.alink_ref_back), back),
                LinearLayout.LayoutParams(dp(48), dp(48)))
            addView(zen.text(context.getString(R.string.zen_menu_brand), 12, ZenPalette.secondary, true).apply {
                letterSpacing = .1f
                setPadding(dp(8), dp(6), dp(8), dp(6))
                background = box(0xeefbf4e9.toInt(), 6)
            }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) })
        })
        body.add(display(title).apply {
            ViewCompat.setAccessibilityHeading(this, true)
        }, 12)
        body.addView(View(context).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(ZenPalette.accent, Color.TRANSPARENT),
            )
        }, LinearLayout.LayoutParams(dp(66), dp(2)).apply { topMargin = dp(8) })
        Unit
    }
}
